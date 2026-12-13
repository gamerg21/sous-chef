import { httpAction } from './_generated/server';
import { internal } from './_generated/api';
import { FILTER_MESSAGE, isObjectionable } from '../src/lib/community-filter';
import { hashCommunityToken, newPublisherToken } from './hub';
import { AppleTokenError, appleConfig, cleanDisplayName, exchangeAndroidCode, exchangeAuthorizationCode, sha256Hex, revokeAppleToken, verifyIdentityToken } from './appleAuth';
import { BodyTooLarge, bearerUser, clientAddress, json, readBoundedJson, readBoundedText } from './httpUtil';

const str = (value: unknown, min: number, max: number) =>
  typeof value === 'string' && value.length >= min && value.length <= max ? value : null;

/** POST /api/v1/apple/session {identityToken, authorizationCode, nonce, fullName?} → {token, user}. */
export const appleSession = httpAction(async (ctx, request) => {
  let body: Record<string, unknown>;
  try {
    const parsed = await readBoundedJson(request, 16_000);
    if (!parsed || typeof parsed !== 'object') return json({ error: 'Invalid request' }, 400);
    body = parsed as Record<string, unknown>;
  } catch (error) {
    return json({ error: error instanceof BodyTooLarge ? 'Request too large' : 'Invalid request' }, error instanceof BodyTooLarge ? 413 : 400);
  }
  const identityToken = str(body.identityToken, 20, 8_000);
  const authorizationCode = str(body.authorizationCode, 1, 1_000);
  const nonce = str(body.nonce, 16, 256);
  const fullName = body.fullName === undefined || body.fullName === null ? undefined : str(body.fullName, 0, 200);
  if (!identityToken || !authorizationCode || !nonce || fullName === null) return json({ error: 'Invalid request' }, 400);

  const { allowed } = await ctx.runMutation(internal.rateLimit.checkAndRecord, {
    scope: 'apple-session-ip', subject: clientAddress(request), windowMs: 60_000, max: 30,
  });
  if (!allowed) return json({ error: 'Too many sign-in attempts. Try again in a minute.' }, 429);

  const config = appleConfig();
  if (!config) return json({ error: 'Sign in with Apple is not configured on this community' }, 503);

  let sub: string;
  try {
    sub = (await verifyIdentityToken(identityToken, { audience: config.bundleId, rawNonce: nonce })).sub;
  } catch (error) {
    if (error instanceof AppleTokenError) return json({ error: 'Sign in with Apple could not be verified' }, 401);
    console.error('Apple identity verification unavailable:', error instanceof Error ? error.message : 'unknown error');
    return json({ error: 'Sign in with Apple is unavailable right now' }, 502);
  }

  const perUser = await ctx.runMutation(internal.rateLimit.checkAndRecord, {
    scope: 'apple-session-user', subject: sub, windowMs: 10 * 60_000, max: 10,
  });
  if (!perUser.allowed) return json({ error: 'Too many sign-in attempts. Try again later.' }, 429);

  let refreshToken: string | undefined;
  try {
    refreshToken = await exchangeAuthorizationCode(config, authorizationCode);
  } catch (error) {
    // An existing account keeps its stored refresh token; a new one needs this exchange.
    console.error('Apple code exchange failed:', error instanceof Error ? error.message : 'unknown error');
  }

  const token = newPublisherToken();
  if (await ctx.runQuery(internal.apple.isSuspended, { sub })) {
    return json({ error: 'This community account is suspended for breaking the community guidelines.' }, 403);
  }
  const user = await ctx.runMutation(internal.apple.signIn, { sub, fullName, refreshToken, tokenHash: await hashCommunityToken(token) });
  if (!user) return json({ error: 'Sign in with Apple is unavailable right now' }, 502);
  return json({ token, user: { id: user.userId, name: user.name } });
});

/** POST /api/v1/account/delete: revokes Apple tokens, then deletes the account and its publications. */
export const deleteAccount = httpAction(async (ctx, request) => {
  const userId = await bearerUser(ctx, request);
  if (!userId) return json({ error: 'Not authenticated' }, 401);

  const refreshTokens = await ctx.runQuery(internal.apple.refreshTokensForUser, { userId });
  const config = appleConfig();
  for (const { clientId, token } of refreshTokens) {
    try {
      if (!config) throw new Error('Sign in with Apple is not configured');
      await revokeAppleToken(clientId ? { ...config, bundleId: clientId } : config, token);
    } catch (error) {
      // Deletion proceeds; the person can still remove the app in Apple ID settings.
      console.error('Apple token revocation failed:', error instanceof Error ? error.message : 'unknown error');
    }
  }

  for (let batch = 0; batch < 1_000; batch++) {
    const { done } = await ctx.runMutation(internal.apple.deleteAccountBatch, { userId });
    if (done) return json({ success: true });
  }
  return json({ error: 'Account deletion did not finish. Try again.' }, 500);
});

/** POST /api/v1/me/name {name}: optional display name change, 1–40 characters. */
export const updateName = httpAction(async (ctx, request) => {
  const userId = await bearerUser(ctx, request);
  if (!userId) return json({ error: 'Not authenticated' }, 401);
  try {
    const body = (await readBoundedJson(request, 4_000)) as { name?: unknown } | null;
    const name = typeof body?.name === 'string' ? body.name.trim() : '';
    if (!name || Array.from(name).length > 40) return json({ error: 'Names are 1–40 characters' }, 400);
    if (isObjectionable(name)) return json({ error: FILTER_MESSAGE }, 400);
    return json(await ctx.runMutation(internal.apple.setName, { userId, name }));
  } catch {
    return json({ error: 'Invalid request' }, 400);
  }
});

