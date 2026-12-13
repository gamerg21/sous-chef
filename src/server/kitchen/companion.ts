import { createHash } from "node:crypto";
import { v, type Infer } from "convex/values";
import { mutation, query, type MutationCtx } from "./_generated/server";
import type { Id } from "./_generated/dataModel";
import { decodeIngredientMapping, getAuthUserId, getHouseholdMembership, locationNameToId } from "./helpers";

// Keep this list closed. Nested mutations still validate their own arguments
// and permissions in the same SQLite transaction as the receipt.
const paths = {
  PantryItem: ["inventory:create", "inventory:update", "inventory:remove"],
  Recipe: ["recipes:create", "recipes:update", "recipes:remove"],
  ShoppingItem: ["shoppingList:addItem", "shoppingList:updateItem", "shoppingList:deleteItem"],
  PlannedMeal: ["mealPlan:add", "mealPlan:update", "mealPlan:remove"],
  PantryOutcome: ["expiry:record", "", ""],
} as const;

const kindValidator = v.union(v.literal("PantryItem"), v.literal("Recipe"), v.literal("ShoppingItem"),
    v.literal("PlannedMeal"), v.literal("PantryOutcome"));
const change = v.object({
  localId: v.string(),
  kind: kindValidator,
  remoteId: v.optional(v.string()),
  deleted: v.optional(v.boolean()),
  checkout: v.optional(v.boolean()),
  expectedGrocery: v.optional(v.object({
    name: v.string(), quantity: v.union(v.number(), v.null()), unit: v.string(),
    category: v.string(), note: v.string(), checked: v.boolean(),
  })),
  fields: v.any(),
  expectedUnit: v.optional(v.string()),
  expectedAmount: v.optional(v.object({
    quantity: v.union(v.number(), v.null()),
    unit: v.union(v.string(), v.null()),
  })),
  expectedRecipe: v.optional(v.object({
    ingredients: v.optional(v.array(v.object({
      name: v.string(), quantity: v.optional(v.number()), unit: v.optional(v.string()), note: v.optional(v.string()),
      mapping: v.optional(v.object({ inventoryItemLabel: v.string() })),
    }))),
    steps: v.optional(v.array(v.object({ text: v.string() }))),
  })),
  recipeLocalId: v.optional(v.string()),
  favorite: v.optional(v.boolean()),
  checked: v.optional(v.boolean()),
  cooked: v.optional(v.boolean()),
  photoId: v.optional(v.id("_storage")),
});
type Change = Infer<typeof change>;
type Home = Id<"households">;
type Result = { localId: string; id: string; merged: boolean };
const uuid = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;

async function authorize(ctx: MutationCtx, householdId: Home) {
  const userId = await getAuthUserId(ctx);
  if (!await getHouseholdMembership(ctx, userId, householdId) || !await ctx.db.get(householdId))
    throw new Error("Permission denied");
  return userId;
}

export const capabilities = query({
  args: { householdId: v.id("households") },
  handler: async (ctx, { householdId }) => {
    await authorize(ctx, householdId);
    return { version: 1, cooking: true, checkout: true, checkoutReview: true, amountReview: true, recipeReview: true };
  },
});

