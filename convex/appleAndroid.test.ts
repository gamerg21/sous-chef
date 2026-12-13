import { afterEach, expect, test, vi } from 'vitest';
import { appleFixture, base, clientId, nativeId } from '../scripts/android-account/apple';
import { sha256Hex } from './appleAuth';
import { internal } from './_generated/api';

afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals(); vi.useRealTimers(); });
const nonce = 'a'.repeat(64);

async function setup() {
  const fixture = await appleFixture();
  const challenge = await sha256Hex(nonce);
  const started = await fixture.post(base + 'start', { challenge });
  expect(started.status).toBe(200);
  const { state, clientId: service } = await started.json();
  expect(service).toBe(clientId);
  expect(state).toMatch(/^[a-f0-9]{64}$/);
  const finish = (ticket: string, proof = nonce) => fixture.post(base + 'finish', { state, ticket, nonce: proof });
  return { ...fixture, state, challenge, finish };
}

test('a signed iOS cook reopens on Android and account removal revokes both credentials', async () => {
  const { backend, seedIos, state, challenge, authorize, post, finish, revoked, formPost } = await setup();
  const ios = await seedIos();
  const url = await authorize(state, challenge);
  expect(url).toMatch(new RegExp('^com\\.georgevina\\.souschef\\.auth://apple/return#' + state + '\\.[0-9a-f]{64}$'));
  const ticket = url.split('.').at(-1)!;
  expect((await formPost(new URLSearchParams({ state, code: 'again' }))).status).toBe(400);
  expect((await finish(ticket, 'b'.repeat(64))).status).toBe(400);
  expect((await finish('b'.repeat(64))).status).toBe(400);
  const results = await Promise.all([finish(ticket), finish(ticket)]);
  expect(results.map(r => r.status).sort()).toEqual([200, 400]);
  const { token, user } = await results.find(r => r.ok)!.json();
  expect(user).toEqual(ios);
  expect(await backend.run(ctx => ctx.db.query('users').collect())).toHaveLength(1);
  expect(await backend.run(ctx => ctx.db.query('appleAndroidSessions').first())).toBeNull();
  expect((await post('/api/v1/account/delete', {}, token)).status).toBe(200);
  expect(revoked.sort()).toEqual([clientId, nativeId].sort());
  expect(await backend.run(ctx => ctx.db.query('appleCredentials').first())).toBeNull();
});

test('a new web cook keeps the Apple name and web revocation without a native credential', async () => {
  const { authorize, challenge, state, finish, post, revoked } = await setup();
  const url = await authorize(state, challenge);
  const { token, user } = await (await finish(url.split('.').at(-1)!)).json();
  expect(user.name).toBe('Another Name');
  expect((await post('/api/v1/account/delete', {}, token)).status).toBe(200);
  expect(revoked).toEqual([clientId]);
});

test.each(['nonce', 'audience', 'expired', 'exchange'])('invalid web %s cannot create a cook', async bad => {
  vi.useFakeTimers();
  const { backend, authorize, state, challenge, finish, grants } = await setup();
  const url = await authorize(state, bad === 'nonce' ? 'wrong' : challenge, bad === 'audience' ? nativeId : clientId);
  if (bad === 'expired') vi.setSystemTime(Date.now() + 240_000);
  if (bad === 'exchange') grants.clear();
  const ticket = url.split('.').at(-1)!;
  expect((await finish(ticket)).status).toBe(bad === 'expired' ? 400 : 401);
  expect((await finish(ticket)).status).toBe(400);
  expect(await backend.run(ctx => ctx.db.query('users').first())).toBeNull();
});

test('unknown, repeated, malformed and canceled returns cannot mint sessions', async () => {
  const { state, formPost, post, backend } = await setup();
  for (const data of ['state=x&code=bad', 'state=' + state + '&code=a&code=b',
      'state=' + state + '&code=test&error=1', 'state=' + '0'.repeat(64) + '&code=no',
      'state=' + state + '&code=' + 'z'.repeat(17000)]) {
    expect((await formPost(new URLSearchParams(data))).status).toBe(400);
  }
  const cancel = await formPost(new URLSearchParams({ state, error: 'user_cancelled_authorize' }));
  expect(cancel.headers.get('Location')).toBe('com.georgevina.souschef.auth://apple/return#' + state + '.cancel');
  expect(await backend.run(ctx => ctx.db.query('appleAndroidSessions').first())).toBeNull();
  expect((await post(base + 'start', { challenge: '0' })).status).toBe(400);
  vi.stubEnv('APPLE_SERVICES_ID', '');
  expect((await post(base + 'start', { challenge: nonce })).status).toBe(503);
});

test('an Android-first cook keeps their identity and both revocations after iOS sign-in', async () => {
  const { state, challenge, authorize, finish, seedIos, post, revoked } = await setup();
  const url = await authorize(state, challenge);
  const { token, user } = await (await finish(url.split('.').at(-1)!)).json();
  expect(await seedIos()).toEqual(user);
  expect((await post('/api/v1/account/delete', {}, token)).status).toBe(200);
  expect(revoked.sort()).toEqual([nativeId, clientId].sort());
});

test('a suspended Apple cook cannot return through the Android service', async () => {
  const { backend, state, challenge, authorize, finish, seedIos } = await setup();
  const ios = await seedIos();
  await backend.mutation(internal.moderation.banUser, { userId: ios.id, reason: 'Fixture' });
  const url = await authorize(state, challenge);
  expect((await finish(url.split('.').at(-1)!)).status).toBe(403);
  expect(await backend.run(ctx => ctx.db.query('hubTokens').first())).toBeNull();
  expect(await backend.run(ctx => ctx.db.query('users').collect())).toHaveLength(1);
});

test('cleanup removes abandoned attempts both before and after the return', async () => {
  vi.useFakeTimers();
  const { backend, state, challenge, authorize, post } = await setup();
  await authorize(state, challenge);
  expect((await post(base + 'start', { challenge })).status).toBe(200);
  expect(await backend.run(ctx => ctx.db.query('appleAndroidSessions').collect())).toHaveLength(2);
  await backend.finishAllScheduledFunctions(vi.runAllTimers);
  expect(await backend.run(ctx => ctx.db.query('appleAndroidSessions').first())).toBeNull();
});
