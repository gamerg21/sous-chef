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