// Match against the whole household in one read, including older outcomes
// and meals outside any list limits. Only the pairing fields leave the server.
async function importCatalog(ctx: MutationCtx, home: Home) {
  const household = await ctx.db.get(home);
  if (!household) throw new Error("Permission denied");
  const entries: { id: string; kind: Change["kind"]; name: string; [key: string]: unknown }[] = [];
  const locations = await ctx.db.query("kitchenLocations").withIndex("by_householdId", q => q.eq("householdId", home)).collect();
  const names = new Map(locations.map(row => [row._id, row.name]));
  for (const row of await ctx.db.query("inventoryItems").withIndex("by_householdId", q => q.eq("householdId", home)).collect()) {
    const food = await ctx.db.get(row.foodItemId);
    entries.push({ id: row._id, kind: "PantryItem", name: food?.name ?? "Unknown",
      location: locationNameToId(names.get(row.locationId) ?? "Pantry"), unit: row.unit });
  }
  for (const row of await ctx.db.query("recipes").withIndex("by_householdId", q => q.eq("householdId", home)).collect())
    entries.push({ id: row._id, kind: "Recipe", name: row.title, photo: !!row.photoUrl });
  for (const list of await ctx.db.query("shoppingLists").withIndex("by_householdId", q => q.eq("householdId", home)).collect()) {
    for (const row of await ctx.db.query("shoppingListItems").withIndex("by_shoppingListId", q => q.eq("shoppingListId", list._id)).collect())
      entries.push({ id: row._id, kind: "ShoppingItem", name: row.name, checked: row.checked });
  }
  for (const row of await ctx.db.query("mealPlanEntries").withIndex("by_householdId_and_date", q => q.eq("householdId", home)).collect())
    entries.push({ id: row._id, kind: "PlannedMeal", name: row.date, slot: row.slot, recipeId: row.recipeId });
  for (const row of await ctx.db.query("pantryOutcomes").withIndex("by_householdId_and_on", q => q.eq("householdId", home)).collect())
    entries.push({ id: row._id, kind: "PantryOutcome", name: row.name, on: row.on, outcome: row.outcome, expiresOn: row.expiresOn });
  entries.sort((a, b) => a.id.localeCompare(b.id));
  const revision = createHash("sha256").update(JSON.stringify([home, household.name, entries])).digest("hex");
  return { householdId: home, name: household.name, revision, entries };
}

export const importPreview = query({
  args: { householdId: v.id("households") },
  handler: async (ctx, { householdId }) => {
    await authorize(ctx, householdId);
    return importCatalog(ctx, householdId);
  },
});

// Import can add a missing recipe image. All other matched data belongs
// to the destination, including nutrition shared by its existing stock.
async function validateImport(ctx: MutationCtx, home: Home, revision: string, changes: Change[]) {
  const catalog = await importCatalog(ctx, home);
  if (catalog.revision !== revision) throw new Error("Import review changed");
  const byId = new Map(catalog.entries.map(row => [row.id, row]));
  const pantry = new Set(catalog.entries.filter(row => row.kind === "PantryItem").map(row => row.name));
  for (const op of changes) {
    if (op.deleted) throw new Error("Cannot delete during import");
    if (op.remoteId !== undefined) {
      const row = byId.get(op.remoteId);
      if (op.kind !== "Recipe" || row?.kind !== "Recipe" || row.photo || !op.photoId ||
          op.favorite !== undefined || Object.keys(op.fields ?? {}).length || op.recipeLocalId !== undefined)
        throw new Error("Cannot overwrite during import");
    }
    if (op.kind === "ShoppingItem" && op.fields?.mergeDuplicate) throw new Error("Cannot merge during import");
    if (op.kind === "PantryItem" && op.fields?.nutritionPer100g && pantry.has(op.fields.name))
      throw new Error("Cannot overwrite during import");
  }
}

// A user can belong to several kitchens. Checking membership on the item
// alone is insufficient when the caller selected a different kitchen.
async function target(ctx: MutationCtx, home: Home, kind: Change["kind"], id: string, unit?: string) {
  const table = { PantryItem: "inventoryItems", Recipe: "recipes", ShoppingItem: "shoppingListItems",
    PlannedMeal: "mealPlanEntries", PantryOutcome: "pantryOutcomes" } as const;
  if (!id.startsWith(table[kind] + "_") || !/^[\w-]{1,150}$/.test(id)) throw new Error("Invalid sync ID");
  const row = await ctx.db.get(id as Id<typeof table[typeof kind]>);
  if (!row) return false;
  const owner = "shoppingListId" in row ? (await ctx.db.get(row.shoppingListId))?.householdId : row.householdId;
  if (owner !== home) throw new Error("Permission denied");
  if (unit !== undefined && (!("unit" in row) || row.unit !== unit)) throw new Error("Pantry unit changed");
  return row;
}

