import { randomUUID } from 'node:crypto';
import { expect, test } from 'vitest';
import { api } from '../../src/lib/kitchen/api';
import { createDefaultHousehold } from '../../src/server/kitchen/helpers';
import { kitchenTest } from './harness';

async function setup() {
  const t = kitchenTest();
  const { owner, householdId, other } = await t.run(async ctx => {
    const owner = await ctx.db.insert('users', { name: 'Cook' });
    return { owner, householdId: await createDefaultHousehold(ctx, owner), other: await createDefaultHousehold(ctx, owner) };
  });
  const client = t.withIdentity({ subject: owner });
  const food = await client.mutation(api.inventory.create, { householdId, name: 'Oats', locationId: 'pantry', quantity: 500, unit: 'g' });
  const edit = { localId: randomUUID(), kind: 'PantryItem' as const, remoteId: food.id, fields: { quantityDelta: -100 }, expectedUnit: 'g' };
  const batch = { device: randomUUID(), sequence: 1, householdId, changes: [edit] };
  const remaining = () => t.run(async ctx => (await ctx.db.get(food.id))?.quantity);
  return { t, client, owner, batch, edit, other, remaining };
}

test('a later recipe edit declines the entire page and its receipt survives a lost reply', async () => {
  const { client, batch, remaining, edit } = await setup();
  const householdId = batch.householdId;
  expect((await client.query(api.companion.capabilities, { householdId })).recipeReview).toBe(true);
  const steps = [{ text: 'Rest' }, { text: 'Bake' }];
  const id = await client.mutation(api.recipes.create, { householdId, title: 'Bread', ingredients: [], steps });
  const change = { kind: 'Recipe' as const, localId: randomUUID(), remoteId: id, expectedRecipe: { steps },
    fields: { steps: [{ text: 'Rest ten minutes' }] } };
  const request = { ...batch, changes: [edit, change] };
  const owner = [...steps].reverse();
  await client.mutation(api.recipes.update, { id, steps: owner, notes: 'From owner' });
  const receipt = await client.mutation(api.companion.commit, request);
  expect(receipt).toMatchObject({ applied: false, results: [] });
  expect(await remaining()).toBe(500);
  expect(await client.mutation(api.companion.commit, { ...request, settle: true })).toEqual(receipt);
  const before = await client.query(api.recipes.getById, { id });
  expect(before.steps.map(step => step.text)).toEqual(['Bake', 'Rest']);
  const retry = { ...batch, sequence: 2, changes: [edit, { ...change, expectedRecipe: { steps: owner } }] };
  expect((await client.mutation(api.companion.commit, retry)).applied).toBe(true);
  expect(await remaining()).toBe(400);
  expect(await client.query(api.recipes.getById, { id })).toMatchObject({ steps: change.fields.steps, notes: 'From owner' });
});

test('ingredient review includes mapping, unit and note, ignores regenerated IDs and scopes the kitchen', async () => {
  const { client, batch, other } = await setup();
  const householdId = batch.householdId;
  const ingredient = { name: 'Flour', quantity: 200, unit: 'g', note: 'Sifted', mapping: { inventoryItemLabel: 'AP' } };
  const ingredients = [ingredient];
  const recipe = { title: 'Bread', ingredients, steps: [] };
  const id = await client.mutation(api.recipes.create, { ...recipe, householdId });
  const foreign = await client.mutation(api.recipes.create, { ...recipe, householdId: other });
  const change = { kind: 'Recipe' as const, localId: randomUUID(), remoteId: id, expectedRecipe: { ingredients },
    fields: { ingredients: [] } };
  const commit = api.companion.commit;
  await expect(client.mutation(commit, { ...batch, changes: [{ ...change, remoteId: foreign }] })).rejects.toThrow(/Permission/);
  await expect(client.mutation(commit, { ...batch, changes: [{ ...change, fields: { steps: [] } }] })).rejects.toThrow(/recipe review/);
  let sequence = 1;
  for (const patch of [{ mapping: { inventoryItemLabel: 'Wheat' } }, { unit: 'cups' }, { note: 'Packed' }, { quantity: 150 }]) {
    await client.mutation(api.recipes.update, { id, ingredients: [{ ...ingredient, ...patch }] });
    expect((await client.mutation(commit, { ...batch, sequence: sequence++, changes: [change] })).applied).toBe(false);
  }
  const steps = [{ text: 'Knead' }];
  await client.mutation(api.recipes.update, { id, ingredients, steps });
  expect((await client.mutation(commit, { ...batch, sequence, changes: [change] })).applied).toBe(true);
  expect(await client.query(api.recipes.getById, { id })).toMatchObject({ ingredients: [], steps });
});

