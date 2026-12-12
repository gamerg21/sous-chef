/// <reference types="vite/client" />
import { convexTest } from 'convex-test';
import { afterEach, expect, test, vi } from 'vitest';
import { api } from './_generated/api';
import schema from './schema';

const modules = import.meta.glob('./**/*.ts');
afterEach(() => { vi.unstubAllEnvs(); });

test('Android can trade a password session for a separate Community connection', async () => {
  // Isolated in memory, including the signing key. No deployment is used.
  const keys = await crypto.subtle.generateKey({
    name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256',
  }, true, ['sign', 'verify']);
  const privateKey = new Uint8Array(await crypto.subtle.exportKey('pkcs8', keys.privateKey));
  vi.stubEnv('JWT_PRIVATE_KEY', ['-----BEGIN PRIVATE KEY-----', btoa(String.fromCharCode(...privateKey)),
    '-----END PRIVATE KEY-----'].join('\n'));
  vi.stubEnv('CONVEX_SITE_URL', 'https://test-kitchen.convex.site');
  const t = convexTest(schema, modules);
  const credentials = { email: 'cook@example.invalid', password: crypto.randomUUID() };
  async function session(flow: 'signUp' | 'signIn') {
    const result = await t.action(api.auth.signIn, {
      provider: 'password', params: { ...credentials, flow, ...(flow === 'signUp' ? { name: 'Baker' } : {}) },
    });
    if (!result.tokens) throw new Error('Expected a password session');
    const [header, payload, signature] = result.tokens.token.split('.');
    const decode = (value: string) => atob(value.replace(/-/g, '+').replace(/_/g, '/'));
    expect(await crypto.subtle.verify('RSASSA-PKCS1-v1_5', keys.publicKey,
      Uint8Array.from(decode(signature), c => c.charCodeAt(0)), new TextEncoder().encode(header + '.' + payload))).toBe(true);
    const identity = JSON.parse(decode(payload)) as { sub: string; iss: string; aud: string };
    expect(identity.aud).toBe('convex');
    return t.withIdentity({ subject: identity.sub, issuer: identity.iss });
  }
  const first = await session('signUp');
  await first.action(api.auth.signOut, {});
  const login = await session('signIn');
  const token = await login.action(api.hub.issueToken, {});
  expect(/^[a-f0-9]{64}$/.test(token)).toBe(true);
  await login.action(api.auth.signOut, {});
  expect(await t.run(ctx => ctx.db.query('authSessions').first())).toBeNull();
  const post = (path: string, body: object = {}) => t.fetch('/api/' + path, {
    method: 'POST', headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  expect(await (await post('v2/me')).json()).toMatchObject({ name: 'Baker', moderator: false });
  expect(await (await post('v2/me/profile', { name: 'Cook', bio: 'Sourdough' })).json())
    .toMatchObject({ name: 'Cook', bio: 'Sourdough' });
  expect(await (await post('v1/account/delete')).json()).toEqual({ success: true });
  expect((await post('v2/me')).status).toBe(401);
});