// A relative pantry deduction can share a unit with a concurrent refill.
// Absolute edits must still match the entire amount that the cook reviewed.
async function amountMatches(ctx: MutationCtx, home: Home, op: Change) {
  const expected = op.expectedAmount;
  if (!expected || !op.remoteId || op.deleted || (op.kind !== "PantryItem" && op.kind !== "ShoppingItem") ||
      !op.fields || typeof op.fields !== "object" || Array.isArray(op.fields))
    throw new Error("Invalid amount review");
  const delta = Object.hasOwn(op.fields, "quantityDelta");
  const hasUnit = Object.hasOwn(op.fields, "unit");
  const hasQuantity = Object.hasOwn(op.fields, "quantity");
  if (delta) {
    if (op.kind !== "PantryItem" || !op.expectedUnit || op.expectedUnit !== expected.unit || hasUnit || hasQuantity)
      throw new Error("Invalid amount edit");
  } else if (!hasUnit || !hasQuantity) {
    throw new Error("Invalid amount edit");
  }
  const row = await target(ctx, home, op.kind, op.remoteId);
  if (!row) throw new Error("Server item removed");
  const unit = "unit" in row ? row.unit || null : null;
  const quantity = "quantity" in row ? row.quantity ?? null : null;
  return unit === expected.unit && (delta || quantity === expected.quantity);
}

// recipes:update replaces a whole list and assigns new row IDs. Compare
// ordered content, including pantry links, inside the receipt transaction.
// An independent change to the other section must still go through.
async function recipeMatches(ctx: MutationCtx, home: Home, op: Change) {
  const expected = op.expectedRecipe;
  if (!expected || !op.remoteId || op.deleted || op.kind !== "Recipe" ||
      !op.fields || typeof op.fields !== "object" || Array.isArray(op.fields) ||
      (!expected.steps && !expected.ingredients) ||
      (expected.steps !== undefined) !== Object.hasOwn(op.fields, "steps") ||
      (expected.ingredients !== undefined) !== Object.hasOwn(op.fields, "ingredients"))
    throw new Error("Invalid recipe review");
  if (!await target(ctx, home, "Recipe", op.remoteId)) throw new Error("Server item removed");
  const id = op.remoteId as Id<"recipes">;
  if (expected.steps) {
    const steps = await ctx.db.query("recipeSteps").withIndex("by_recipeId", q => q.eq("recipeId", id)).collect();
    steps.sort((a, b) => a.order - b.order);
    if (steps.length !== expected.steps.length ||
        expected.steps.some((step, index) => steps[index].text.trim() !== step.text.trim())) return false;
  }
  if (expected.ingredients) {
    const ingredients = await ctx.db.query("recipeIngredients").withIndex("by_recipeId", q => q.eq("recipeId", id)).collect();
    ingredients.sort((a, b) => a.order - b.order);
    const optional = (value?: string) => value?.trim() ? value : "";
    if (ingredients.length !== expected.ingredients.length ||
        expected.ingredients.some((item, index) => {
          const row = ingredients[index];
          const { note, mappingLabel } = decodeIngredientMapping(row);
          return row.name.trim() !== item.name.trim() || row.quantity !== item.quantity ||
            optional(row.unit) !== optional(item.unit) || optional(note) !== optional(item.note) ||
            optional(mappingLabel) !== optional(item.mapping?.inventoryItemLabel);
        })) return false;
  }
  return true;
}

// A missing list entry can also mean a capped or partial download.
export const absent = query({
  args: { householdId: v.id("households"), records: v.array(v.object({ kind: kindValidator, id: v.string() })) },
  handler: async (ctx, { householdId, records }) => {
    await authorize(ctx, householdId);
    if (records.length > 200) throw new Error("Invalid lookup size");
    const ids: string[] = [];
    for (const row of records) {
      if (!await target(ctx, householdId, row.kind, row.id)) ids.push(row.id);
    }
    return { ids };
  },
});