test('lost replies, stale commits and late requests cannot double deduct', async () => {
  const { client, batch, remaining, edit } = await setup();
  const commit = api.companion.commit;
  const first = await client.mutation(commit, batch);
  expect(first.applied).toBe(true);
  expect(await client.mutation(commit, batch)).toEqual(first);
  expect(await client.mutation(commit, { ...batch, settle: true })).toEqual(first);
  await expect(client.mutation(commit, { ...batch, changes: [{ ...edit, fields: { quantityDelta: -5 } }] })).rejects.toThrow(/Different/);
  await expect(client.mutation(commit, { ...batch, sequence: 3 })).rejects.toThrow(/sequence/);
  const next = { ...batch, sequence: 2 };
  expect((await client.mutation(commit, { ...next, settle: true })).applied).toBe(false);
  expect((await client.mutation(commit, next)).applied).toBe(false);
  await expect(client.mutation(commit, batch)).rejects.toThrow(/sequence/);
  expect(await remaining()).toBe(400);
});

test('checks the selected kitchen and rechecks membership before returning receipts', async () => {
  const { client, batch, other, t, owner } = await setup();
  await expect(client.mutation(api.companion.commit, { ...batch, householdId: other })).rejects.toThrow(/Permission/);
  await client.mutation(api.companion.commit, batch);
  await t.run(async ctx => {
    for (const m of await ctx.db.query('householdMembers').collect())
      if (m.userId === owner && m.householdId === batch.householdId) await ctx.db.delete(m._id);
  });
  await expect(client.mutation(api.companion.commit, batch)).rejects.toThrow(/Permission/);
});

test('validation of every nested edit and unit preconditions roll back the entire batch', async () => {
  const { client, batch, edit, remaining } = await setup();
  for (const extra of [{ fields: { quantity: 0, unknown: true } }, { expectedUnit: 'kg' }, { fields: { id: edit.remoteId } }]) {
    const invalid = { ...edit, localId: randomUUID(), ...extra };
    await expect(client.mutation(api.companion.commit, { ...batch, changes: [edit, invalid] })).rejects.toThrow();
    expect(await remaining()).toBe(500);
  }
  await client.mutation(api.companion.commit, batch);
  expect(await remaining()).toBe(400);
});

test('linked creations, duplicate shopping rows and deletes use normal kitchen mutations', async () => {
  const { client, batch } = await setup();
  const recipe = { kind: 'Recipe' as const, localId: randomUUID(), favorite: true, fields: { title: 'Porridge', ingredients: [], steps: [] } };
  const meal = { kind: 'PlannedMeal' as const, localId: randomUUID(), recipeLocalId: recipe.localId, fields: { date: '2026-12-10', slot: 'dinner' } };
  const item = { kind: 'ShoppingItem' as const, localId: randomUUID(), recipeLocalId: recipe.localId, fields: { name: 'Milk', mergeDuplicate: true } };
  const result = await client.mutation(api.companion.commit, { ...batch, changes: [recipe, meal, item, { ...item, localId: randomUUID() }] });
  expect(result.results[3]).toMatchObject({ merged: true, id: result.results[2].id });
  const args = { householdId: batch.householdId };
  expect((await client.query(api.mealPlan.list, args)).entries[0].recipeId).toBe(result.results[0].id);
  await client.mutation(api.companion.commit, { ...batch, sequence: 2, changes: [{ ...item, deleted: true, fields: {}, remoteId: result.results[2].id }] });
  expect((await client.query(api.shoppingList.get, args)).items).toHaveLength(0);
  const records = [{ kind: item.kind, id: result.results[2].id }, { kind: recipe.kind, id: result.results[0].id }];
  expect(await client.query(api.companion.absent, { ...args, records })).toEqual({ ids: [result.results[2].id] });
});

