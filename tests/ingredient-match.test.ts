import { readFileSync } from 'node:fs';
import { describe, expect, test } from 'vitest';
import { planCooking, planShortages } from '../src/lib/cooking-plan';
import { stockCovers } from '../src/lib/ingredient-match';
import groups from './fixtures/ingredient-match-cases.json';

describe('matching a recipe ingredient to a pantry name', () => {
  // iOS's `IngredientMatchTests` runs the same file.
  for (const group of groups) {
    test.each(group.cases.map((item) => [item.pantry, item.recipe, item.matches] as const))(`${group.about}: pantry "%s" for recipe "%s" is %s`, (pantry, recipe, matches) => {
      expect(stockCovers(pantry, recipe)).toBe(matches);
    });
  }

  test('the word list is the same file on iOS', () => {
    const web = readFileSync(new URL('../src/lib/ingredient-words.json', import.meta.url), 'utf8');
    expect(readFileSync(new URL('../ios/SousChef/Domain/IngredientWords.json', import.meta.url), 'utf8')).toBe(web);
  });
});

describe('the cooking plan', () => {
  const catalog = [{ labels: ['each'], type: 'count' }, { labels: ['tbsp'], type: 'volume', factor: 15 }];
  const eggs = (quantity: number) => [{ id: '1', name: 'Eggs', quantity, unit: 'each' }];

  test('uses a pantry item whose name is the same food named more fully', () => {
    const brown = { id: 'brown', name: 'Pasture Raised Brown Eggs', quantity: 12, unit: 'each' };
    const plan = planCooking(eggs(4), [brown], catalog);
    expect(plan.missingIngredients).toEqual([]);
    expect(plan.deductions).toEqual([{ id: 'brown', name: brown.name, quantity: 4, unit: 'each', remaining: 8 }]);
  });

  test('still reports another food as missing', () => {
    expect(planCooking(eggs(2), [{ id: 'n', name: 'Egg noodles', quantity: 1, unit: 'each' }], catalog).missingIngredients.map((item) => item.name)).toEqual(['Eggs']);
  });

  test('uses the exact name first, then a fuller one, even when the exact one is out', () => {
    const brown = { id: 'brown', name: 'Pasture Raised Brown Eggs', quantity: 12, unit: 'each', expiresOn: '2026-12-01' };
    const out = planCooking(eggs(4), [{ id: 'plain', name: 'Eggs', quantity: 0, unit: 'each' }, brown], catalog);
    expect(out.missingIngredients).toEqual([]);
    expect(out.deductions.map((item) => [item.id, item.quantity])).toEqual([['brown', 4]]);
    const some = planCooking(eggs(4), [brown, { id: 'plain', name: 'Eggs', quantity: 2, unit: 'each', expiresOn: '2027-01-01' }], catalog);
    expect(some.deductions.map((item) => [item.id, item.quantity])).toEqual([['brown', 2], ['plain', 2]]);
  });

  test('pools fuller names of the same food, part-of-food stock first', () => {
    const happy = { id: 'happy', name: 'Happy Egg Free Range Eggs', quantity: 2, unit: 'each', expiresOn: '2026-12-01' };
    const vital = { id: 'vital', name: 'Vital Farms Pasture-Raised Eggs', quantity: 12, unit: 'each', expiresOn: '2027-01-01' };
    const plan = planCooking(eggs(4), [happy, vital], catalog);
    expect(plan.missingIngredients).toEqual([]);
    expect(plan.deductions.map((item) => [item.id, item.quantity])).toEqual([['happy', 2], ['vital', 2]]);
    const whites = { id: 'whites', name: 'Liquid egg whites', quantity: 1, unit: 'each', expiresOn: '2027-02-01' };
    const whole = { id: 'whole', name: 'Eggs', quantity: 12, unit: 'each', expiresOn: '2026-12-01' };
    const fromWhites = planCooking([{ id: '1', name: 'egg whites', quantity: 4, unit: 'each' }], [whole, whites], catalog);
    expect(fromWhites.missingIngredients).toEqual([]);
    expect(Object.fromEntries(fromWhites.deductions.map((item) => [item.id, item.quantity]))).toEqual({ whites: 1, whole: 3 });
  });

  test('cracks each egg once for its yolk and white', () => {
    const parts = [{ id: '1', name: 'egg yolks', quantity: 3, unit: 'each' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each' }];
    const plenty = planCooking(parts, [{ id: 'eggs', name: 'Pasture Raised Brown Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(plenty.missingIngredients).toEqual([]);
    expect(plenty.deductions.map((item) => [item.id, item.quantity])).toEqual([['eggs', 3]]);
    const justEnough = planCooking(parts, [{ id: 'eggs', name: 'Eggs', quantity: 3, unit: 'each' }], catalog);
    expect(justEnough.missingIngredients).toEqual([]);
    expect(justEnough.availableCount).toBe(2);
    // Flan: whole eggs and extra yolks.
    const flan = planCooking([{ id: '1', name: 'Eggs', quantity: 3, unit: 'each' }, { id: '2', name: 'egg yolks', quantity: 2, unit: 'each' }], [{ id: 'eggs', name: 'Pasture Raised Brown Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(flan.missingIngredients).toEqual([]);
    expect(flan.deductions.map((item) => [item.id, item.quantity])).toEqual([['eggs', 5]]);
  });

  test('keeps the other part of a cracked egg for the same food, within one meal', () => {
    const egg = [{ id: 'eggs', name: 'Eggs', quantity: 1, unit: 'each' }];
    const duck = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each' }, { id: '2', name: 'duck egg white', quantity: 1, unit: 'each' }], egg, catalog);
    expect(duck.missingIngredients.map((item) => item.name)).toEqual(['duck egg white']);
    const noodles = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each' }, { id: '2', name: 'egg yolk noodles', quantity: 1, unit: 'each' }], egg, catalog);
    expect(noodles.missingIngredients.map((item) => item.name)).toEqual(['egg yolk noodles']);
    // Only a yolk or white is a part, a leftover keeps its unit, and liquid egg can't be separated.
    const ravioli = planCooking([{ id: '1', name: 'egg yolk ravioli', quantity: 2, unit: 'each' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each' }],
      [{ id: 'pasta', name: 'Egg Ravioli', quantity: 10, unit: 'each' }, { id: 'eggs', name: 'Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(ravioli.deductions.find((item) => item.id === 'eggs')?.quantity).toBe(2);
    const slices = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each' }, { id: '2', name: 'egg whites', quantity: 1, unit: 'slice' }], egg, [...catalog, { labels: ['slice'], type: 'count' }]);
    expect(slices.missingIngredients.map((item) => item.name)).toEqual(['egg whites']);
    const liquid = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each' }], [{ id: 'liquid', name: 'Liquid Whole Eggs', quantity: 1, unit: 'each' }], catalog);
    expect(liquid.missingIngredients.map((item) => item.name)).toEqual(['egg yolk']);
    // Yolks linked to a carton of eggs leave its whites too.
    const linked = planCooking([{ id: '1', name: 'egg yolks', quantity: 3, unit: 'each', mappingLabel: 'Vital Farms Eggs' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each' }],
      [{ id: 'happy', name: 'Happy Egg Eggs', quantity: 12, unit: 'each', expiresOn: '2026-12-01' }, { id: 'vital', name: 'Vital Farms Eggs', quantity: 12, unit: 'each', expiresOn: '2027-01-01' }], catalog);
    expect(linked.missingIngredients).toEqual([]);
    expect(linked.deductions.map((item) => [item.id, item.quantity])).toEqual([['vital', 3]]);
    // A leftover only goes to a plain, unlinked line, and processed eggs aren't split.
    const linkedWhite = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each' }, { id: '2', name: 'egg white', quantity: 1, unit: 'each', mappingLabel: 'Carton Egg Whites' }], egg, catalog);
    expect(linkedWhite.missingIngredients.map((item) => item.name)).toEqual(['egg white']);
    const kosher = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each' }, { id: '2', name: 'kosher egg white', quantity: 1, unit: 'each' }], egg, catalog);
    expect(kosher.missingIngredients.map((item) => item.name)).toEqual(['kosher egg white']);
    const brine = planCooking([{ id: '1', name: 'egg white', quantity: 1, unit: 'each' }], [{ id: 'b', name: 'Eggs in Brine, Hard-Boiled', quantity: 1, unit: 'each' }], catalog);
    expect(brine.missingIngredients.map((item) => item.name)).toEqual(['egg white']);
    // A leftover goes to any line its eggs could have filled.
    const fresh = planCooking([{ id: '1', name: 'fresh egg yolks', quantity: 3, unit: 'each' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each' }],
      [{ id: 'eggs', name: 'Farm Fresh Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(fresh.deductions.map((item) => [item.id, item.quantity])).toEqual([['eggs', 3]]);
    const kosherEggs = planCooking([{ id: '1', name: 'kosher egg yolks', quantity: 3, unit: 'each' }, { id: '2', name: 'kosher egg whites', quantity: 2, unit: 'each' }],
      [{ id: 'eggs', name: 'Kosher Eggs', quantity: 3, unit: 'each' }], catalog);
    expect(kosherEggs.missingIngredients).toEqual([]);
    // Both parts linked to the same carton crack each egg once.
    const bothLinked = planCooking([{ id: '1', name: 'egg yolks', quantity: 2, unit: 'each', mappingLabel: 'Eggs' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each', mappingLabel: 'Eggs' }],
      [{ id: 'eggs', name: 'Eggs', quantity: 2, unit: 'each' }], catalog);
    expect(bothLinked.missingIngredients).toEqual([]);
    const kosherLinked = planCooking([{ id: '1', name: 'kosher egg yolks', quantity: 3, unit: 'each', mappingLabel: 'Eggs' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each' }],
      [{ id: 'eggs', name: 'Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(kosherLinked.deductions.map((item) => item.quantity)).toEqual([3]);
    // Half a yolk still takes a whole egg, and JUST Egg can't be separated.
    const half = planCooking([{ id: '1', name: 'egg yolks', quantity: 1.5, unit: 'each' }], [{ id: 'eggs', name: 'Eggs', quantity: 2, unit: 'each' }], catalog);
    expect(half.deductions.map((item) => item.quantity)).toEqual([2]);
    const just = planCooking([{ id: '1', name: 'egg yolk', quantity: 1, unit: 'each', mappingLabel: 'JUST Egg' }, { id: '2', name: 'egg white', quantity: 1, unit: 'each', mappingLabel: 'JUST Egg' }],
      [{ id: 'just', name: 'JUST Egg', quantity: 1, unit: 'each' }], catalog);
    expect(just.missingIngredients.map((item) => item.name)).toEqual(['egg white']);
    // A rounded-up egg's spare part fills a later line of that part, and only intact shells are cracked.
    const spare = planCooking([{ id: '1', name: 'egg yolks', quantity: 1.5, unit: 'each' }, { id: '2', name: 'egg yolks', quantity: 0.5, unit: 'each' }],
      [{ id: 'eggs', name: 'Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(spare.deductions.map((item) => item.quantity)).toEqual([2]);
    const halfShell = planCooking([{ id: '1', name: 'egg yolk', quantity: 0.5, unit: 'each' }], [{ id: 'eggs', name: 'Eggs', quantity: 0.5, unit: 'each' }], catalog);
    expect(halfShell.missingIngredients.map((item) => item.name)).toEqual(['egg yolk']);
    // Linked lines don't crack eggs that aren't for baking.
    const scotch = planCooking([{ id: '1', name: 'egg yolks', quantity: 2, unit: 'each', mappingLabel: 'Scotch Eggs' }, { id: '2', name: 'egg whites', quantity: 2, unit: 'each', mappingLabel: 'Scotch Eggs' }],
      [{ id: 's', name: 'Scotch Eggs', quantity: 2, unit: 'each' }], catalog);
    expect(scotch.missingIngredients.map((item) => item.name)).toEqual(['egg whites']);
    // Monday's yolks don't leave whites for Tuesday: cooking Monday uses the eggs up.
    const week = planShortages([[{ id: '1', name: 'egg yolks', quantity: 3, unit: 'each' }], [{ id: '2', name: 'egg whites', quantity: 2, unit: 'each' }]],
      [{ id: 'eggs', name: 'Eggs', quantity: 3, unit: 'each' }], catalog);
    expect(week.missingIngredients).toEqual([{ name: 'egg whites', quantity: 2, unit: 'each' }]);
  });

  test('reads what an imported note asks for', () => {
    const lb = [{ labels: ['lb'], type: 'mass', factor: 453.6 }];
    const beef = planCooking([{ id: '1', name: 'beef', quantity: 1, unit: 'lb', note: 'cubed' }], [{ id: 'g', name: 'Ground Beef', quantity: 2, unit: 'lb' }], lb);
    expect(beef.deductions).toEqual([]);
    const separated = planCooking([{ id: '1', name: 'eggs', quantity: 4, unit: 'each', note: 'large; separated' }], [{ id: 'l', name: 'Liquid Whole Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(separated.deductions).toEqual([]);
    const plain = planCooking([{ id: '1', name: 'eggs', quantity: 4, unit: 'each', note: 'large; separated' }], [{ id: 'e', name: 'Pasture Raised Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(plain.missingIngredients).toEqual([]);
    // An exact name has to fit the note too, and a "not" in the note rules a word out.
    // In a note, "cooked and crumbled" is a step: an exact name still counts, but stock labelled raw doesn't.
    expect(planCooking([{ id: '1', name: 'bacon', quantity: 1, unit: 'lb', note: 'cooked and crumbled' }], [{ id: 'b', name: 'Bacon', quantity: 2, unit: 'lb' }], lb).deductions.map((item) => item.id)).toEqual(['b']);
    expect(planCooking([{ id: '1', name: 'shrimp', quantity: 1, unit: 'lb', note: 'cooked' }], [{ id: 'r', name: 'Large Raw Shrimp', quantity: 2, unit: 'lb' }], lb).deductions).toEqual([]);
    // An exact name is checked only against what the note adds.
    expect(planCooking([{ id: '1', name: 'pickled eggs', quantity: 2, unit: 'each', note: 'sliced' }], [{ id: 'p', name: 'Pickled Eggs', quantity: 6, unit: 'each' }], catalog).missingIngredients).toEqual([]);
    expect(planCooking([{ id: '1', name: 'tomatoes', quantity: 2, unit: 'each', note: 'diced' }], [{ id: 't', name: 'Fresh Tomatoes', quantity: 6, unit: 'each' }], catalog).missingIngredients).toEqual([]);
    expect(planCooking([{ id: '1', name: 'raw shrimp', quantity: 1, unit: 'lb', note: 'not pre-cooked' }], [{ id: 'r', name: 'Raw Shrimp', quantity: 2, unit: 'lb' }], lb).missingIngredients).toEqual([]);
    // "Fresh" in the recipe needs the label to say fresh whenever it says diced, canned or packed in something.
    expect(planCooking([{ id: '1', name: 'fresh tomatoes', quantity: 2, unit: 'each', note: 'diced' }], [{ id: 'c', name: 'Diced Tomatoes', quantity: 6, unit: 'each' }], catalog).deductions).toEqual([]);
    expect(planCooking([{ id: '1', name: 'fresh tuna', quantity: 1, unit: 'lb', note: 'in water' }], [{ id: 't', name: 'Tuna in Water', quantity: 2, unit: 'lb' }], lb).deductions).toEqual([]);
    // An exact name's own words don't clash with its note, and "or" offers alternatives.
    expect(planCooking([{ id: '1', name: 'whole almonds', quantity: 1, unit: 'cup', note: 'chopped' }], [{ id: 'a', name: 'Whole almonds', quantity: 2, unit: 'cup' }], [{ labels: ['cup'], type: 'volume', factor: 240 }]).missingIngredients).toEqual([]);
    expect(planCooking([{ id: '1', name: 'fresh spinach', quantity: 1, unit: 'lb', note: 'cooked and drained' }], [{ id: 's', name: 'Fresh spinach', quantity: 2, unit: 'lb' }], lb).missingIngredients).toEqual([]);
    expect(planCooking([{ id: '1', name: 'blueberries', quantity: 1, unit: 'lb', note: 'fresh or frozen' }], [{ id: 'b', name: 'Frozen blueberries', quantity: 2, unit: 'lb' }], lb).missingIngredients).toEqual([]);
    expect(planCooking([{ id: '1', name: 'fresh lemon juice', quantity: 1, unit: 'lb' }], [{ id: 'j', name: 'Lemon juice', quantity: 2, unit: 'lb' }], lb).missingIngredients).toEqual([]);
    // A negated note rules things out; it never lets them in.
    expect(planCooking([{ id: '1', name: 'chicken breast', quantity: 1, unit: 'lb', note: 'not packed in water' }], [{ id: 'w', name: 'Chicken Breast in Water', quantity: 2, unit: 'lb' }], lb).deductions).toEqual([]);
    expect(planCooking([{ id: '1', name: 'chicken breast', quantity: 1, unit: 'lb', note: 'not canned or shredded' }], [{ id: 's', name: 'Shredded Chicken Breast', quantity: 2, unit: 'lb' }], lb).deductions).toEqual([]);
    // A word the recipe names itself doesn't rule its own food out.
    expect(planCooking([{ id: '1', name: 'canned chicken', quantity: 1, unit: 'lb', note: 'in water, drained' }], [{ id: 'c', name: 'Canned chicken', quantity: 2, unit: 'lb' }], lb).deductions.map((item) => item.id)).toEqual(['c']);
    const cups = [{ labels: ['cup'], type: 'volume', factor: 240 }];
    expect(planCooking([{ id: '1', name: 'milk', quantity: 1, unit: 'cup', note: 'lactose-free' }], [{ id: 'm', name: 'Milk', quantity: 4, unit: 'cup' }], cups).deductions).toEqual([]);
    expect(planCooking([{ id: '1', name: 'flour', quantity: 1, unit: 'cup', note: 'gluten-free' }], [{ id: 'f', name: 'Gold Medal All Purpose Flour', quantity: 4, unit: 'cup' }], cups).deductions).toEqual([]);
    const notCooked = planCooking([{ id: '1', name: 'raw shrimp', quantity: 1, unit: 'lb', note: 'not cooked' }], [{ id: 'c', name: 'Cooked Shrimp', quantity: 2, unit: 'lb' }], lb);
    expect(notCooked.deductions).toEqual([]);
  });

  test('uses whole eggs for weighed yolks only by hand', () => {
    const grams = [{ labels: ['g'], type: 'mass', factor: 1 }];
    const plan = planCooking([{ id: '1', name: 'egg yolks', quantity: 100, unit: 'g' }], [{ id: 'eggs', name: 'Eggs', quantity: 100, unit: 'g' }], grams);
    expect(plan.deductions).toEqual([]);
    expect(plan.missingIngredients.map((item) => item.name)).toEqual(['egg yolks']);
  });

  test('looks no further when the exact name has enough', () => {
    const plan = planCooking(eggs(2), [
      { id: 'liquid', name: 'Liquid eggs', quantity: 16, unit: 'oz', expiresOn: '2026-12-10' },
      { id: 'eggs', name: 'Eggs', quantity: 12, unit: 'each', expiresOn: '2026-12-20' },
    ], catalog);
    expect(plan.checks).toEqual([]);
    expect(plan.deductions.map((item) => item.id)).toEqual(['eggs']);
  });

  test('keeps a pantry link the person chose exact', () => {
    const plan = planCooking([{ id: '1', name: 'Eggs', quantity: 2, unit: 'each', mappingLabel: 'Chicken eggs' }], [{ id: 'quail', name: 'Pasture Raised Eggs', quantity: 12, unit: 'each' }], catalog);
    expect(plan.deductions).toEqual([]);
    expect(plan.missingIngredients.map((item) => item.name)).toEqual(['Eggs']);
  });

  test('works out each pantry name once, so a long pantry stays quick', () => {
    const stock = Array.from({ length: 400 }, (_, index) => ({ id: `s${index}`, name: `Brand ${index} Something ${index}`, quantity: 1, unit: 'each' }));
    const ingredients = Array.from({ length: 60 }, (_, index) => ({ id: `i${index}`, name: `ingredient ${index}`, quantity: 1, unit: 'each' }));
    const started = performance.now();
    planCooking(ingredients, stock, catalog);
    expect(performance.now() - started).toBeLessThan(250);
  });
});