async function apply(ctx: MutationCtx, home: Home, op: Change, recipes: Map<string, string>): Promise<Result> {
  const { kind, localId, remoteId, deleted } = op;
  if (!uuid.test(localId) || !op.fields || typeof op.fields !== "object" || Array.isArray(op.fields))
    throw new Error("Invalid sync change");
  const fields: Record<string, unknown> = { ...op.fields };
  for (const key of ["id", "householdId", "visibility", "outcome", "photoUrl"]) {
    if (key === "outcome" && kind === "PantryOutcome") continue;
    if (key === "photoUrl" && fields[key] === null) continue;
    if (Object.hasOwn(fields, key)) throw new Error("Invalid sync field");
  }
  if (kind === "PantryOutcome" && (remoteId || deleted)) throw new Error("Outcomes are append-only");
  if (fields.quantityDelta !== undefined && !op.expectedUnit) throw new Error("Missing pantry unit");
  if (remoteId !== undefined) {
    if (!await target(ctx, home, kind, remoteId, op.expectedUnit)) {
      if (deleted) return { localId, id: remoteId, merged: false };
      throw new Error("Server item removed");
    }
  } else if (deleted) throw new Error("Missing sync ID");

  const [create, update, remove] = paths[kind];
  if (deleted && remoteId) {
    await ctx.runMutation({ path: remove }, { id: remoteId });
    return { localId, id: remoteId, merged: false };
  }
  if (op.recipeLocalId !== undefined) {
    const recipeId = recipes.get(op.recipeLocalId);
    if (!recipeId) throw new Error("Missing linked recipe");
    fields.recipeId = recipeId;
  }
  if (fields.recipeId !== undefined &&
      (typeof fields.recipeId !== "string" || !await target(ctx, home, "Recipe", fields.recipeId)))
    throw new Error("Missing linked recipe");

  let id = remoteId;
  let merged = false;
  if (!id) {
    const created = await ctx.runMutation<Record<string, unknown>, string | { id: string; merged?: boolean }>({ path: create }, { ...fields, householdId: home });
    id = typeof created === "string" ? created : created?.id;
    if (typeof id !== "string" || !id) throw new Error("Missing created ID");
    merged = typeof created !== "string" && created?.merged === true;
  } else if (Object.keys(fields).length) {
    await ctx.runMutation({ path: update }, { ...fields, id });
  }
  if (kind === "Recipe") {
    recipes.set(localId, id);
    if (op.favorite !== undefined)
      await ctx.runMutation({ path: "recipes:setFavorite" }, { id, favorited: op.favorite });
  }
  if (kind === "ShoppingItem" && op.checked !== undefined && !merged)
    await ctx.runMutation({ path: "shoppingList:updateItem" }, { id, checked: op.checked });
  if (kind === "PlannedMeal" && op.cooked !== undefined)
    await ctx.runMutation({ path: "mealPlan:update" }, { id, cooked: op.cooked });
  if (op.photoId) {
    if (kind !== "PantryItem" && kind !== "Recipe") throw new Error("Unexpected photo");
    await ctx.runMutation({ path: "storage:saveStorageId" }, {
      storageId: op.photoId, [kind === "Recipe" ? "recipeId" : "inventoryItemId"]: id,
    });
  }
  return { localId, id, merged };
}

const cook = v.object({
  token: v.string(),
  recipe: v.string(), // Server ID, or local UUID created in this transaction.
  meal: v.optional(v.string()),
  scale: v.number(),
  addMissing: v.boolean(),
});

async function cookInBatch(ctx: MutationCtx, home: Home, args: Infer<typeof cook>, results: Result[]) {
  const resolve = (ref: string) => results.find(row => row.localId === ref)?.id ?? ref;
  if (!uuid.test(args.token) || !Number.isFinite(args.scale) || args.scale <= 0 || args.scale > 100)
    throw new Error("Invalid cooking request");
  const recipeId = resolve(args.recipe);
  if (!await target(ctx, home, "Recipe", recipeId)) throw new Error("Recipe not found");
  const options = { addMissingToShoppingList: args.addMissing, acknowledgeManualChecks: true };
  if (args.meal !== undefined) {
    const id = resolve(args.meal);
    if (!await target(ctx, home, "PlannedMeal", id)) throw new Error("Planned meal not found");
    const meal = await ctx.db.get(id as Id<"mealPlanEntries">);
    const recipe = await ctx.db.get(recipeId as Id<"recipes">);
    if (!meal || !recipe || meal.recipeId !== recipe._id) throw new Error("Planned meal changed");
    const scale = meal.servings && recipe.servings ? meal.servings / recipe.servings : 1;
    if (Math.abs(scale - args.scale) > 1e-8) throw new Error("Planned meal changed");
    return ctx.runMutation<Record<string, unknown>, { shoppingChanges: number }>(
      { path: "mealPlan:cook" }, { ...options, id });
  }
  return ctx.runMutation<Record<string, unknown>, { shoppingChanges: number }>(
    { path: "cooking:cookRecipe" }, { ...options, recipeId, householdId: home, scale: args.scale });
}