test('a changed grocery unit declines the entire sequence and replays the same receipt', async () => {
  const { client, batch, remaining, edit } = await setup();
  const args = { householdId: batch.householdId };
  const row = await client.mutation(api.shoppingList.addItem, { ...args, name: 'Tea', quantity: 2, unit: 'box' });
  const grocery = { localId: randomUUID(), kind: 'ShoppingItem' as const, remoteId: row.id,
    expectedAmount: { quantity: 2, unit: 'box' }, fields: { quantity: 3, unit: 'box' } };
  const request = { ...batch, changes: [edit, grocery] };
  await client.mutation(api.shoppingList.updateItem, { id: row.id, unit: 'bag', quantity: 20 });
  const receipt = await client.mutation(api.companion.commit, request);
  expect(receipt).toMatchObject({ applied: false, results: [] });
  expect(await remaining()).toBe(500);
  expect((await client.query(api.shoppingList.get, args)).items[0]).toMatchObject({ quantity: 20, unit: 'bag' });
  await client.mutation(api.shoppingList.updateItem, { id: row.id, unit: 'box', quantity: 2 });
  expect(await client.mutation(api.companion.commit, { ...request, settle: true })).toEqual(receipt);
  expect(await client.mutation(api.companion.commit, request)).toEqual(receipt);
  expect(await remaining()).toBe(500);
  expect((await client.mutation(api.companion.commit, { ...request, sequence: 2 })).applied).toBe(true);
  expect(await remaining()).toBe(400);
  expect((await client.query(api.shoppingList.get, args)).items[0]).toMatchObject({ quantity: 3, unit: 'box' });
});

test('guarded deductions combine with refills but stop at a unit change or another kitchen', async () => {
  const { client, batch, edit, remaining, other } = await setup();
  const args = { householdId: batch.householdId };
  expect((await client.query(api.companion.capabilities, args)).amountReview).toBe(true);
  const delta = { ...edit, expectedAmount: { quantity: 500, unit: 'g' } };
  const commit = api.companion.commit;
  await expect(client.mutation(commit, { ...batch, householdId: other, changes: [delta] })).rejects.toThrow(/Permission/);
  await client.mutation(api.inventory.update, { id: edit.remoteId, quantity: 700 });
  expect((await client.mutation(commit, { ...batch, changes: [delta] })).applied).toBe(true);
  expect(await remaining()).toBe(600);
  const absolute = { ...delta, expectedUnit: undefined, fields: { quantity: 0.4, unit: 'kg' } };
  expect((await client.mutation(commit, { ...batch, sequence: 2, changes: [absolute] })).applied).toBe(false);
  expect(await remaining()).toBe(600);
  await client.mutation(api.inventory.update, { id: edit.remoteId, quantity: 0.6, unit: 'kg' });
  expect((await client.mutation(commit, { ...batch, sequence: 3, changes: [delta] })).applied).toBe(false);
  expect(await remaining()).toBe(0.6);
});

