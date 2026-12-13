// Run with legacy.sh, which supplies the last pre-v2 server from Git.
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { readAuthorizedFile } from '../../src/server/kitchen/files';
import { once } from 'node:events';
import { expect, test, vi } from 'vitest';
import { KitchenDatabase } from '../../src/server/kitchen/database';
import { authenticate, session } from '../../src/server/kitchen/authentication';
import { execute } from '../../src/server/kitchen/execute';

test('scoped Community saves on the pre-v2 server', async () => {
  const db = new KitchenDatabase(':memory:');
  const origin = 'https://legacy.example.org';
  vi.stubEnv('COMMUNITY_API_URL', origin);
  vi.stubEnv('SOUS_CHEF_DEMO', 'false');
  vi.stubEnv('SOUS_CHEF_ALLOW_SIGNUP', 'true');
  const pie = {
    id: 'pie', revision: 1, author: { id: 'baker', name: 'Ada' }, createdAt: '2026-11-01T10:00:00.000Z',
    snapshot: { version: 1, title: 'Pear pie',
      photoDataUrl: 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', tags: ['Dessert'], steps: [{ text: 'Bake.' }],
      ingredients: [{ name: 'Pears', note: 'MAPPING: Ripe' }] },
  };
  vi.stubGlobal('fetch', async (input: string | URL) => {
    const url = new URL(String(input));
    if (url.origin === origin) {
      if (url.pathname === '/api/v1/recipes' && url.searchParams.get('search') === 'Pear' &&
          url.searchParams.get('limit') === '50') return Response.json({ recipes: [pie] });
      if (url.pathname === '/api/v1/recipes/pie') return Response.json(pie);
      if (url.pathname === '/api/v1/recipes/plum')
        return Response.json({ ...pie, id: 'plum', snapshot: { ...pie.snapshot, title: 'Plum jam' } });
    }
    throw new Error('Unexpected Community request');
  });
  let destination: string | undefined;
  const memberEmail = 'cook@example.org';
  const member = await authenticate({ flow: 'signUp', email: memberEmail, password: randomUUID() }, db);
  const memberId = (await session(member.token, db))!._id;
  let image = '';
  let creates = 0;
  let lost = false;
  let unsupported = 0;
  const server = createServer(async (req, res) => {
    res.setHeader('Content-Type', 'application/json');
    try {
      if (req.url === '/api/auth' && req.method === 'GET') {
        res.end(JSON.stringify({ authenticated: false }));
        return;
      }
      const user = await session(req.headers.cookie?.split('=')[1], db);
      if (user && req.url === '/api/files' && req.method === 'POST' && req.headers['content-type'] === 'image/jpeg') {
        image = randomUUID();
        const chunks: Buffer[] = [];
        for await (const chunk of req) chunks.push(chunk);
        await db.transaction(async () => {
          db.sql.prepare('INSERT INTO files VALUES(?,?,?,?)').run(image, user._id, 'image/jpeg', Buffer.concat(chunks));
        });
        res.end(JSON.stringify({ storageId: image }));
        return;
      }
      if (user && image && req.url === '/api/files/' + image && req.method === 'GET') {
        const file = readAuthorizedFile(db.sql, image, user._id)!;
        res.setHeader('Content-Type', file.mime);
        res.end(file.bytes);
        return;
      }
      let text = '';
      for await (const chunk of req) {
        text += chunk;
        if (text.length > 8192) throw new Error('too large');
      }
      const body = JSON.parse(text);
      if (req.method !== 'POST') throw new Error('invalid method');
      if (req.url === '/api/auth' && body.flow === 'signUp' && body.email.endsWith('@example.org')) {
        const auth = await authenticate(body, db);
        const user = await session(auth.token, db);
        destination = await execute<string>('households:create', { name: 'Second kitchen' }, user!._id, false, db);
        await execute('households:addMember', { householdId: destination, email: memberEmail }, user!._id, false, db);
        res.setHeader('Set-Cookie', 'sous_chef_session=' + auth.token + '; Path=/; HttpOnly');
        res.end(JSON.stringify({ signingIn: true }));
        return;
      }
      if (!user || req.url !== '/api/kitchen' || ![
        'households:list', 'community:me', 'community:connection', 'community:listRecipes', 'community:getRecipe',
        'storage:saveStorageId', 'inventory:list', 'recipes:list', 'recipes:create', 'shoppingList:get', 'mealPlan:list', 'expiry:list',
      ].includes(body.path)) throw new Error('Unexpected operation');
      const value = await execute(body.path, body.args, user._id, false, db);
      if (body.path === 'recipes:create') {
        creates++;
        if (body.args.title === 'Plum jam') {
          lost = true;
          res.writeHead(503, { 'Retry-After': '0' }).end('{}');
          return;
        }
      }
      res.end(JSON.stringify({ value }));
      if (lost && body.path === 'recipes:list' && body.args.householdId !== destination) server.close();
    } catch (error) {
      if (error instanceof Error && error.message === 'Unknown operation') {
        unsupported++;
        res.writeHead(400).end(JSON.stringify({ error: error.message }));
      } else {
        console.error('Unexpected fixture failure');
        res.writeHead(400).end('{}');
      }
    }
  });
  try {
    server.listen(18064, '127.0.0.1');
    await once(server, 'listening');
    console.log('Ready for LegacyCommunityDeviceTest');
    await once(server, 'close');
    expect(readAuthorizedFile(db.sql, image, memberId)?.mime).toBe('image/jpeg');
    expect(readAuthorizedFile(db.sql, image, null)).toBeNull();
    expect(unsupported).toBe(1);
    expect(creates).toBe(2);
    const rows = await db.transaction(tx => tx.query('recipes').collect());
    expect(rows.map(row => row.title).sort()).toEqual(['Pear pie', 'Plum jam']);
    expect(rows.every(row => row.householdId === destination && row.visibility === 'private')).toBe(true);
  } finally {
    server.close();
    db.close();
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
  }
});