export const commit = mutation({
  args: {
    householdId: v.id("households"), device: v.string(), sequence: v.number(),
    changes: v.array(change), cook: v.optional(cook), importRevision: v.optional(v.string()), settle: v.optional(v.boolean()),
  },
  handler: async (ctx, { householdId, device, sequence, changes, cook, importRevision, settle }) => {
    const userId = await authorize(ctx, householdId);
    if (!uuid.test(device) || !Number.isSafeInteger(sequence) || sequence < 1 ||
        (importRevision !== undefined && (cook || !/^[a-f0-9]{64}$/.test(importRevision))) ||
        (!changes.length && !cook && !importRevision) || changes.length > 200 || new Set(changes.map(c => c.localId)).size !== changes.length)
      throw new Error("Invalid sync batch");
    const previous = await ctx.db.query("companionReceipts").withIndex("by_household_user_device", q =>
      q.eq("householdId", householdId).eq("userId", userId).eq("device", device)).unique();
    // Preserve the digest of outstanding requests from clients without cooking.
    const digest = createHash("sha256").update(JSON.stringify(importRevision ? [changes, importRevision] : cook ? [changes, cook] : changes)).digest("hex");
    if (previous?.sequence === sequence) {
      if (previous.digest !== digest) throw new Error("Different sync batch");
      return { device, sequence, householdId, applied: previous.applied, results: previous.results,
        ...(previous.shoppingChanges !== undefined ? { shoppingChanges: previous.shoppingChanges } : {}) };
    }
    if (sequence !== (previous?.sequence ?? 0) + 1) throw new Error("Unexpected sync sequence");
    // After an interrupted upload, settle returns the committed receipt or
    // closes this sequence without writing. A late original cannot run again.
    // A normal delete is idempotent. A checkout can also create a pantry
    // lot or refill an empty one. If another device got there first, close
    // the whole sequence without applying any stock changes or cook.
    let purchaseChanged = false;
    let amountChanged = false;
    let recipeChanged = false;
    if (!settle) for (const op of changes) {
      if (op.expectedRecipe) {
        if (importRevision) throw new Error("Invalid recipe review");
        if (!await recipeMatches(ctx, householdId, op)) recipeChanged = true;
      }
      if (op.expectedAmount) {
        if (importRevision) throw new Error("Invalid amount review");
        if (!await amountMatches(ctx, householdId, op)) amountChanged = true;
      }
      const expected = op.expectedGrocery;
      if (!op.checkout && !expected) continue;
      if (op.kind !== "ShoppingItem" || !op.deleted || !op.remoteId || importRevision)
        throw new Error("Invalid purchase");
      const row = await target(ctx, householdId, op.kind, op.remoteId);
      // A spent lot only needs to protect a newer request. An active
      // purchase also requires the original grocery to still exist.
      if (!row) {
        if (op.checkout) purchaseChanged = true;
      } else if (expected) {
        if (!("shoppingListId" in row)) throw new Error("Invalid purchase");
        // Compare all editable fields from shoppingList:get, including
        // the difference between an unspecified amount and one item.
        const text = (value?: string) => value?.trim() ? value : "";
        if (row.name.trim() !== expected.name || (row.quantity ?? null) !== expected.quantity ||
            (row.unit ?? "").trim() !== expected.unit || row.checked !== expected.checked ||
            text(row.note) !== expected.note || text(row.category) !== expected.category) purchaseChanged = true;
      }
    }
    const applied = !settle && !purchaseChanged && !amountChanged && !recipeChanged;
    if (importRevision && !settle) await validateImport(ctx, householdId, importRevision, changes);
    const results: Result[] = [];
    const recipes = new Map<string, string>();
    if (applied) for (const op of changes) results.push(await apply(ctx, householdId, op, recipes));
    const cooked = cook && applied ? await cookInBatch(ctx, householdId, cook, results) : undefined;
    const receipt = { householdId, device, sequence, applied, results,
      ...(cooked ? { shoppingChanges: cooked.shoppingChanges } : {}) };
    if (previous) await ctx.db.patch(previous._id, {
      digest, sequence, applied, results, shoppingChanges: cooked?.shoppingChanges,
    });
    else await ctx.db.insert("companionReceipts", { ...receipt, digest, userId });
    return receipt;
  },
});