test('guarded grocery measurements distinguish empty fields from a measured item', async () => {
  const { client, batch } = await setup();
  const args = { householdId: batch.householdId };
  const row = await client.mutation(api.shoppingList.addItem, { ...args, name: 'Tea' });
  const empty = { quantity: null, unit: null };
  const measured = { quantity: 3, unit: 'box' };
  const edit = { localId: randomUUID(), kind: 'ShoppingItem' as const, remoteId: row.id, expectedAmount: empty, fields: measured };
  const commit = api.companion.commit;
  await expect(client.mutation(commit, { ...batch, changes: [{ ...edit, fields: { quantity: 3 } }] })).rejects.toThrow(/amount edit/);
  expect((await client.mutation(commit, { ...batch, changes: [edit] })).applied).toBe(true);
  expect((await client.query(api.shoppingList.get, args)).items[0]).toMatchObject(measured);
  expect((await client.mutation(commit, { ...batch, sequence: 2, changes: [edit] })).applied).toBe(false);
  const clear = { ...edit, expectedAmount: measured, fields: empty };
  expect((await client.mutation(commit, { ...batch, sequence: 3, changes: [clear] })).applied).toBe(true);
  const cleared = (await client.query(api.shoppingList.get, args)).items[0];
  expect(cleared.quantity).toBeUndefined();
  expect(cleared.unit).toBeUndefined();
});

test('an edited grocery rejects the entire checkout and a lost receipt cannot replay stock', async () => {
  const { client, batch, edit, remaining } = await setup();
  const args = { householdId: batch.householdId };
  const item = await client.mutation(api.shoppingList.addItem, { ...args, name: 'Tea' });
  const expected = { name: 'Tea', quantity: null, unit: '', category: '', note: '', checked: false };
  const remove = { kind: 'ShoppingItem' as const, localId: randomUUID(), fields: {}, deleted: true,
    checkout: true, remoteId: item.id, expectedGrocery: expected };
  const request = { ...batch, changes: [edit, remove] };
  await client.mutation(api.shoppingList.updateItem, { id: item.id, note: 'Decaf' });
  const rejected = await client.mutation(api.companion.commit, request);
  expect(rejected).toMatchObject({ applied: false, results: [] });
  expect((await client.query(api.companion.capabilities, args)).checkoutReview).toBe(true);
  expect(await remaining()).toBe(500);
  await client.mutation(api.shoppingList.updateItem, { id: item.id, note: null });
  expect(await client.mutation(api.companion.commit, { ...request, settle: true })).toEqual(rejected);
  expect(await client.mutation(api.companion.commit, request)).toEqual(rejected);
  expect(await remaining()).toBe(500);
  expect((await client.query(api.shoppingList.get, args)).items).toHaveLength(1);
  expect((await client.mutation(api.companion.commit, { ...request, sequence: 2 })).applied).toBe(true);
  expect(await remaining()).toBe(400);
  expect((await client.query(api.shoppingList.get, args)).items).toHaveLength(0);
});

test('purchase preconditions cover all editable fields and stay scoped to the household', async () => {
  const { client, batch, edit, other, remaining } = await setup();
  const args = { householdId: batch.householdId };
  const fields = { name: 'Tea', quantity: 2, unit: 'box', category: 'Drinks', note: 'Green' };
  const row = await client.mutation(api.shoppingList.addItem, { ...args, ...fields });
  const expected = { ...fields, checked: false };
  const remove = { kind: 'ShoppingItem' as const, localId: randomUUID(), fields: {}, deleted: true,
    checkout: true, remoteId: row.id, expectedGrocery: expected };
  const commit = api.companion.commit;
  await expect(client.mutation(commit, { ...batch, householdId: other, changes: [remove] })).rejects.toThrow(/Permission/);
  await expect(client.mutation(commit, { ...batch, changes: [{ ...edit, expectedGrocery: expected }] }))
    .rejects.toThrow(/purchase/);
  await expect(client.mutation(commit, { ...batch, changes: [{ ...remove, deleted: false }] }))
    .rejects.toThrow(/purchase/);
  let sequence = 1;
  for (const changed of [{ name: 'Coffee' }, { quantity: 1 }, { unit: 'bag' }, { category: '' },
    { checked: true }, { note: 'Mint' }, { quantity: null }]) {
    const request = { ...batch, sequence: sequence++, changes: [
      { ...remove, expectedGrocery: { ...expected, ...changed } }, edit,
    ] };
    expect((await client.mutation(commit, request)).applied).toBe(false);
    expect(await remaining()).toBe(500);
  }
  expect((await client.mutation(commit, { ...batch, sequence, changes: [remove, edit] })).applied).toBe(true);
  expect(await remaining()).toBe(400);
});

