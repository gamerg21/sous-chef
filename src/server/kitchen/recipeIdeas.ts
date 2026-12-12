import { createHash } from 'node:crypto';
import { ConvexError, v } from 'convex/values';
import { action, internalMutation, query, type ActionCtx, type QueryCtx } from './_generated/server';
import { internal } from './_generated/api';
import type { Id } from './_generated/dataModel';
import { getAuthUserId, resolveHouseholdId } from './helpers';
import { checkAndRecordRateLimit } from './rateLimit';
import { decryptSecret } from './secrets';
import { generateRecipeWithProvider, type AiRecipeDraft } from './lib/recipeAi';

type Home = Id<'households'>;
type Review = { householdId: Home; revision: string };
const reviewFields = { householdId: v.id('households'), revision: v.string() };

async function inputs(ctx: QueryCtx, requested?: Home) {
  const userId = await getAuthUserId(ctx);
  const householdId = await resolveHouseholdId(ctx, userId, requested);
  const home = householdId && await ctx.db.get(householdId);
  if (!householdId || !home) throw new ConvexError('Create a kitchen first.');
  const settings = await ctx.db.query('aiProviderSettings').withIndex('by_householdId', q => q.eq('householdId', householdId)).take(10);
  const setting = settings.find(item => item.isActive);
  if (!setting?.apiKey || !setting.model?.trim()) throw new ConvexError('Choose a provider, API key, and model in Integrations first.');
  const stock = await ctx.db.query('inventoryItems').withIndex('by_householdId', q => q.eq('householdId', householdId)).take(101);
  if (stock.length > 100) throw new ConvexError('Pantry ideas currently supports kitchens with up to 100 inventory batches.');
  const pantry = await Promise.all(stock.filter(item => item.quantity > 0).map(async item => ({
    name: (await ctx.db.get(item.foodItemId))?.name.slice(0, 200) ?? 'Unknown',
    quantity: item.quantity, unit: item.unit.slice(0, 80),
  })));
  if (!pantry.length) throw new ConvexError('Add a few pantry items first.');
  const info = { householdId, name: home.name, provider: setting.providerId, model: setting.model, count: pantry.length };
  const revision = createHash('sha256').update(JSON.stringify([info, pantry])).digest('hex');
  return { info: { ...info, revision }, apiKey: setting.apiKey, pantry };
}

// Reading the disclosure never contacts an AI provider or spends a draft.
export const preview = query({
  args: { householdId: v.id('households') },
  handler: async (ctx, args) => (await inputs(ctx, args.householdId)).info,
});

export const prepare = internalMutation({
  args: { review: v.optional(v.object(reviewFields)) },
  handler: async (ctx, { review }) => {
    const { info, apiKey, pantry } = await inputs(ctx, review?.householdId);
    if (review && review.revision !== info.revision) throw new ConvexError('Recipe idea review changed');
    const { householdId, provider, model } = info;
    const allowed = await checkAndRecordRateLimit(ctx, { scope: 'recipe-ideas', subject: householdId, windowMs: 60000, max: 3 });
    if (!allowed) throw new ConvexError('Your kitchen has requested several drafts. Wait a minute before trying again.');
    return { householdId, provider, model, apiKey, pantry };
  },
});

async function draftFor(ctx: ActionCtx, preferences: string, review?: Review):
    Promise<{ draft: AiRecipeDraft; provider: string; model: string }> {
  if (preferences.length > 1000) throw new ConvexError('Keep preferences under 1,000 characters.');
  const context = await ctx.runMutation(internal.recipeIdeas.prepare, review ? { review } : {});
  let apiKey: string;
  try { apiKey = await decryptSecret(context.apiKey); }
  catch { throw new ConvexError('The saved provider key cannot be opened. Reconfigure it in Integrations.'); }
  try {
    const draft = await generateRecipeWithProvider(context.provider, context.model, apiKey, context.pantry, preferences);
    return { draft, provider: context.provider, model: context.model };
  } catch (error) {
    throw new ConvexError(error instanceof Error ? error.message : 'Could not generate a recipe draft.');
  }
}

// Existing clients use the web account's active kitchen. Keep reviewed requests
// distinct so an older server can never silently select that default instead.
export const generate = action({
  args: { preferences: v.string() },
  handler: (ctx, args) => draftFor(ctx, args.preferences),
});

export const generateReviewed = action({
  args: { ...reviewFields, preferences: v.string() },
  handler: async (ctx, { preferences, ...review }) => ({
    ...review, ...await draftFor(ctx, preferences, review),
  }),
});
