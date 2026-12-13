import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { expect, test, vi } from 'vitest';
import { KitchenDatabase } from '../../src/server/kitchen/database';
import { authenticate, session } from '../../src/server/kitchen/authentication';
import { execute } from '../../src/server/kitchen/execute';

// Actual SQLite kitchen operations, with a loopback transport and fictional
// public service. All outgoing requests stop at the fetch stub.
test('Android saves once and retrieves the same copy via its companion', async () => {
  const db = new KitchenDatabase(':memory:');
  const origin = 'https://community.example.org';
  const token = randomUUID();
  vi.stubEnv('COMMUNITY_API_URL', origin);
  vi.stubEnv('SECRETS_ENCRYPTION_KEY', randomUUID());
  vi.stubEnv('SOUS_CHEF_DEMO', 'false');
  const time = '2026-11-01T10:00:00.000Z';
  const cook = { id: 'baker', name: 'Ada', recipeCount: 1, followerCount: 4, followingCount: 0 };
  const me = { ...cook, id: 'tester', name: 'Sam', moderator: false };
  const snapshot = { version: 1, title: 'Pear pie', tags: ['dessert'], ingredients: [{ name: 'Pears' }],
    steps: [{ text: 'Bake.' }] };
  const listing = { ...snapshot, id: 'pie', revision: 1, author: cook, createdAt: time, updatedAt: time,
    ingredientNames: ['Pears'], likeCount: 0, saveCount: 0, madeCount: 1 };
  const tips = [{ id: 'tip1', author: cook, rating: 5, tip: 'Serve cold.', createdAt: time }];
  const detail = { ...listing, snapshot, visibility: 'public', tips,
    viewer: { liked: false, following: false, own: false } };
  let revision = 1;
  let visibility = 'private';
  const publications: { id?: string; sourceKey: string; snapshot: Record<string, unknown>; visibility: string }[] = [];
  const remote: string[] = [];
  let pantryRequests = 0;
  vi.stubGlobal('fetch', async (input: string | URL, init: RequestInit = {}) => {
    const url = new URL(String(input));
    if (url.origin !== origin) throw new Error('unexpected destination');
    const body = init.body ? JSON.parse(String(init.body)) : {};
    const path = url.pathname;
    const authorization = new Headers(init.headers).get('authorization');
    if (authorization && authorization !== 'Bearer ' + token) throw new Error('wrong session');
    remote.push(path);
    switch (path) {
      case '/api/v1/me':
      case '/api/v2/me': return Response.json(me);
      case '/api/v2/me/profile': Object.assign(me, body); return Response.json(me);
      case '/api/v1/publish':
        if (authorization !== 'Bearer ' + token) throw new Error('No publisher');
        publications.push(body);
        visibility = body.visibility;
        return Response.json({ id: 'souffle', revision: publications.length });
      case '/api/v1/unpublish':
        if (body.id !== 'souffle' || authorization !== 'Bearer ' + token) throw new Error('Incorrect owner');
        visibility = 'private';
        return Response.json({ success: true });
      case '/api/v2/me/recipes': return Response.json({ recipes: [{
        ...listing, id: 'souffle', title: 'Fixture souffle', author: me, visibility, removed: false,
        underReview: false, revision: publications.length, shareUrl: 'https://example.org/r/souffle',
      }], cursor: null });
      case '/api/v2/recipes':
        if (url.searchParams.get('limit') === '50') {
          pantryRequests++;
          if (url.searchParams.get('tag') !== 'dessert' || url.searchParams.get('sort') !== 'new' ||
              [...url.searchParams].length !== 3) throw new Error('Unexpected public pantry query');
          return Response.json({ recipes: [
            { ...listing, id: 'tart', title: 'Pear tart', ingredientNames: ['Pears', 'Cream', 'salt'] }, listing,
          ], cursor: null });
        }
        return Response.json({ recipes: [listing], cursor: null });
      case '/api/v2/feed/following': return Response.json({ recipes: [listing], cursor: null });
      case '/api/v2/tags': return Response.json({ tags: [{ tag: 'dessert', count: 1 }] });
      case '/api/v2/cooks/baker': return Response.json(cook);
      case '/api/v2/recipes/pie/tips': return Response.json({ tips, cursor: null });
      case '/api/v2/revisions': return Response.json({ revisions: { pie: revision } });
      case '/api/v2/recipes/pie': return Response.json({
        ...detail, revision, snapshot: revision < 3 ? snapshot : {
          ...snapshot, title: 'Spiced pear pie', steps: [{ text: 'Add cinnamon, then bake.' }],
        },
      });
      case '/api/v1/recipes/pie': return Response.json(detail);
      case '/api/v2/like': return Response.json({ liked: body.liked, likeCount: 1 });
      case '/api/v2/follow': return Response.json({ following: body.following, followerCount: 5 });
      case '/api/v2/made': return Response.json({ madeCount: 2, rating: 5 });
      case '/api/v2/made/delete': return Response.json({ madeCount: 1, rating: 5 });
      case '/api/v2/report':
      case '/api/v2/save': return Response.json({ success: true });
      default: throw new Error('unexpected operation');
    }
  });

  const operations: string[] = [];
  const server = createServer(async (req, res) => {
    res.setHeader('Content-Type', 'application/json');
    try {
      let text = '';
      for await (const chunk of req) {
        text += chunk;
        if (text.length > 8192) throw new Error('too large');
      }
      if (req.url === '/api/auth' && req.method === 'GET') {
        res.end(JSON.stringify({ authenticated: false }));
        return;
      }
      if (req.method !== 'POST') throw new Error('invalid method');
      const body = JSON.parse(text);
      if (req.url === '/api/auth' && body.flow === 'signUp' && body.email.endsWith('@example.org')) {
        const result = await authenticate(body, db);
        const user = await session(result.token, db);
        await execute('community:setConnection', { token }, user!._id, false, db);
        await execute('inventory:create', { name: 'Pear', locationId: 'pantry', quantity: 3, unit: 'each' }, user!._id, false, db);
        res.setHeader('Set-Cookie', 'sous_chef_session=' + result.token + '; Path=/; HttpOnly');
        res.end(JSON.stringify({ signingIn: true }));
        return;
      }
      const user = await session(req.headers.cookie?.split('=')[1], db);
      if (req.url !== '/api/kitchen' || !user || !/^(community:|households:list|inventory:list|recipes:list|recipes:create|shoppingList:get|mealPlan:list|expiry:list)/.test(body.path))
        throw new Error('unexpected operation');
      operations.push(body.path);
      const value = await execute(body.path, body.args, user._id, false, db);
      if (body.path === 'community:dismissUpdate') revision = 3;
      if (body.path === 'community:saveRecipe') revision = 2;
      if (body.path === 'community:saveRecipe' || body.path === 'community:applyUpdate' ||
          (body.path === 'community:publishReviewed' && publications.length === 1)) {
        // The insert committed. Even a response inviting automatic retry
        // must leave the device with exactly one server copy.
        res.writeHead(503, { 'Retry-After': '0' }).end('{}');
        return;
      }
      res.end(JSON.stringify({ value }));
      if (body.path === 'community:report') server.close();
    } catch {
      res.writeHead(400).end('{}');
      console.error('Failed fixture request after', operations.at(-1));
    }
  });
  try {
    server.listen(18064, '127.0.0.1');
    await once(server, 'listening');
    console.log('Ready for ServerCommunityDeviceTest');
    await once(server, 'close');
    expect(pantryRequests).toBe(1);
    expect(operations.some(op => op.startsWith('community:mod'))).toBe(false);
    expect(operations.filter(op => op === 'community:saveRecipe')).toHaveLength(1);
    expect(remote.filter(path => path === '/api/v2/save')).toHaveLength(1);
    expect(operations.filter(op => op === 'community:dismissUpdate')).toHaveLength(1);
    expect(operations.filter(op => op === 'community:applyUpdate')).toHaveLength(1);
    expect(publications).toHaveLength(2);
    expect(publications[0].visibility).toBe('unlisted');
    expect(publications[0].snapshot).toEqual({ version: 1, title: 'Fixture souffle', tags: [],
      ingredients: [{ name: 'Egg', note: 'Whisked' }], steps: [{ text: 'Bake.' }] });
    expect(publications[1]).toMatchObject({ id: 'souffle', sourceKey: publications[0].sourceKey,
      visibility: 'public', snapshot: { sourceUrl: 'https://example.org/source',
        photoDataUrl: expect.stringMatching(/^data:image\/jpeg;base64,/) } });
    expect(JSON.stringify(publications)).not.toMatch(/Secret|mapping|calories|householdId|recipeId/);
    expect(visibility).toBe('private');
    expect(remote.filter(path => path === '/api/v1/unpublish')).toHaveLength(1);
    const recipes = await db.transaction(tx => tx.query('recipes').collect());
    expect(recipes).toHaveLength(2);
    expect(recipes.find(row => row.title === 'Fixture souffle')?.notes).toBe('Secret');
    const recipe = recipes.find(row => row.title === 'Spiced pear pie')!;
    expect(recipe.title).toBe('Spiced pear pie');
    expect(recipe.notes).toBeUndefined();
    expect(recipe.favorited).toBe(false);
    expect(await db.transaction(tx => tx.query('recipeOrigins').collect())).toHaveLength(1);
  } finally {
    server.close();
    db.close();
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
  }
});
