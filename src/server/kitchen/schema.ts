import { defineSchema, defineTable } from "convex/server";
import { v } from "convex/values";


export const nutritionPer100g = v.object({
  energyKcal: v.optional(v.number()),
  proteinG: v.optional(v.number()),
  carbsG: v.optional(v.number()),
  fatG: v.optional(v.number()),
  sugarsG: v.optional(v.number()),
  fiberG: v.optional(v.number()),
  saltG: v.optional(v.number()),
});

// Package details read from Open Food Facts (`src/lib/food-product.ts`).
export const productPackaging = v.object({
  text: v.optional(v.string()),
  amount: v.optional(v.number()),
  unit: v.optional(v.string()),
  netQuantity: v.optional(v.number()),
  netUnit: v.optional(v.string()),
  count: v.optional(v.number()),
  container: v.optional(v.string()),
  eachAmount: v.optional(v.number()),
  eachUnit: v.optional(v.string()),
});

export const productServing = v.object({
  text: v.optional(v.string()),
  amount: v.optional(v.number()),
  unit: v.optional(v.string()),
  perPackage: v.optional(v.number()),
});

/** Product facts cached on a barcode, shared by the lookup and the table. */
export const barcodeFactFields = {
  brand: v.optional(v.string()),
  genericName: v.optional(v.string()),
  categoriesTags: v.optional(v.array(v.string())),
  ingredientsText: v.optional(v.string()),
  allergensTags: v.optional(v.array(v.string())),
  tracesTags: v.optional(v.array(v.string())),
  labelsTags: v.optional(v.array(v.string())),
  ingredientsAnalysisTags: v.optional(v.array(v.string())),
  nutriscoreGrade: v.optional(v.string()),
  novaGroup: v.optional(v.number()),
  ecoscoreGrade: v.optional(v.string()),
  imageFrontUrl: v.optional(v.string()),
  imageFrontSmallUrl: v.optional(v.string()),
  imageNutritionUrl: v.optional(v.string()),
  imageIngredientsUrl: v.optional(v.string()),
  // Older lookups saved Open Food Facts' raw "nutriments" here.
  nutritionPer100g: v.optional(v.any()),
  nutritionPerServing: v.optional(nutritionPer100g),
  nutritionBasis: v.optional(v.string()),
  packaging: v.optional(productPackaging),
  serving: v.optional(productServing),
  storage: v.optional(v.string()),
  storageText: v.optional(v.string()),
};

export const mealSlot = v.union(
  v.literal("breakfast"),
  v.literal("lunch"),
  v.literal("dinner"),
  v.literal("snack"),
);

