import { isLinkedWholeFood, isWholeFood, looseStock, noteAllows, partOf } from './ingredient-match';
/** One deterministic allocation shared by the preview and inventory mutation. */
export interface CookingPlan {
  missingIngredients: { name: string; quantity?: number; unit?: string }[];
  checks: { name: string; reason: string }[];
  deductions: { id: string; name: string; quantity: number; unit?: string; remaining: number }[];
  availableCount: number;
  /** Pantry rows (by id) that a counted ingredient matches by name, measured or not. */
  uses?: string[];
}
type Ingredient = { id: string; name: string; quantity?: number; unit?: string; note?: string; mappingLabel?: string };
type Stock = { id: string; name: string; quantity?: number; unit?: string; expiresOn?: string };
type Unit = { labels: string[]; type: string; factor?: number };
const normalize = (value?: string) => (value ?? '').trim().toLowerCase().replace(/\s+/g, ' ');
const epsilon = 0.000001;
/**
 * Converted amounts within this share of a pantry item count as the whole item:
 * 453 g or 454 g of a 1 lb pack, or 240 ml of a 1 cup carton, uses it up instead
 * of leaving a sliver or asking for a little more. Only applies across units,
 * where factors and recipes round.
 */
const conversionTolerance = 0.02;

/** Unit lookup and conversion over the kitchen's unit catalog; null when units can't be compared. */
export function unitConverter(catalog: Unit[]) {
  const units = new Map<string, Unit>();
  for (const unit of catalog) for (const label of unit.labels) if (label) units.set(normalize(label), unit);
  function convert(quantity: number, from?: string, to?: string): number | null {
    const a = normalize(from), b = normalize(to);
    if (a === b) return quantity;
    const source = units.get(a), target = units.get(b);
    if (!source || !target || source.type !== target.type) return null;
    if (source === target) return quantity;
    return source.factor && target.factor ? quantity * source.factor / target.factor : null;
  }
  return { units, convert };
}