test('spent stock protects a revised request but does not require an already cleared grocery', async () => {
  const { client, batch, edit, remaining } = await setup();
  const item = await client.mutation(api.shoppingList.addItem, { householdId: batch.householdId, name: 'Tea' });
  const remove = { kind: 'ShoppingItem' as const, localId: randomUUID(), fields: {}, deleted: true, remoteId: item.id,
    expectedGrocery: { name: 'Tea', quantity: null, unit: '', category: '', note: '', checked: false } };
  const request = { ...batch, changes: [edit, remove] };
  await client.mutation(api.shoppingList.updateItem, { id: item.id, checked: true });
  expect((await client.mutation(api.companion.commit, request)).applied).toBe(false);
  expect(await remaining()).toBe(500);
  await client.mutation(api.shoppingList.deleteItem, { id: item.id });
  expect((await client.mutation(api.companion.commit, { ...request, sequence: 2 })).applied).toBe(true);
  expect(await remaining()).toBe(400);
});

test('two offline checkouts cannot add a second lot or replay a rejected refill', async () => {
  const { client, batch, edit, remaining } = await setup();
  const args = { householdId: batch.householdId };
  expect((await client.query(api.companion.capabilities, args)).checkout).toBe(true);
  const row = await client.mutation(api.shoppingList.addItem, { ...args, name: 'Oats' });
  const remove = { kind: 'ShoppingItem' as const, localId: randomUUID(), fields: {}, deleted: true,
    checkout: true, remoteId: row.id };
  const stock = { ...edit, fields: { quantityDelta: 250 } };
  const commit = api.companion.commit;
  const first = { ...batch, changes: [stock, remove] };
  const second = { ...first, device: randomUUID(), changes: [
    { kind: 'PantryItem' as const, localId: randomUUID(), fields: { name: 'Oats', locationId: 'pantry', quantity: 250, unit: 'g' } },
    stock, remove,
  ] };
  expect((await client.mutation(commit, first)).applied).toBe(true);
  expect((await client.mutation(commit, { ...first, settle: true })).applied).toBe(true);
  const rejected = await client.mutation(commit, second);
  expect(rejected).toMatchObject({ applied: false, results: [] });
  expect(await client.mutation(commit, { ...second, settle: true })).toEqual(rejected);
  expect(await client.mutation(commit, second)).toEqual(rejected);
  expect(await remaining()).toBe(750);
  expect((await client.query(api.inventory.list, args)).items).toHaveLength(1);
  const ordinary = { ...remove, checkout: false };
  expect((await client.mutation(commit, { ...second, sequence: 2, changes: [ordinary] })).applied).toBe(true);
  await expect(client.mutation(commit, { ...second, sequence: 3, changes: [{ ...stock, checkout: true }] }))
    .rejects.toThrow(/Invalid purchase/);
});

async function cookingSetup() {
  const kitchen = await setup();
  const { batch, client } = kitchen;
  const recipe = await client.mutation(api.recipes.create, {
    householdId: batch.householdId, title: 'Oatmeal', servings: 2,
    ingredients: [{ name: 'Oats', quantity: 100, unit: 'g' }, { name: 'Milk', quantity: 200, unit: 'ml' }], steps: [],
  });
  const cook = { token: randomUUID(), recipe, scale: 1, addMissing: true };
  return { ...kitchen, cook };
}