export default defineSchema({
  users: defineTable({ name: v.optional(v.string()), email: v.optional(v.string()), image: v.optional(v.string()), emailVerificationTime: v.optional(v.number()), demoExpiresAt: v.optional(v.number()) }).index("email", ["email"]),

  communityConnections: defineTable({userId:v.id("users"), token:v.string()}).index("by_userId",["userId"]),
  publications: defineTable({recipeId:v.id("recipes"), userId:v.id("users"), remoteId:v.string(), revision:v.number(), origin:v.string(), visibility:v.optional(v.string())}).index("by_recipeId",["recipeId"]),
  // `dismissedRevision`: the newest community revision the kitchen chose not to apply.
  recipeOrigins: defineTable({recipeId:v.id("recipes"), remoteId:v.string(), revision:v.number(), origin:v.string(), author:v.string(), dismissedRevision:v.optional(v.number())}).index("by_recipeId",["recipeId"]).index("by_remoteId",["remoteId"]),
  // Community recipes a person hid and cooks they blocked; never sent to the community.
  communityHidden: defineTable({userId:v.id("users"), kind:v.union(v.literal("recipe"),v.literal("author"),v.literal("tip")), key:v.string(), label:v.string()}).index("by_userId",["userId"]).index("by_userId_and_kind_and_key",["userId","kind","key"]),
  // ── Household ──────────────────────────────────────────────────────────
  households: defineTable({
    name: v.string(),
  }),

  // Last committed sequence per companion installation. Only IDs and a
  // digest are retained, never the request body or the session cookie.
  companionReceipts: defineTable({
    householdId: v.id("households"), userId: v.id("users"), device: v.string(),
    sequence: v.number(), digest: v.string(), applied: v.boolean(), shoppingChanges: v.optional(v.number()),
    results: v.array(v.object({ localId: v.string(), id: v.string(), merged: v.boolean() })),
  }).index("by_household_user_device", ["householdId", "userId", "device"]),

  householdMembers: defineTable({
    userId: v.id("users"),
    householdId: v.id("households"),
    role: v.union(
      v.literal("owner"),
      v.literal("admin"),
      v.literal("member"),
    ),
  })
    .index("by_userId", ["userId"])
    .index("by_householdId", ["householdId"])
    .index("by_userId_and_householdId", ["userId", "householdId"]),

  // ── Food & Barcode ─────────────────────────────────────────────────────
  foodItems: defineTable({
    name: v.string(),
    canonicalName: v.optional(v.string()),
  }).index("by_name", ["name"]),

  barcodes: defineTable({
    foodItemId: v.id("foodItems"),
    code: v.string(),
    type: v.string(),
    source: v.string(), // "LOCAL_MANUAL" | "OPEN_FOOD_FACTS"
    manualLocked: v.boolean(),
    ...barcodeFactFields,
    attributionUrl: v.optional(v.string()),
    lastSyncedAt: v.optional(v.number()),
    // `PRODUCT_FACTS_VERSION` the facts were read with; older ones are refetched.
    factsVersion: v.optional(v.number()),
  })
    .index("by_code", ["code"])
    .index("by_foodItemId", ["foodItemId"]),

  // ── Kitchen & Inventory ────────────────────────────────────────────────
  kitchenLocations: defineTable({
    householdId: v.id("households"),
    name: v.string(),
  }).index("by_householdId", ["householdId"]),

  inventoryItems: defineTable({
    householdId: v.id("households"),
    foodItemId: v.id("foodItems"),
    locationId: v.id("kitchenLocations"),
    quantity: v.number(),
    unit: v.string(),
    expiresOn: v.optional(v.string()),
    category: v.optional(v.string()),
    notes: v.optional(v.string()),
    photoUrl: v.optional(v.string()),
    barcode: v.optional(v.string()),
    // Hand-entered facts per 100 g; shared by every batch of the same food.
    nutritionPer100g: v.optional(nutritionPer100g),
  })
    .index("by_householdId", ["householdId"])
    .index("by_locationId", ["locationId"])
    .index("by_foodItemId", ["foodItemId"])
    .index("by_householdId_and_expiresOn", ["householdId", "expiresOn"]),

  // ── Units ──────────────────────────────────────────────────────────────
  units: defineTable({
    slug: v.string(),
    name: v.string(),
    abbr: v.optional(v.string()),
    unitType: v.string(), // "count" | "volume" | "mass" | etc.
    system: v.string(), // "us" | "metric" | "neutral"
    baseUnitId: v.optional(v.id("units")),
    toBaseFactor: v.optional(v.number()),
    isCommon: v.boolean(),
    isEnabled: v.boolean(),
  })
    .index("by_slug", ["slug"])
    .index("by_name", ["name"])
    .index("by_unitType_and_isCommon_and_isEnabled", [
      "unitType",
      "isCommon",
      "isEnabled",
    ]),

  unitAliases: defineTable({
    unitId: v.id("units"),
    alias: v.string(),
    priority: v.number(),
  })
    .index("by_unitId", ["unitId"])
    .index("by_alias", ["alias"])
    .index("by_unitId_and_alias", ["unitId", "alias"]),

  ingredientUnitProfiles: defineTable({
    ingredientKey: v.string(),
    defaultUnitId: v.optional(v.id("units")),
  }).index("by_ingredientKey", ["ingredientKey"]),

  ingredientUnitProfileRecommendations: defineTable({
    profileId: v.id("ingredientUnitProfiles"),
    unitId: v.id("units"),
    rank: v.number(),
  })
    .index("by_profileId", ["profileId"])
    .index("by_profileId_and_unitId", ["profileId", "unitId"])
    .index("by_profileId_and_rank", ["profileId", "rank"]),

  // ── Recipes ────────────────────────────────────────────────────────────
  recipes: defineTable({
    householdId: v.id("households"),
    title: v.string(),
    description: v.optional(v.string()),
    photoUrl: v.optional(v.string()),
    tags: v.optional(v.array(v.string())),
    visibility: v.string(), // "private" | "household" | "public" | "unlisted"
    servings: v.optional(v.number()),
    totalTimeMinutes: v.optional(v.number()),
    caloriesKcal: v.optional(v.number()),
    proteinGrams: v.optional(v.number()),
    carbsGrams: v.optional(v.number()),
    fatGrams: v.optional(v.number()),
    sourceUrl: v.optional(v.string()),
    notes: v.optional(v.string()),
    favorited: v.boolean(),
    lastCookedAt: v.optional(v.number()),
  })
    .index("by_householdId", ["householdId"])
    .index("by_visibility", ["visibility"]),

  recipeIngredients: defineTable({
    recipeId: v.id("recipes"),
    foodItemId: v.optional(v.id("foodItems")),
    name: v.string(),
    quantity: v.optional(v.number()),
    unit: v.optional(v.string()),
    note: v.optional(v.string()),
    // Label of the inventory item this ingredient maps to. Legacy rows
    // encode this as a "MAPPING:<label>" prefix in `note` instead — read
    // through decodeIngredientMapping() in helpers.ts.
    mappingLabel: v.optional(v.string()),
    order: v.number(),
  })
    .index("by_recipeId", ["recipeId"])
    .index("by_foodItemId", ["foodItemId"]),

  recipeSteps: defineTable({
    recipeId: v.id("recipes"),
    text: v.string(),
    order: v.number(),
  }).index("by_recipeId", ["recipeId"]),

  // ── Shopping List ──────────────────────────────────────────────────────
  shoppingLists: defineTable({
    householdId: v.id("households"),
  }).index("by_householdId", ["householdId"]),

  shoppingListItems: defineTable({
    shoppingListId: v.id("shoppingLists"),
    foodItemId: v.optional(v.id("foodItems")),
    name: v.string(),
    quantity: v.optional(v.number()),
    unit: v.optional(v.string()),
    category: v.optional(v.string()),
    checked: v.boolean(),
    note: v.optional(v.string()),
    source: v.optional(v.string()), // "manual" | "from-recipe" | "low-stock"
    recipeId: v.optional(v.id("recipes")),
  })
    .index("by_shoppingListId", ["shoppingListId"])
    .index("by_foodItemId", ["foodItemId"]),

  // ── Meal Plan ──────────────────────────────────────────────────────────
  mealPlanEntries: defineTable({
    householdId: v.id("households"),
    date: v.string(), // "YYYY-MM-DD" on the kitchen's calendar
    slot: mealSlot,
    recipeId: v.id("recipes"),
    // Servings to cook; recipe amounts scale by servings / recipe.servings.
    servings: v.optional(v.number()),
    note: v.optional(v.string()),
    cookedAt: v.optional(v.number()),
  })
    .index("by_householdId_and_date", ["householdId", "date"])
    .index("by_recipeId", ["recipeId"]),

  // ── Community ──────────────────────────────────────────────────────────
  communityRecipeLikes: defineTable({
    recipeId: v.id("recipes"),
    userId: v.id("users"),
  })
    .index("by_recipeId", ["recipeId"])
    .index("by_userId", ["userId"])
    .index("by_recipeId_and_userId", ["recipeId", "userId"]),

  communityRecipeSaves: defineTable({
    recipeId: v.id("recipes"),
    userId: v.id("users"),
  })
    .index("by_recipeId", ["recipeId"])
    .index("by_userId", ["userId"])
    .index("by_recipeId_and_userId", ["recipeId", "userId"]),

  // ── Extensions ─────────────────────────────────────────────────────────
  extensionListings: defineTable({
    name: v.string(),
    description: v.string(),
    category: v.string(),
    tags: v.optional(v.array(v.string())),
    authorName: v.string(),
    authorUrl: v.optional(v.string()),
    pricing: v.string(), // "free" | "paid" | "trial"
    rating: v.optional(v.number()),
    installs: v.number(),
    permissions: v.optional(v.array(v.string())),
    enabled: v.boolean(),
  })
    .index("by_category", ["category"])
    .index("by_enabled", ["enabled"]),

  installedExtensions: defineTable({
    extensionId: v.id("extensionListings"),
    householdId: v.id("households"),
    enabled: v.boolean(),
    needsConfiguration: v.boolean(),
    configuration: v.optional(v.string()),
  })
    .index("by_householdId", ["householdId"])
    .index("by_extensionId", ["extensionId"])
    .index("by_extensionId_and_householdId", ["extensionId", "householdId"]),

  // ── Integrations ───────────────────────────────────────────────────────
  integrations: defineTable({
    householdId: v.id("households"),
    provider: v.string(),
    name: v.string(),
    description: v.string(),
    status: v.string(), // "connected" | "disconnected" | "error"
    scopes: v.optional(v.array(v.string())),
    accessToken: v.optional(v.string()),
    refreshToken: v.optional(v.string()),
    expiresAt: v.optional(v.number()),
    lastSyncAt: v.optional(v.number()),
    config: v.optional(v.string()),
  })
    .index("by_householdId", ["householdId"])
    .index("by_provider", ["provider"])
    .index("by_householdId_and_provider", ["householdId", "provider"]),

  // ── AI Provider Settings ───────────────────────────────────────────────
  aiProviderSettings: defineTable({
    householdId: v.id("households"),
    providerId: v.string(),
    providerName: v.string(),
    apiKey: v.optional(v.string()),
    model: v.optional(v.string()),
    status: v.string(), // "ready" | "needs-key" | "error"
    isActive: v.boolean(),
    lastTestedAt: v.optional(v.number()),
  })
    .index("by_householdId", ["householdId"])
    .index("by_providerId", ["providerId"])
    .index("by_householdId_and_providerId", ["householdId", "providerId"]),

  // ── User Preferences ──────────────────────────────────────────────────
  userPreferences: defineTable({
    userId: v.id("users"),
    activeHouseholdId: v.optional(v.id("households")),
    measurementSystem: v.string(), // "metric" | "imperial"
    defaultWeightUnit: v.string(),
    defaultVolumeUnit: v.string(),
    timezone: v.optional(v.string()),
    dateFormat: v.optional(v.string()),
    // Expiry reminders: the "expiring soon" window in days (default 3).
    expiringWithinDays: v.optional(v.number()),
  })
    .index("by_userId", ["userId"]),

  // ── Pantry outcomes ───────────────────────────────────────────────────
  // What became of dated items when they left the pantry: cooked or marked
  // used ("used"), or thrown away ("wasted"). `on` is the cook's local day.
  // `clientId` is the iOS app's own ID for an outcome it recorded, so pushing
  // it again doesn't count it twice.
  pantryOutcomes: defineTable({
    householdId: v.id("households"),
    name: v.string(),
    outcome: v.union(v.literal("used"), v.literal("wasted")),
    on: v.string(),
    expiresOn: v.optional(v.string()),
    clientId: v.optional(v.string()),
  })
    .index("by_householdId_and_on", ["householdId", "on"])
    .index("by_householdId_and_clientId", ["householdId", "clientId"]),

  // ── User Unit Usage ───────────────────────────────────────────────────
  userUnitUsage: defineTable({
    userId: v.id("users"),
    unitId: v.id("units"),
    count: v.number(),
    lastUsedAt: v.number(),
  })
    .index("by_userId_and_unitId", ["userId", "unitId"])
    .index("by_userId_and_lastUsedAt", ["userId", "lastUsedAt"]),

  userIngredientUnitPreferences: defineTable({
    userId: v.id("users"),
    ingredientKey: v.string(),
    unitId: v.id("units"),
    count: v.number(),
    lastUsedAt: v.number(),
  })
    .index("by_userId_and_ingredientKey_and_unitId", [
      "userId",
      "ingredientKey",
      "unitId",
    ])
    .index("by_userId_and_ingredientKey_and_lastUsedAt", [
      "userId",
      "ingredientKey",
      "lastUsedAt",
    ]),

  // ── Media Assets ──────────────────────────────────────────────────────
  mediaAssets: defineTable({
    url: v.string(),
    recipeId: v.optional(v.id("recipes")),
    inventoryItemId: v.optional(v.id("inventoryItems")),
  })
    .index("by_recipeId", ["recipeId"])
    .index("by_inventoryItemId", ["inventoryItemId"]),

  // ── Admin Users ────────────────────────────────────────────────────────
  appAdmins: defineTable({
    userId: v.id("users"),
  }).index("by_userId", ["userId"]),

  // ── Auth Rate Limiting ────────────────────────────────────────────────
  authRateLimitEvents: defineTable({
    scope: v.string(),
    subjectHash: v.string(),
    ipHash: v.string(),
    windowStart: v.number(),
    count: v.number(),
  })
    .index("by_scope", ["scope"])
    .index("by_windowStart", ["windowStart"])
    .index("by_scope_and_subjectHash_and_ipHash_and_windowStart", [
      "scope",
      "subjectHash",
      "ipHash",
      "windowStart",
    ]),
});
