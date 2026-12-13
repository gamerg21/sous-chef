/// <reference types="vite/client" />
import { createServer } from 'node:net';
import { appleFixture, base, clientId, nativeId, redirect } from './apple';
import { generateKeyPairSync, verify } from 'node:crypto';
import { convexTest } from 'convex-test';
import { test, vi, expect } from 'vitest';
import { api, internal } from '../../convex/_generated/api';
import schema from '../../convex/schema';

const modules = import.meta.glob('../../convex/**/*.ts');

// Standalone device fixture. Never proxy requests to the network. Only expose
// the account and social operations exercised with fictional cooks.
test.skipIf(process.env.ANDROID_APPLE_FIXTURE === '1')('Android signs up, edits, reconnects and deletes its test profile', async () => {
  const keys = generateKeyPairSync('rsa', { modulusLength: 2048 });
  vi.stubEnv('JWT_PRIVATE_KEY', keys.privateKey.export({ type: 'pkcs8', format: 'pem' }).toString());
  vi.stubEnv('CONVEX_SITE_URL', 'https://android-test.convex.site');
  vi.stubEnv('SHARE_URL_BASE', 'https://example.invalid/shared');
  vi.stubEnv('MODERATION_EMAIL', '');
  vi.stubEnv('RESEND_API_KEY', '');
  const backend = convexTest(schema, modules);
  const author = await backend.run(ctx => ctx.db.insert('users', { name: 'Orchard' }));
  const { id } = await backend.mutation(internal.hub.publish, {
    userId: author, visibility: 'public', snapshot: { version: 1, title: 'Pear jam', tags: [],
      ingredients: [{ name: 'Pears' }], steps: [{ text: 'Simmer.' }] },
  });
  const recipe = '/api/v2/recipes/' + id;
  const profile = '/api/v2/cooks/' + author;
  const byCook = '/api/v2/recipes?limit=20&sort=new&author=' + author;
  const reads = ['/api/v2/recipes?limit=20&sort=new', recipe + '?photo=inline', recipe + '/tips?limit=50',
    profile, byCook];
  const writes = ['/api/v2/me', '/api/v2/me/profile', '/api/v1/account/delete', '/api/v2/follow',
    '/api/v2/feed/following', '/api/v2/like', '/api/v2/made', '/api/v2/made/delete',
    '/api/v1/publish', '/api/v1/unpublish', '/api/v2/me/recipes', '/api/v2/mod/reports'];
  const revisions = '/api/v2/revisions?ids=' + id;
  let revision = 1;
  const calls: string[] = [];
  async function handle({ method, path, body, authorization }: Frame) {
    if (method === 'POST' && path === '/api/action') {
      const { path: name, format, args } = JSON.parse(body);
      if (format !== 'convex_encoded_json' || args.length !== 1) throw new Error();
      calls.push(name);
      if (name === 'auth:signIn') {
        const params = args[0].params;
        if (authorization || args[0].provider !== 'password' || params.email !== 'fixture@example.invalid'
            || !['signIn', 'signUp'].includes(params.flow)) throw new Error();
        const value = await backend.action(api.auth.signIn, { provider: 'password', params });
        return { status: 200, data: { status: 'success', value } };
      }
      if (!authorization?.startsWith('Bearer ')) throw new Error();
      const [header, payload, signature] = authorization.slice(7).split('.');
      if (!verify('RSA-SHA256', Buffer.from(header + '.' + payload), keys.publicKey, Buffer.from(signature, 'base64url')))
        throw new Error();
      const { sub, iss, aud, exp } = JSON.parse(Buffer.from(payload, 'base64url').toString());
      if (aud !== 'convex' || iss !== process.env.CONVEX_SITE_URL || exp * 1000 <= Date.now()) throw new Error();
      const login = backend.withIdentity({ subject: sub, issuer: iss });
      if (name === 'hub:issueToken') {
        const value = await login.action(api.hub.issueToken, {});
        return { status: 200, data: { status: 'success', value } };
      }
      if (name !== 'auth:signOut') throw new Error();
      await login.action(api.auth.signOut, {});
      return { status: 200, data: { status: 'success', value: null } };
    }
    if (path === '/api/v2/report') {
      expect(method).toBe('POST');
      const key = expect.stringMatching(/^[0-9a-f]{64}$/);
      expect(JSON.parse(body)).toEqual(authorization
        ? { recipeId: id, reason: 'copyright', note: 'Fixture only', clientKey: key }
        : { recipeId: id, tipId: expect.any(String), reason: 'spam', note: 'Duplicate tip', clientKey: key });
      calls.push(authorization ? 'signed report' : 'guest report');
      const headers = new Headers({ 'Content-Type': 'application/json' });
      if (authorization) headers.set('Authorization', authorization);
      const response = await backend.fetch(path, { method, headers, body });
      expect(response.status).toBe(200);
      const reports = await backend.run(ctx => ctx.db.query('hubReports').collect());
      expect(reports).toHaveLength(authorization ? 2 : 1);
      const latest = reports.at(-1)!;
      expect(latest.recipeId).toBe(id);
      expect(latest.tipId).toBe(JSON.parse(body).tipId);
      expect(latest.reporter).toMatch(/^[a-f0-9]{64}$/);
      expect(latest.status).toBe('open');
      expect(latest.note).toBe(JSON.parse(body).note);
      return { status: response.status, data: await response.json() };
    }
    if (!authorization && (path === '/api/v2/save' || path === revisions || path === reads[1])) {
      if (path === '/api/v2/save') {
        expect(method).toBe('POST');
        expect(JSON.parse(body)).toEqual({ id, clientKey: expect.stringMatching(/^[0-9a-f]{64}$/) });
      } else {
        expect(method).toBe('GET');
        if (path === revisions) {
          revision++;
          await backend.mutation(internal.hub.publish, {
            userId: author, id, visibility: 'public', snapshot: {
              version: 1, title: revision === 2 ? 'Revised pear jam' : 'Spiced pear jam',
              ingredients: [{ name: 'Ginger' }, { name: 'Pears', quantity: 3 }],
              tags: ['Jam'], steps: [{ text: 'Grate ginger.' }, { text: 'Simmer.' }],
            },
          });
        }
      }
      calls.push(path);
      const reply = await backend.fetch(path, { method, headers: { 'Content-Type': 'application/json' },
        body: method === 'GET' ? undefined : body });
      return { status: reply.status, data: await reply.json() };
    }
    if (!authorization || !(method === 'GET' ? reads.includes(path) : method === 'POST' && writes.includes(path)))
      throw new Error();
    if (path === '/api/v1/publish') {
      const content = JSON.parse(body);
      expect(body.includes('DO_NOT_SHARE')).toBe(false);
      expect(content.sourceKey).toMatch(/^[a-f0-9]{64}$/);
      expect(content.snapshot.ingredients).toEqual([{ name: 'Pears', quantity: 2, note: 'ripe' }]);
      expect(content.snapshot.steps).toEqual([{ text: 'Simmer.' }]);
      expect(content.snapshot.photoDataUrl.startsWith('data:image/jpeg;base64,')).toBe(true);
    }
    calls.push(path);
    const response = await backend.fetch(path, {
      method, headers: { Authorization: authorization, 'Content-Type': 'application/json' },
      body: method === 'GET' ? undefined : body,
    });
    if (path === '/api/v2/mod/reports') expect(response.status).toBe(403);
    const data = await response.json();
    if (path === '/api/v1/publish' && response.ok) {
      const detail = await backend.fetch('/api/v2/recipes/' + data.id + '?photo=inline');
      expect(detail.status).toBe(200);
      expect((await detail.json()).snapshot).toEqual(JSON.parse(body).snapshot);
    }
    if (path === '/api/v1/unpublish' && response.ok) {
      const detail = await backend.fetch('/api/v2/recipes/' + JSON.parse(body).id);
      expect(detail.status).toBe(404);
      const uploaded = await backend.run(ctx => ctx.db.system.query('_storage').collect());
      expect(uploaded).toHaveLength(0);
    }
    return { status: response.status, data };
  }
  try {
    await driveDevice(handle, calls);
    expect(calls).toEqual(['auth:signIn', 'hub:issueToken', 'auth:signOut', '/api/v2/me',
      '/api/v2/me/profile', '/api/v2/me', 'auth:signIn', 'hub:issueToken', 'auth:signOut',
      '/api/v2/me', reads[0], profile, byCook, '/api/v2/follow', profile,
      '/api/v2/feed/following', '/api/v2/like', reads[1],
      '/api/v2/made', reads[2], '/api/v2/made', reads[1], 'guest report', 'guest report', '/api/v2/made/delete', '/api/v2/like',
      '/api/v2/follow', profile, '/api/v2/feed/following', '/api/v2/save', '/api/v2/save', revisions, revisions,
      reads[1], 'signed report', '/api/v2/mod/reports', '/api/v1/publish', '/api/v2/me/recipes', reads[0],
      '/api/v1/publish', '/api/v2/me/recipes', reads[0], '/api/v1/unpublish', '/api/v2/me/recipes',
      reads[0], '/api/v1/account/delete']);
    expect(revision).toBe(3);
    expect(await backend.run(ctx => ctx.db.query('hubSaves').collect())).toHaveLength(1);
    const users = await backend.run(ctx => ctx.db.query('users').collect());
    expect(users.map(user => user._id)).toEqual([author]);
    expect(await backend.run(ctx => ctx.db.query('hubMade').first())).toBeNull();
    expect(await backend.run(ctx => ctx.db.query('hubFollows').first())).toBeNull();
    expect(await backend.run(ctx => ctx.db.query('hubLikes').first())).toBeNull();
    expect(await backend.run(ctx => ctx.db.query('hubTokens').first())).toBeNull();
  } finally {
    vi.unstubAllEnvs();
  }
});