/** `mealStarts`: where each meal after the first begins, when several are planned together. */
export function planCooking(ingredients: Ingredient[], stock: Stock[], catalog: Unit[], mealStarts: number[] = []): CookingPlan {
  const { units, convert } = unitConverter(catalog);
  const remaining = stock.map(item => ({ ...item, quantity: item.quantity ?? 0, original: item.quantity ?? 0 }))
    .sort((a, b) => (a.expiresOn || '9999').localeCompare(b.expiresOn || '9999'));
  const plan: CookingPlan = { missingIngredients: [], checks: [], deductions: [], availableCount: 0 };
  const uses = new Set<string>();
  // Whites left from eggs cracked for yolks, and the other way round, within one meal, with the
  // pantry item they came from. `same` is the spare of the part used: 1.5 yolks cracks 2 eggs.
  const cracked: { name: string; part: string; same: boolean; unit?: string; count: number }[] = [];
  if (!ingredients.length) plan.checks.push({ name: 'Recipe', reason: 'This recipe has no ingredients. Add them before tracking inventory automatically.' });
  for (const [index, ingredient] of ingredients.entries()) {
    if (mealStarts.includes(index)) cracked.length = 0;
    if (/\boptional\b|to taste/i.test(ingredient.note ?? '') || units.get(normalize(ingredient.unit))?.type === 'qualitative' || /^(to taste|as needed)$/i.test(ingredient.unit ?? '')) continue;
    // The same name first. When that's short, a fuller name for the same food too
    // ("Pasture Raised Brown Eggs" for "Eggs"); a pantry link the person chose stays exact.
    const wanted = ingredient.mappingLabel || ingredient.name;
    const note = ingredient.note ?? '';
    // An exact name still has to fit what the note asks for, unless the person linked it.
    const exact = remaining.filter(item => normalize(item.name) === normalize(wanted) && (!!ingredient.mappingLabel || noteAllows(item.name, wanted, note)));
    const measured = ingredient.quantity != null && Number.isFinite(ingredient.quantity) && ingredient.quantity > 0;
    // A whole egg is one white and one yolk, but its weight isn't theirs.
    const counted = !ingredient.unit || units.get(normalize(ingredient.unit))?.type === 'count';
    const part = measured && counted ? partOf(ingredient.name) : undefined;
    let fromCracked = 0;
    for (const leftover of part ? cracked : []) {
      // The other part, from eggs this line could have used itself ("kosher egg white" needs kosher eggs),
      // or from the very item a linked line names.
      const source = ingredient.mappingLabel ? normalize(leftover.name) === normalize(ingredient.mappingLabel) : isWholeFood(leftover.name, ingredient.name, note);
      if ((leftover.part === part) !== leftover.same || convert(1, leftover.unit, ingredient.unit) === null || !source) continue;
      const use = Math.min(convert(leftover.count, leftover.unit, ingredient.unit)!, ingredient.quantity! - fromCracked);
      leftover.count -= convert(use, ingredient.unit, leftover.unit)!;
      fromCracked += use;
    }
    const onHand = exact.reduce((total, item) => total + (convert(item.quantity, item.unit, ingredient.unit) ?? 0), 0);
    const short = measured ? onHand < ingredient.quantity! - fromCracked - epsilon : !exact.some(item => item.quantity > epsilon);
    let loose: typeof remaining = [];
    // Eggs a yolk line is linked to leave their whites too.
    let wholeFood = part && ingredient.mappingLabel ? exact.filter(item => isLinkedWholeFood(item.name, ingredient.name)) : [];
    if (short && !ingredient.mappingLabel) {
      const found = looseStock(wanted, remaining.filter(item => item.quantity > epsilon && !exact.includes(item)), note);
      wholeFood = counted ? found.wholeFood : [];
      loose = [...found.asWritten, ...wholeFood];
    }
    const matches = [...exact, ...loose];
    for (const item of matches) if (item.original > epsilon) uses.add(item.id);
    const missing = (quantity?: number) => plan.missingIngredients.push({ name: ingredient.name, quantity, unit: ingredient.unit });
    if (ingredient.quantity == null || !Number.isFinite(ingredient.quantity) || ingredient.quantity <= 0) {
      plan.checks.push({ name: ingredient.name, reason: 'Recipe amount is unspecified. Check it manually; inventory will not be deducted.' });
      if (!matches.some(item => item.quantity > epsilon)) missing();
      continue;
    }
    let needed = ingredient.quantity - fromCracked;
    // Eggs cracked for this line, by pantry item: shells opened, and how much of this part is spare.
    const wholeTaken = new Map<string, { shells: number; spare: number }>();
    const took = (item: { name: string }, shells: number, spare: number) => {
      const known = wholeTaken.get(item.name) ?? { shells: 0, spare: 0 };
      wholeTaken.set(item.name, { shells: known.shells + shells, spare: known.spare + spare });
    };
    const compatible = matches.filter(item => convert(1, ingredient.unit, item.unit) !== null);
    const drawnFrom: typeof remaining = [];
    for (const item of compatible) {
      if (needed <= epsilon) break;
      if (item.quantity > epsilon) drawnFrom.push(item);
      if (wholeFood.includes(item)) {
        // Eggs cracked for a yolk or white are whole shells, from the whole ones on hand: 1.5 yolks takes 2 eggs.
        const intact = Math.floor(convert(item.quantity, item.unit, ingredient.unit)! + epsilon);
        const shells = Math.min(Math.ceil(needed - epsilon), intact);
        if (shells <= 0) continue;
        item.quantity = Math.max(0, item.quantity - convert(shells, ingredient.unit, item.unit)!);
        took(item, shells, Math.max(0, shells - needed));
        needed = Math.max(0, needed - shells);
        continue;
      }
      const wanted = convert(needed, ingredient.unit, item.unit)!;
      if (units.get(normalize(ingredient.unit)) !== units.get(normalize(item.unit)) && Math.abs(wanted - item.quantity) <= item.quantity * conversionTolerance) {
        item.quantity = 0;
        needed = 0;
        break;
      }
      const taken = Math.min(wanted, item.quantity);
      item.quantity -= taken;
      needed -= convert(taken, item.unit, ingredient.unit)!;
    }
    for (const [name, { shells, spare }] of part ? wholeTaken : []) {
      cracked.push({ name, part: part!, same: false, unit: ingredient.unit, count: shells });
      if (spare > epsilon) cracked.push({ name, part: part!, same: true, unit: ingredient.unit, count: spare });
    }
    if (needed > epsilon) {
      const uncertain = matches.some(item => item.quantity > epsilon && convert(1, ingredient.unit, item.unit) === null);
      if (uncertain) plan.checks.push({ name: ingredient.name, reason: `Cannot compare the remaining ${Number(needed.toPrecision(6))} ${ingredient.unit ?? 'units'} with the pantry units. Check and adjust that stock manually.` });
      else missing(Number(needed.toPrecision(6)));
    } else {
      plan.availableCount++;
      // Stock goes soonest-expiring first, but a batch in units the recipe can't be compared with is skipped.
      const passedOver = matches.find(item => item.expiresOn && item.quantity > epsilon && !compatible.includes(item) && drawnFrom.some(other => !other.expiresOn || other.expiresOn > item.expiresOn!));
      if (passedOver) {
        const amount = [Number(passedOver.quantity.toPrecision(6)), passedOver.unit].filter(Boolean).join(' ');
        plan.checks.push({ name: ingredient.name, reason: `The ${amount} expiring ${passedOver.expiresOn} can't be compared with the recipe's ${ingredient.unit ?? 'amount'}, so later stock is used instead. Use the expiring one if you can and adjust the pantry by hand.` });
      }
    }
  }
  plan.uses = [...uses];
  plan.deductions = remaining.filter(item => item.original - item.quantity > epsilon).map(item => ({ id: item.id, name: item.name, quantity: item.original - item.quantity, unit: item.unit, remaining: item.quantity }));
  return plan;
}