test('two cooks on separate devices use current stock, late receipts never cook twice', async () => {
  const { batch, client, remaining, cook, t } = await cookingSetup();
  const member = await t.run(async ctx => {
    const userId = await ctx.db.insert('users', { name: 'Another cook' });
    await ctx.db.insert('householdMembers', { householdId: batch.householdId, userId, role: 'member' });
    return userId;
  });
  const second = t.withIdentity({ subject: member });
  const first = { ...batch, changes: [], cook };
  const other = { ...first, device: randomUUID(), cook: { ...cook, token: randomUUID(), scale: 2, addMissing: false } };
  const [one, two] = await Promise.all([
    client.mutation(api.companion.commit, first),
    second.mutation(api.companion.commit, other),
  ]);
  expect(one.shoppingChanges).toBe(1);
  expect(two.shoppingChanges).toBe(0);
  expect(await client.mutation(api.companion.commit, { ...first, settle: true })).toEqual(one);
  await expect(client.mutation(api.companion.commit, { ...first, cook: other.cook })).rejects.toThrow('Different sync batch');
  expect(await remaining()).toBe(200);
  expect((await client.query(api.shoppingList.get, { householdId: batch.householdId })).items).toHaveLength(1);
});

test('an amount conflict leaves a planned meal, pantry and shopping list unchanged', async () => {
  const { batch, client, remaining, cook } = await cookingSetup();
  const args = { householdId: batch.householdId };
  const { id: meal } = await client.mutation(api.mealPlan.add, {
    ...args, recipeId: cook.recipe, date: '2026-12-11', slot: 'dinner', servings: 4,
  });
  const tea = await client.mutation(api.shoppingList.addItem, { ...args, name: 'Tea', quantity: 20, unit: 'bag' });
  const grocery = { localId: randomUUID(), kind: 'ShoppingItem' as const, remoteId: tea.id,
    expectedAmount: { quantity: 2, unit: 'box' }, fields: { quantity: 3, unit: 'box' } };
  const planned = { ...batch, changes: [...batch.changes, grocery], cook: { ...cook, meal, scale: 2 } };
  const receipt = await client.mutation(api.companion.commit, planned);
  expect(receipt).toMatchObject({ applied: false, results: [] });
  expect(await client.mutation(api.companion.commit, { ...planned, settle: true })).toEqual(receipt);
  expect(await remaining()).toBe(500);
  expect((await client.query(api.mealPlan.list, args)).entries[0].cooked).toBe(false);
  expect((await client.query(api.shoppingList.get, args)).items).toMatchObject([{ quantity: 20, unit: 'bag' }]);
  const reviewed = { ...batch, sequence: 2, cook: planned.cook };
  expect((await client.mutation(api.companion.commit, reviewed)).applied).toBe(true);
  expect(await remaining()).toBe(200);
  expect((await client.query(api.mealPlan.list, args)).entries[0].cooked).toBe(true);
});

test('planned meal, pending edits, servings, stock and receipt commit together', async () => {
  const { batch, client, remaining, cook } = await cookingSetup();
  const args = { householdId: batch.householdId };
  const { id: meal } = await client.mutation(api.mealPlan.add, {
    ...args, recipeId: cook.recipe, date: '2026-12-11', slot: 'dinner', servings: 4,
  });
  const planned = { ...batch, cook: { ...cook, meal, scale: 2 } };
  await expect(client.mutation(api.companion.commit, { ...batch, cook: { ...cook, meal } })).rejects.toThrow('Planned meal changed');
  expect(await remaining()).toBe(500);
  const first = await client.mutation(api.companion.commit, planned);
  expect(first.shoppingChanges).toBe(1);
  expect(await remaining()).toBe(200);
  expect((await client.query(api.mealPlan.list, args)).entries[0].cooked).toBe(true);
  await expect(client.mutation(api.companion.commit, { ...planned, device: randomUUID() })).rejects.toThrow('already');
  expect(await remaining()).toBe(200);
  expect(await client.mutation(api.companion.commit, planned)).toEqual(first);
});

