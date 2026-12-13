/// <reference types="vite/client" />
import { generateKeyPairSync, sign } from 'node:crypto';
import { convexTest } from 'convex-test';
import { expect, vi } from 'vitest';
import { internal } from '../../convex/_generated/api';
import schema from '../../convex/schema';
import { sha256Hex } from '../../convex/appleAuth';

const modules = import.meta.glob('../../convex/**/*.ts');
export const site = 'https://android-test.convex.site';
export const clientId = 'org.example.test.web';
export const nativeId = 'org.example.test.ios';
export const base = '/api/v1/apple/android/';
export const redirect = site + base + 'return';

// In-memory only. Generate both signing keys per run. Any unrecognized
// request fails locally, including unexpected attempts to reach Apple.
export async function appleFixture() {
  const issuer = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const app = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const kid = 'fixture-' + crypto.randomUUID();
  const sub = 'fictional-cook';
  vi.stubEnv('APPLE_TEAM_ID', 'TEAMTEST');
  vi.stubEnv('APPLE_KEY_ID', 'KEYTEST');
  vi.stubEnv('APPLE_PRIVATE_KEY', app.privateKey.export({ type: 'pkcs8', format: 'pem' }).toString());
  vi.stubEnv('APPLE_BUNDLE_ID', nativeId);
  vi.stubEnv('APPLE_SERVICES_ID', clientId);
  vi.stubEnv('CONVEX_SITE_URL', site);
  const backend = convexTest(schema, modules);
  const revoked: string[] = [];
  const grants = new Map<string, { nonce: string; aud: string }>();
  const jwt = (aud: string, nonce: string) => {
    const part = (x: object) => Buffer.from(JSON.stringify(x)).toString('base64url');
    const iat = Math.floor(Date.now() / 1000);
    const msg = part({ alg: 'RS256', kid }) + '.' + part({
      iss: 'https://appleid.apple.com', aud, sub, nonce, iat, exp: iat + 300,
    });
    return msg + '.' + sign('RSA-SHA256', Buffer.from(msg), issuer.privateKey).toString('base64url');
  };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (url === 'https://appleid.apple.com/auth/keys') return Response.json({ keys: [{
      ...issuer.publicKey.export({ format: 'jwk' }), kid, alg: 'RS256',
    }] });
    const form = new URLSearchParams(String(init?.body));
    const id = form.get('client_id');
    const secret = form.get('client_secret')!.split('.');
    expect(JSON.parse(Buffer.from(secret[1], 'base64url').toString()).sub).toBe(id);
    if (url === 'https://appleid.apple.com/auth/revoke') {
      expect(form.get('token')).toBe('refresh-' + id);
      revoked.push(String(id));
      return Response.json({});
    }
    expect(url).toBe('https://appleid.apple.com/auth/token');
    const code = form.get('code')!;
    if (code === 'native') {
      expect(id).toBe(nativeId);
      expect(form.has('redirect_uri')).toBe(false);
      return Response.json({ refresh_token: 'refresh-' + id });
    }
    expect(id).toBe(clientId);
    expect(form.get('redirect_uri')).toBe(redirect);
    const grant = grants.get(code);
    if (!grant) return Response.json({}, { status: 400 });
    grants.delete(code);
    return Response.json({ id_token: jwt(grant.aud, grant.nonce), refresh_token: 'refresh-' + id });
  });
  const post = (path: string, body: object, token?: string) => backend.fetch(path, {
    method: 'POST', body: JSON.stringify(body), headers: {
      'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}),
    },
  });
  async function seedIos() {
    const nonce = 'fixture-ios-initial-nonce';
    const apple = await post('/api/v1/apple/session', {
      nonce, identityToken: jwt(nativeId, await sha256Hex(nonce)), authorizationCode: 'native', fullName: 'Orchard',
    });
    expect(apple.status).toBe(200);
    const { user } = await apple.json();
    await backend.mutation(internal.hub.publish, {
      userId: user.id, visibility: 'unlisted', snapshot: { version: 1, title: 'Pear jam', tags: [],
        ingredients: [{ name: 'Pears' }], steps: [{ text: 'Simmer.' }] },
    });
    return user;
  }
  function formPost(form: URLSearchParams) {
    return backend.fetch(base + 'return', { method: 'POST', headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
    }, body: form.toString() });
  }
  async function authorize(state: string, nonce: string, aud = clientId) {
    const code = crypto.randomUUID();
    grants.set(code, { nonce, aud });
    const response = await formPost(new URLSearchParams({
      state, code, user: JSON.stringify({ name: { firstName: 'Another', lastName: 'Name' } }),
    }));
    expect(response.status).toBe(303);
    const url = response.headers.get('Location')!;
    expect(url).not.toContain(code);
    expect(url).not.toContain(nonce);
    expect(url).not.toContain('Another');
    return url;
  }
  return { backend, post, authorize, formPost, seedIos, revoked, grants };
}