/** Multiplies measured amounts, e.g. to cook a recipe for more servings than it's written for. */
export function scaleIngredients<T extends Ingredient>(ingredients: T[], factor: number): T[] {
  if (factor === 1) return ingredients;
  return ingredients.map(ingredient => ingredient.quantity == null ? ingredient : { ...ingredient, quantity: Number((ingredient.quantity * factor).toPrecision(6)) });
}

/**
 * Folds shortages of the same food into one line per comparable unit, converting
 * amounts into the first unit seen (250 ml + 1 l = 1250 ml). Units that can't be
 * compared stay separate. An unspecified amount joins a measured line of the same
 * food rather than adding its own.
 */
export function combineShortages(missing: CookingPlan['missingIngredients'], catalog: Unit[]): CookingPlan['missingIngredients'] {
  const { convert } = unitConverter(catalog);
  const combined: CookingPlan['missingIngredients'] = [];
  for (const item of missing) {
    const sameFood = combined.filter(line => normalize(line.name) === normalize(item.name));
    if (item.quantity == null) {
      if (!sameFood.length) combined.push({ ...item });
      continue;
    }
    const unmeasured = sameFood.find(line => line.quantity == null);
    const line = sameFood.find(line => line.quantity != null && convert(1, item.unit, line.unit) !== null);
    if (line) line.quantity = Number((line.quantity! + convert(item.quantity, item.unit, line.unit)!).toPrecision(6));
    else if (unmeasured) Object.assign(unmeasured, { quantity: item.quantity, unit: item.unit });
    else combined.push({ ...item });
  }
  return combined;
}

/**
 * Shortages for several recipes cooked from one pantry. All ingredients draw on
 * the same stock in turn, so what one meal uses isn't counted again for the next;
 * the remaining needs are then combined per food and unit.
 */
export function planShortages(recipes: Ingredient[][], stock: Stock[], catalog: Unit[]) {
  const ingredients = recipes.flat();
  if (!ingredients.length) return { missingIngredients: [], checks: [] };
  const starts = recipes.slice(0, -1).map((_, index) => recipes.slice(0, index + 1).flat().length);
  const plan = planCooking(ingredients, stock, catalog, starts);
  return { missingIngredients: combineShortages(plan.missingIngredients, catalog), checks: plan.checks };
}
