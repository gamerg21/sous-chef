import { createHash } from "node:crypto";
import { v, type Infer } from "convex/values";
import { mutation, query, type MutationCtx } from "./_generated/server";
import type { Id } from "./_generated/dataModel";
import { getAuthUserId, getHouseholdMembership } from "./helpers";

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
  fields: v.any(),
  expectedUnit: v.optional(v.string()),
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
    return { version: 1, cooking: true };
  },
});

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
    changes: v.array(change), cook: v.optional(cook), settle: v.optional(v.boolean()),
  },
  handler: async (ctx, { householdId, device, sequence, changes, cook, settle }) => {
    const userId = await authorize(ctx, householdId);
    if (!uuid.test(device) || !Number.isSafeInteger(sequence) || sequence < 1 ||
        (!changes.length && !cook) || changes.length > 200 || new Set(changes.map(c => c.localId)).size !== changes.length)
      throw new Error("Invalid sync batch");
    const previous = await ctx.db.query("companionReceipts").withIndex("by_household_user_device", q =>
      q.eq("householdId", householdId).eq("userId", userId).eq("device", device)).unique();
    // Preserve the digest of outstanding requests from clients without cooking.
    const digest = createHash("sha256").update(JSON.stringify(cook ? [changes, cook] : changes)).digest("hex");
    if (previous?.sequence === sequence) {
      if (previous.digest !== digest) throw new Error("Different sync batch");
      return { device, sequence, householdId, applied: previous.applied, results: previous.results,
        ...(previous.shoppingChanges !== undefined ? { shoppingChanges: previous.shoppingChanges } : {}) };
    }
    if (sequence !== (previous?.sequence ?? 0) + 1) throw new Error("Unexpected sync sequence");
    // After an interrupted upload, settle returns the committed receipt or
    // closes this sequence without writing. A late original cannot run again.
    const results: Result[] = [];
    const recipes = new Map<string, string>();
    if (!settle) for (const op of changes) results.push(await apply(ctx, householdId, op, recipes));
    const cooked = cook && !settle ? await cookInBatch(ctx, householdId, cook, results) : undefined;
    const receipt = { householdId, device, sequence, applied: !settle, results,
      ...(cooked ? { shoppingChanges: cooked.shoppingChanges } : {}) };
    if (previous) await ctx.db.patch(previous._id, {
      digest, sequence, applied: !settle, results, shoppingChanges: cooked?.shoppingChanges,
    });
    else await ctx.db.insert("companionReceipts", { ...receipt, digest, userId });
    return receipt;
  },
});