const opaque = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-f]{64}$/.test(value);
const invalidAndroid = () => json({ error: 'Start Sign in with Apple again in Sous Chef.' }, 400);

function androidConfig() {
  const config = appleConfig();
  const clientId = process.env.APPLE_SERVICES_ID?.trim();
  const site = process.env.CONVEX_SITE_URL;
  if (!config || !clientId || clientId === config.bundleId || !/^[a-zA-Z0-9.-]{3,255}$/.test(clientId) ||
      !site || !/^https:\/\/[a-z0-9-]+\.convex\.site$/.test(site)) return null;
  return { ...config, bundleId: clientId, redirect: site + '/api/v1/apple/android/return' };
}

function firstNameAndSurname(value: string | null): string | undefined {
  if (!value) return;
  try {
    const user = JSON.parse(value) as { name?: { firstName?: unknown; lastName?: unknown } };
    return cleanDisplayName([cleanDisplayName(user.name?.firstName), cleanDisplayName(user.name?.lastName)].join(' '));
  } catch { return; }
}

// Apple form-posts to one registered callback. Never send the authorization
// code, identity, name or publisher token through Android's intent resolver.
export const androidReturn = httpAction(async (ctx, request) => {
  const config = androidConfig();
  if (!config || request.headers.get('content-type')?.split(';')[0].trim() !== 'application/x-www-form-urlencoded') return invalidAndroid();
  let form: URLSearchParams;
  try { form = new URLSearchParams(await readBoundedText(request, 16_000)); }
  catch { return invalidAndroid(); }
  const state = form.get('state');
  if (!opaque(state) || ['state', 'code', 'error', 'user'].some(k => form.getAll(k).length > 1)) return invalidAndroid();
  const code = str(form.get('code'), 1, 1_000);
  if (form.has('error') ? form.has('code') : !code) return invalidAndroid();
  const ticket = newPublisherToken();
  const accepted = await ctx.runMutation(internal.apple.receiveAndroid, {
    stateHash: await sha256Hex(state), clientId: config.bundleId, ticketHash: await sha256Hex(ticket),
    code: code ?? undefined, name: firstNameAndSurname(form.get('user')),
  });
  if (!accepted) return invalidAndroid();
  return new Response(null, { status: 303, headers: {
    Location: 'com.georgevina.souschef.auth://apple/return#' + state + '.' + (code ? ticket : 'cancel'),
    'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer',
  } });
});

export const androidSession = httpAction(async (ctx, request) => {
  const config = androidConfig();
  if (!config) return json({ error: 'Sign in with Apple for Android is not configured.' }, 503);
  let body: Record<string, unknown>;
  try {
    const parsed = await readBoundedJson(request, 1_024);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return invalidAndroid();
    body = parsed as Record<string, unknown>;
  } catch { return invalidAndroid(); }

  const start = new URL(request.url).pathname.endsWith('/start');
  const { allowed } = await ctx.runMutation(internal.rateLimit.checkAndRecord, {
    scope: start ? 'apple-android-start' : 'apple-android-finish', subject: clientAddress(request), windowMs: 60_000, max: 30,
  });
  if (!allowed) return json({ error: 'Too many attempts.' }, 429);
  const clientId = config.bundleId;
  if (start) {
    if (!opaque(body.challenge)) return invalidAndroid();
    const state = newPublisherToken();
    await ctx.runMutation(internal.apple.beginAndroid, {
      stateHash: await sha256Hex(state), challenge: body.challenge, clientId,
    });
    return json({ clientId, state });
  }
  const { state, ticket, nonce } = body;
  if (!opaque(state) || !opaque(ticket) || !opaque(nonce)) return invalidAndroid();
  const grant = await ctx.runMutation(internal.apple.takeAndroid, {
    stateHash: await sha256Hex(state), clientId, challenge: await sha256Hex(nonce), ticketHash: await sha256Hex(ticket),
  });
  if (!grant) return invalidAndroid();
  try {
    const { sub, refreshToken } = await exchangeAndroidCode(config, grant.code, config.redirect, nonce);
    const perUser = await ctx.runMutation(internal.rateLimit.checkAndRecord, {
      scope: 'apple-session-user', subject: sub, windowMs: 10 * 60_000, max: 10,
    });
    if (!perUser.allowed) return json({ error: 'Too many attempts.' }, 429);
    if (await ctx.runQuery(internal.apple.isSuspended, { sub })) return json({ error: 'Account suspended.' }, 403);
    const token = newPublisherToken();
    const user = await ctx.runMutation(internal.apple.signIn, {
      sub, webClientId: clientId, fullName: grant.name, refreshToken, tokenHash: await hashCommunityToken(token),
    });
    if (user) return json({ token, user: { id: user.userId, name: user.name } });
  } catch (e) {
    if (e instanceof AppleTokenError) return json({ error: 'Sign in with Apple could not be verified.' }, 401);
  }
  return json({ error: 'Sign in with Apple is unavailable.' }, 502);
});