test('cook references created in the same batch, validate household scope and settle before a late cook', async () => {
  const { batch, client, remaining, cook, other } = await cookingSetup();
  await expect(client.mutation(api.companion.commit, { ...batch, householdId: other, changes: [], cook })).rejects.toThrow('Permission');
  const recipe = { kind: 'Recipe' as const, localId: randomUUID(), fields: {
    title: 'Oatmeal', servings: 1, ingredients: [{ name: 'Oats', quantity: 150, unit: 'g' }], steps: [],
  } };
  const meal = { kind: 'PlannedMeal' as const, localId: randomUUID(), recipeLocalId: recipe.localId,
    fields: { date: '2026-12-12', slot: 'breakfast', servings: 2 } };
  const create = { ...batch, changes: [recipe, meal], cook: { ...cook, recipe: recipe.localId, meal: meal.localId, scale: 2 } };
  await expect(client.mutation(api.companion.commit, { ...create, cook: { ...create.cook, recipe: cook.recipe } })).rejects.toThrow('Planned meal changed');
  expect((await client.mutation(api.companion.commit, create)).shoppingChanges).toBe(0);
  expect(await remaining()).toBe(200);
  const late = { ...batch, changes: [], sequence: 2, cook };
  expect((await client.mutation(api.companion.commit, { ...late, settle: true })).applied).toBe(false);
  expect((await client.mutation(api.companion.commit, late)).applied).toBe(false);
  expect(await remaining()).toBe(200);
});

test('import reviews cover matching fields, stale writes roll back, old receipts still settle', async () => {
  const { client, batch, remaining, edit } = await setup();
  const args = { householdId: batch.householdId };
  const preview = await client.query(api.companion.importPreview, args);
  expect(preview.entries).toEqual([{ kind: 'PantryItem', id: edit.remoteId, name: 'Oats', unit: 'g', location: 'pantry' }]);
  const add = { kind: 'ShoppingItem' as const, localId: randomUUID(), fields: { name: 'Oranges' } };
  const request = { ...batch, changes: [add], importRevision: preview.revision };
  for (const blocked of [edit, { ...edit, deleted: true }, { ...add, localId: randomUUID(), fields: { ...add.fields, mergeDuplicate: true } },
    { kind: 'PantryItem' as const, localId: randomUUID(), fields: { name: 'Oats', locationId: 'fridge', quantity: 10, unit: 'g', nutritionPer100g: { proteinG: 11 } } }]) {
    await expect(client.mutation(api.companion.commit, { ...request, changes: [add, blocked] })).rejects.toThrow('during import');
  }
  const first = await client.mutation(api.companion.commit, request);
  expect(await client.mutation(api.companion.commit, { ...request, settle: true })).toEqual(first);
  await expect(client.mutation(api.companion.commit, { ...request, device: randomUUID() })).rejects.toThrow('Import review changed');
  expect((await client.query(api.shoppingList.get, args)).items).toHaveLength(1);
  expect(await remaining()).toBe(500);
});

test('import preview and revision are scoped to one authorized kitchen', async () => {
  const { client, batch, other, t } = await setup();
  const preview = await client.query(api.companion.importPreview, { householdId: other });
  expect(preview.entries).toHaveLength(0);
  await expect(t.query(api.companion.importPreview, { householdId: other })).rejects.toThrow();
  const request = { ...batch, changes: [], importRevision: preview.revision };
  await expect(client.mutation(api.companion.commit, request)).rejects.toThrow('Import review changed');
  expect((await client.mutation(api.companion.commit, { ...request, settle: true })).applied).toBe(false);
});