type Frame = { method: string; path: string; body: string; authorization?: string };
async function driveDevice(handle: (frame: Frame) => Promise<unknown>, calls: string[]) {
  const server = createServer();
  try {
    await new Promise<void>((resolve, reject) => {
      server.on('error', reject);
      server.on('connection', socket => {
        let buffer = '';
        socket.setEncoding('utf8');
        socket.setTimeout(10_000, () => socket.destroy());
        socket.on('error', reject);
        socket.on('data', chunk => {
          buffer += chunk;
          if (buffer.length > 32000) return socket.destroy();
          if (!buffer.includes('\n')) return;
          socket.pause();
          void (async () => {
            const reply = await handle(JSON.parse(buffer));
            socket.end(JSON.stringify(reply) + '\n');
            if (calls.at(-1) === '/api/v1/account/delete') resolve();
          })().catch(() => { socket.destroy(); reject(new Error('Invalid device exchange at step ' + calls.length)); });
        });
      });
      server.listen(23594, '127.0.0.1', () => console.log('Isolated Community fixture ready'));
    });
  } finally {
    server.close();
  }
}

test.runIf(process.env.ANDROID_APPLE_FIXTURE === '1')('Android opens the existing iOS Apple cook and unlisted recipe', async () => {
  const { backend, seedIos, authorize, revoked } = await appleFixture();
  const calls: string[] = [];
  try {
    const ios = await seedIos();
    async function handle({ method, path, body, authorization }: Frame) {
      calls.push(path);
      if (method !== 'POST') throw new Error();
      if (path === '/fixture/authorize') {
        if (authorization) throw new Error();
        const url = new URL(JSON.parse(body).url);
        expect(url.origin + url.pathname).toBe('https://appleid.apple.com/auth/authorize');
        const params = url.searchParams;
        expect(params.get('redirect_uri')).toBe(redirect);
        expect(params.get('client_id')).toBe(clientId);
        expect(params.get('scope')).toBe('name');
        expect(params.get('response_type')).toBe('code');
        expect(params.get('response_mode')).toBe('form_post');
        const callback = await authorize(params.get('state')!, params.get('nonce')!);
        return { status: 200, data: { callback } };
      }
      if (![base + 'start', base + 'finish', '/api/v2/me', '/api/v2/me/recipes', '/api/v1/account/delete'].includes(path))
        throw new Error();
      if (path.startsWith(base) && authorization) throw new Error();
      const reply = await backend.fetch(path, { method, body,
        headers: { 'Content-Type': 'application/json', ...(authorization ? { Authorization: authorization } : {}) },
      });
      const data = await reply.json();
      if (path === base + 'finish') expect(data.user.id).toBe(ios.id);
      return { status: reply.status, data };
    }
    await driveDevice(handle, calls);
    expect(calls).toEqual([base + 'start', '/fixture/authorize', base + 'finish', '/api/v2/me',
      '/api/v2/me/recipes', '/api/v2/me', '/api/v1/account/delete']);
    expect(revoked.sort()).toEqual([clientId, nativeId].sort());
    expect(await backend.run(ctx => ctx.db.query('users').first())).toBeNull();
    expect(await backend.run(ctx => ctx.db.query('appleAndroidSessions').first())).toBeNull();
  } finally {
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
  }
});
