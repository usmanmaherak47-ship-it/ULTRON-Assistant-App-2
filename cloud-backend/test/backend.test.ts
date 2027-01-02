import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { buildDefaultDeps, createApiHandler } from '../src/app.ts';
import { AuthService, type OAuthProviderExchange } from '../src/auth.ts';
import { loadConfig } from '../src/config.ts';
import { buildTokenAad, LocalDevEnvelopeCrypto } from '../src/crypto.ts';
import { listProviderStatuses, enforcePublishApproval, resolveScopesForFeatures } from '../src/connectors.ts';
import {
  extractTrustedClientIp,
  isSafeRedirectUri,
  pkceS256,
  randomToken,
  redactSecrets,
  sanitizeObjectPath,
  validateExternalUrlSyntax,
} from '../src/security.ts';
import { FirestoreRestStore, InMemoryStore } from '../src/store.ts';
import { buildBrowserWorkerHeaders, CloudTaskService, verifyWorkerOidcToken } from '../src/tasks.ts';

function makeTestConfig() {
  return loadConfig({
    NODE_ENV: 'test',
    PORT: '0',
    PUBLIC_BASE_URL: 'https://aira-api-test.example.run.app',
    APP_REDIRECT_SCHEME: 'com.sara.assistant:/oauth2redirect',
    GOOGLE_OAUTH_CLIENT_ID: 'test-client-id.apps.googleusercontent.com',
    GOOGLE_OAUTH_CLIENT_SECRET: 'test-server-secret-only',
  });
}

function makeMockOAuth(nonceOut: { value: string }, sub = 'google_sub_1', email = 'owner@example.com'): OAuthProviderExchange {
  return {
    async exchangeCode() {
      return {
        accessToken: 'mock_google_access_token_xyz',
        refreshToken: '1//mock_google_refresh_token_secret',
        idToken: 'mock_id_token',
        scope: 'openid email profile',
        expiresIn: 3600,
      };
    },
    async verifyIdToken(_tok, _aud, expectedNonce) {
      if (nonceOut.value && nonceOut.value !== expectedNonce) throw new Error('nonce mismatch');
      return { sub, email, name: 'Test Owner' };
    },
    async revokeToken() {},
  };
}

async function withServer(deps: ReturnType<typeof buildDefaultDeps>, fn: (baseUrl: string) => Promise<void>) {
  const srv = http.createServer(createApiHandler(deps));
  await new Promise<void>((resolve) => srv.listen(0, '127.0.0.1', resolve));
  const addr = srv.address() as { port: number };
  try {
    await fn(`http://127.0.0.1:${addr.port}`);
  } finally {
    await new Promise<void>((resolve) => srv.close(() => resolve()));
  }
}

test('health endpoint returns minimal status without exposing secrets or internals', async () => {
  const cfg = makeTestConfig();
  const deps = buildDefaultDeps(cfg);
  await withServer(deps, async (base) => {
    const res = await fetch(`${base}/health`);
    assert.equal(res.status, 200);
    const body = (await res.json()) as Record<string, unknown>;
    assert.equal(body.ok, true);
    assert.equal(body.status, 'UP');
    assert.equal(body.googleOAuthConfigured, true);
    assert.equal(body.storeMode, undefined);
    assert.equal(body.cryptoMode, undefined);
    const raw = JSON.stringify(body);
    assert.ok(!raw.includes('test-server-secret-only'));
    assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
  });
});

test('OAuth PKCE login -> single-use ticket -> rotating refresh -> reuse detection -> logout', async () => {
  const cfg = makeTestConfig();
  const store = new InMemoryStore();
  const crypto = new LocalDevEnvelopeCrypto('unit-test-master-key-0123456789abcdef');
  const auth = new AuthService(cfg, store, crypto, makeMockOAuth({ value: '' }));

  const verifier = randomToken(32);
  const challenge = pkceS256(verifier);

  // Strict redirect allow-list rejects arbitrary public HTTPS hosts
  assert.equal(isSafeRedirectUri('https://evil.example.com/callback', cfg.appRedirectScheme, []), false);
  assert.equal(isSafeRedirectUri('https://allowed.example.com/cb', cfg.appRedirectScheme, ['https://allowed.example.com/cb']), true);
  assert.equal(isSafeRedirectUri(cfg.appRedirectScheme, cfg.appRedirectScheme, []), true);

  const badRedirect = await auth.startGoogleAuth({ codeChallenge: challenge, appRedirectUri: 'https://evil.example.com/cb' });
  assert.equal(badRedirect.ok, false);

  // 1. Start OAuth (identity scopes only!)
  const start = await auth.startGoogleAuth({ codeChallenge: challenge });
  assert.equal(start.ok, true);
  if (!start.ok) return;
  const authUrl = new URL(start.authUrl);
  assert.equal(authUrl.searchParams.get('scope'), 'openid email profile');

  // 2. Callback validates state and issues single-use ticket
  const cb = await auth.handleGoogleCallback('mock_code', start.state);
  assert.equal(cb.ok, true);
  if (!cb.ok) return;

  // Replay of same state MUST fail
  const cbReplay = await auth.handleGoogleCallback('mock_code', start.state);
  assert.equal(cbReplay.ok, false);

  // Verify stored token record is ENCRYPTED (no plaintext refresh token)
  const rawConn = await store.findOneByField<Record<string, unknown>>('connections', 'provider', 'google');
  assert.ok(rawConn);
  assert.ok(!JSON.stringify(rawConn).includes('1//mock_google_refresh_token_secret'));

  // 3. Wrong PKCE verifier MUST fail
  const badEx = await auth.exchangeMobileTicket(cb.ticket, randomToken(32));
  assert.equal(badEx.ok, false);

  // 4. Correct PKCE exchange returns short-lived access + refresh token (NO Google refresh token!)
  const ex = await auth.exchangeMobileTicket(cb.ticket, verifier);
  assert.equal(ex.ok, true);
  if (!ex.ok) return;
  assert.ok(!JSON.stringify(ex.session).includes('1//mock_google_refresh_token_secret'));

  // 5. Reusing same exchange ticket MUST fail
  const exReplay = await auth.exchangeMobileTicket(cb.ticket, verifier);
  assert.equal(exReplay.ok, false);

  // 6. Rotating refresh token succeeds, old token becomes revoked
  const r1 = await auth.rotateRefreshToken(ex.session.refreshToken);
  assert.equal(r1.ok, true);
  if (!r1.ok) return;

  // 7. Replaying rotated refresh token revokes the entire session family!
  const rReplay = await auth.rotateRefreshToken(ex.session.refreshToken);
  assert.equal(rReplay.ok, false);
  const authAfterReuse = await auth.authenticateAccessToken(`Bearer ${r1.session.accessToken}`);
  assert.equal(authAfterReuse, null);

  // 8. Fresh login + concurrent refresh returns 409 + logout invalidates access token
  const s2 = await auth.startGoogleAuth({ codeChallenge: challenge });
  assert.ok(s2.ok);
  const cb2 = await auth.handleGoogleCallback('code2', s2.state);
  assert.ok(cb2.ok);
  const ex2 = await auth.exchangeMobileTicket(cb2.ticket, verifier);
  assert.ok(ex2.ok);

  const [cA, cB] = await Promise.all([
    auth.rotateRefreshToken(ex2.session.refreshToken),
    auth.rotateRefreshToken(ex2.session.refreshToken),
  ]);
  assert.equal([cA.ok, cB.ok].filter(Boolean).length, 1);
  const loser = !cA.ok ? cA : !cB.ok ? cB : null;
  assert.equal(loser?.status, 409);

  const winner = cA.ok ? cA : cB;
  assert.ok(winner.ok);
  const meOk = await auth.authenticateAccessToken(`Bearer ${winner.session.accessToken}`);
  assert.ok(meOk);
  await auth.logoutSession(meOk.session);
  assert.equal(await auth.authenticateAccessToken(`Bearer ${winner.session.accessToken}`), null);
});

test('FirestoreRestStore uses structured :runQuery to find records beyond 100 docs and paginates deletion', async () => {
  const db = new Map<string, Map<string, Record<string, { stringValue?: string; integerValue?: string }>>>();
  let queryCalls = 0;

  const mockFetch = (async (urlInput: string | URL, init?: RequestInit) => {
    const url = String(urlInput);
    const method = init?.method || 'GET';
    if (url.endsWith(':runQuery') && method === 'POST') {
      queryCalls++;
      const q = JSON.parse(String(init?.body || '{}')) as {
        structuredQuery: {
          from: Array<{ collectionId: string }>;
          where: { fieldFilter: { field: { fieldPath: string }; value: { stringValue: string } } };
          limit: number;
        };
      };
      const colName = q.structuredQuery.from[0].collectionId;
      const field = q.structuredQuery.where.fieldFilter.field.fieldPath;
      const val = q.structuredQuery.where.fieldFilter.value.stringValue;
      const lim = q.structuredQuery.limit;
      const col = db.get(colName) || new Map();
      const hits: Array<{ document: { fields: Record<string, { stringValue?: string }> } }> = [];
      for (const fields of col.values()) {
        if (fields[field]?.stringValue === val) {
          hits.push({ document: { fields } });
          if (hits.length >= lim) break;
        }
      }
      return new Response(JSON.stringify(hits.length ? hits : [{}]), { status: 200 });
    }
    const m = url.match(/\/documents\/([^/]+)\/([^/?]+)$/);
    if (m) {
      const colName = decodeURIComponent(m[1]);
      const docId = decodeURIComponent(m[2]);
      if (method === 'PATCH') {
        const body = JSON.parse(String(init?.body || '{}')) as { fields: Record<string, { stringValue?: string; integerValue?: string }> };
        if (!db.has(colName)) db.set(colName, new Map());
        db.get(colName)!.set(docId, body.fields);
        return new Response('{}', { status: 200 });
      }
      if (method === 'GET') {
        const f = db.get(colName)?.get(docId);
        return f ? new Response(JSON.stringify({ fields: f }), { status: 200 }) : new Response('{}', { status: 404 });
      }
      if (method === 'DELETE') {
        db.get(colName)?.delete(docId);
        return new Response('{}', { status: 200 });
      }
    }
    return new Response('unexpected', { status: 500 });
  }) as typeof fetch;

  const store = new FirestoreRestStore('test-proj', '(default)', async () => 'tok', mockFetch);

  // Insert 150 session docs; match is at index 137 (>100!)
  for (let i = 0; i < 150; i++) {
    await store.putDoc('sessions', `ses_${i}`, {
      sessionId: `ses_${i}`,
      uid: i === 137 ? 'usr_target' : 'usr_bulk',
      accessTokenHash: `hash_${i}`,
      refreshTokenHash: `rhash_${i}`,
    });
  }

  const found = await store.findOneByField<{ sessionId: string; uid: string }>('sessions', 'accessTokenHash', 'hash_137');
  assert.ok(found);
  assert.equal(found.sessionId, 'ses_137');
  assert.equal(found.uid, 'usr_target');
  assert.ok(queryCalls >= 1);

  const missing = await store.findOneByField('sessions', 'accessTokenHash', 'does_not_exist');
  assert.equal(missing, null);

  await assert.rejects(() => store.findOneByField('sessions', 'unindexedEvilField', 'x'));

  // Tenant isolation + paginated delete (>100 docs for usr_bulk)
  const deleted = await store.deleteAllUserData('usr_bulk');
  assert.equal(deleted, 150); // 149 sessions + 1 user doc
  const stillThere = await store.findOneByField<{ uid: string }>('sessions', 'accessTokenHash', 'hash_137');
  assert.equal(stillThere?.uid, 'usr_target');
});

test('encrypted token vault enforces AAD user/provider binding', async () => {
  const crypto = new LocalDevEnvelopeCrypto('unit-test-master-key-0123456789abcdef');
  const aadUser1 = buildTokenAad('usr_1', 'google', 'acct_1');
  const aadUser2 = buildTokenAad('usr_2', 'google', 'acct_1');
  const blob = await crypto.encryptJson({ refreshToken: 'secret-val' }, aadUser1);
  const dec = await crypto.decryptJson(blob, aadUser1);
  assert.equal(dec.refreshToken, 'secret-val');
  await assert.rejects(() => crypto.decryptJson(blob, aadUser2));
});

test('unauthenticated, cross-user task access, trusted IP extraction, and rate limits work strictly', async () => {
  const fakeReq = { headers: { 'x-forwarded-for': '1.1.1.1, 203.0.113.42' }, socket: { remoteAddress: '10.0.0.1' } } as http.IncomingMessage;
  assert.equal(extractTrustedClientIp(fakeReq), '203.0.113.42');

  const cfg = makeTestConfig();
  const store = new InMemoryStore();
  const crypto = new LocalDevEnvelopeCrypto('unit-test-master-key-0123456789abcdef');
  const auth = new AuthService(cfg, store, crypto, makeMockOAuth({ value: '' }, 'sub_a', 'a@example.com'));
  const tasks = new CloudTaskService(store, { async dispatch() { return { queued: true, detail: 'mock' }; } });
  const deps = buildDefaultDeps(cfg, { store, crypto, auth, tasks });

  await withServer(deps, async (base) => {
    const unauth = await fetch(`${base}/v1/tasks`);
    assert.equal(unauth.status, 401);

    const vA = randomToken(32);
    const sA = await auth.startGoogleAuth({ codeChallenge: pkceS256(vA) });
    assert.ok(sA.ok);
    const cbA = await auth.handleGoogleCallback('cA', sA.state);
    assert.ok(cbA.ok);
    const exA = await auth.exchangeMobileTicket(cbA.ticket, vA);
    assert.ok(exA.ok);
    const hdrA = { Authorization: `Bearer ${exA.session.accessToken}`, 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-1' };

    const c1 = await fetch(`${base}/v1/tasks`, { method: 'POST', headers: hdrA, body: JSON.stringify({ kind: 'research', payload: { q: 'hi' } }) });
    assert.equal(c1.status, 201);
    const t1 = (await c1.json()) as { task: { taskId: string } };

    const c2 = await fetch(`${base}/v1/tasks`, { method: 'POST', headers: hdrA, body: JSON.stringify({ kind: 'research', payload: { q: 'hi' } }) });
    assert.equal(c2.status, 200);
    const t2 = (await c2.json()) as { task: { taskId: string }; deduplicated: boolean };
    assert.equal(t2.deduplicated, true);
    assert.equal(t2.task.taskId, t1.task.taskId);

    // User B cannot view or cancel User A's task
    const authB = new AuthService(cfg, store, crypto, makeMockOAuth({ value: '' }, 'sub_b', 'b@example.com'));
    const vB = randomToken(32);
    const sB = await authB.startGoogleAuth({ codeChallenge: pkceS256(vB) });
    assert.ok(sB.ok);
    const cbB = await authB.handleGoogleCallback('cB', sB.state);
    assert.ok(cbB.ok);
    const exB = await authB.exchangeMobileTicket(cbB.ticket, vB);
    assert.ok(exB.ok);
    const hdrB = { Authorization: `Bearer ${exB.session.accessToken}` };

    assert.equal((await fetch(`${base}/v1/tasks/${t1.task.taskId}`, { headers: hdrB })).status, 404);
    assert.equal((await fetch(`${base}/v1/tasks/${t1.task.taskId}/cancel`, { method: 'POST', headers: hdrB })).status, 404);
    assert.equal((await fetch(`${base}/v1/tasks/${t1.task.taskId}/cancel`, { method: 'POST', headers: hdrA })).status, 200);

    // Account export rate limit (5/min) triggers 429 on 6th request
    let got429 = false;
    for (let i = 0; i < 6; i++) {
      const r = await fetch(`${base}/v1/account/export`, { headers: hdrA });
      if (r.status === 429) got429 = true;
    }
    assert.equal(got429, true);
  });
});

test('SSRF protection blocks localhost, private IPs, metadata endpoints, bad ports, and dangerous schemes', () => {
  assert.equal(validateExternalUrlSyntax('https://developer.android.com/docs').ok, true);
  assert.equal(validateExternalUrlSyntax('https://developer.android.com:8443/docs').ok, false);
  assert.equal(validateExternalUrlSyntax('http://localhost:8080').ok, false);
  assert.equal(validateExternalUrlSyntax('http://127.0.0.1/admin').ok, false);
  assert.equal(validateExternalUrlSyntax('http://169.254.169.254/computeMetadata/v1/').ok, false);
  assert.equal(validateExternalUrlSyntax('http://10.0.0.5/internal').ok, false);
  assert.equal(validateExternalUrlSyntax('http://192.168.1.1/').ok, false);
  assert.equal(validateExternalUrlSyntax('http://[::1]/').ok, false);
  assert.equal(validateExternalUrlSyntax('http://[::ffff:127.0.0.1]/').ok, false);
  assert.equal(validateExternalUrlSyntax('http://[::ffff:169.254.169.254]/').ok, false);
  assert.equal(validateExternalUrlSyntax('http://2130706433/').ok, false);
  assert.equal(validateExternalUrlSyntax('file:///etc/passwd').ok, false);
  assert.equal(validateExternalUrlSyntax('javascript:alert(1)').ok, false);
  assert.equal(validateExternalUrlSyntax('https://user:pass@example.com').ok, false);
});

test('secret redaction, path confinement, connectors, and publish approval gate work strictly', () => {
  const dirty = 'token AIzaSyABCDEF1234567890abcdef12 1//0abcdef1234567890abcdef GOCSPX-abcdef1234567890 Bearer mysecretvalue12345 {"refresh_token":"supersecret"}';
  const clean = redactSecrets(dirty);
  assert.ok(!clean.includes('AIzaSy'));
  assert.ok(!clean.includes('1//0abc'));
  assert.ok(!clean.includes('GOCSPX-'));
  assert.ok(!clean.includes('mysecretvalue12345'));
  assert.ok(!clean.includes('supersecret'));

  assert.equal(sanitizeObjectPath('usr_123', '../../etc/passwd'), 'users/usr_123/passwd');
  assert.equal(sanitizeObjectPath('../bad', 'file.png'), null);

  assert.deepEqual(resolveScopesForFeatures([]), ['openid', 'email', 'profile']);
  assert.ok(resolveScopesForFeatures(['youtube_read']).includes('https://www.googleapis.com/auth/youtube.readonly'));

  const statuses = listProviderStatuses(loadConfig({}), new Set());
  assert.equal(statuses.find((s) => s.provider === 'google')?.status, 'NOT_CONFIGURED');
  assert.equal(statuses.find((s) => s.provider === 'facebook')?.status, 'NOT_CONFIGURED');

  assert.equal(enforcePublishApproval(false, 'facebook').ok, false);
  assert.equal(enforcePublishApproval(true, 'facebook').ok, true);
});

test('worker OIDC fails closed on missing audience/SA/bad issuer/expiry and separates worker headers', async () => {
  const aud = 'https://dispatcher.run.app';
  const sa = 'aira-staging-dispatcher@proj.iam.gserviceaccount.com';
  const now = 1_800_000_000;

  // Missing expected audience MUST fail closed
  assert.equal((await verifyWorkerOidcToken('Bearer tok', '', [sa])).ok, false);
  // Missing allow-list MUST fail closed
  assert.equal((await verifyWorkerOidcToken('Bearer tok', aud, [])).ok, false);
  // Missing bearer header MUST fail closed
  assert.equal((await verifyWorkerOidcToken(undefined, aud, [sa])).ok, false);

  const mockTokenInfo = (claims: Record<string, unknown>) =>
    (async () => new Response(JSON.stringify(claims), { status: 200 })) as typeof fetch;

  assert.equal(
    (await verifyWorkerOidcToken('Bearer t', aud, [sa], mockTokenInfo({ iss: 'https://evil.example', aud, exp: now + 60, email: sa, email_verified: 'true' }), now)).ok,
    false,
  );
  assert.equal(
    (await verifyWorkerOidcToken('Bearer t', aud, [sa], mockTokenInfo({ iss: 'https://accounts.google.com', aud, exp: now - 10, email: sa, email_verified: 'true' }), now)).ok,
    false,
  );
  assert.equal(
    (await verifyWorkerOidcToken('Bearer t', aud, [sa], mockTokenInfo({ iss: 'https://accounts.google.com', aud: 'https://wrong.run.app', exp: now + 60, email: sa, email_verified: 'true' }), now)).ok,
    false,
  );
  assert.equal(
    (await verifyWorkerOidcToken('Bearer t', aud, [sa], mockTokenInfo({ iss: 'https://accounts.google.com', aud, exp: now + 60, email: 'attacker@proj.iam.gserviceaccount.com', email_verified: 'true' }), now)).ok,
    false,
  );
  assert.equal(
    (await verifyWorkerOidcToken('Bearer t', aud, [sa], mockTokenInfo({ iss: 'https://accounts.google.com', aud, exp: now + 60, email: sa, email_verified: 'true' }), now)).ok,
    true,
  );

  // Separated Cloud Run IAM ID token vs X-Workstation-Token
  const hdrs = buildBrowserWorkerHeaders('worker-app-tok', 'google-id-tok', 'application/json');
  assert.equal(hdrs['X-Workstation-Token'], 'worker-app-tok');
  assert.equal(hdrs['X-Serverless-Authorization'], 'Bearer google-id-tok');
  assert.equal(hdrs.Authorization, undefined);

  // Retry cap at maxAttempts = 3
  const store = new InMemoryStore();
  const svc = new CloudTaskService(store, { async dispatch() { return { queued: false, detail: 'local' }; } });
  const { task } = await svc.createTask('usr_retry', 'custom', {});
  await svc.recordAttemptFailure(task, 'err1');
  assert.equal(task.status, 'QUEUED');
  await svc.recordAttemptFailure(task, 'err2');
  assert.equal(task.status, 'QUEUED');
  await svc.recordAttemptFailure(task, 'err3');
  assert.equal(task.status, 'FAILED');
});

test('1-tap OAuth flows for Facebook, Instagram, YouTube, and TikTok encrypt tokens and redirect back to app', async () => {
  const cfg = loadConfig({
    NODE_ENV: 'test',
    PORT: '0',
    PUBLIC_BASE_URL: 'https://aira-api-test.example.run.app',
    APP_REDIRECT_SCHEME: 'com.sara.assistant:/oauth2redirect',
    GOOGLE_OAUTH_CLIENT_ID: 'test-client-id.apps.googleusercontent.com',
    GOOGLE_OAUTH_CLIENT_SECRET: 'test-google-secret',
    META_APP_ID: '1234567890',
    META_APP_SECRET: 'test-meta-secret',
    TIKTOK_CLIENT_KEY: 'test-tiktok-key',
    TIKTOK_CLIENT_SECRET: 'test-tiktok-secret',
  });
  const mockFetch = (async (urlInput: string | URL) => {
    const u = String(urlInput);
    if (u.startsWith('https://graph.facebook.com/v21.0/oauth/access_token')) {
      return new Response(JSON.stringify({ access_token: 'meta_tok_secret_123', expires_in: 3600 }), { status: 200 });
    }
    if (u.startsWith('https://graph.facebook.com/v21.0/me')) {
      return new Response(JSON.stringify({ id: 'fb_user_42', name: 'Test Page Owner' }), { status: 200 });
    }
    if (u.startsWith('https://open.tiktokapis.com/v2/oauth/token/')) {
      return new Response(JSON.stringify({ access_token: 'tt_tok_secret_456', refresh_token: 'tt_ref_secret', open_id: 'tt_open_9', scope: 'user.info.basic,video.upload', expires_in: 86400 }), { status: 200 });
    }
    return new Response('unexpected', { status: 500 });
  }) as typeof fetch;

  const store = new InMemoryStore();
  const crypto = new LocalDevEnvelopeCrypto('unit-test-master-key-0123456789abcdef');
  const auth = new AuthService(cfg, store, crypto, makeMockOAuth({ value: '' }, 'sub_owner', 'owner@example.com'), mockFetch);
  const deps = buildDefaultDeps(cfg, { store, crypto, auth });

  await withServer(deps, async (base) => {
    // Sign in first via Google PKCE
    const v = randomToken(32);
    const s = await auth.startGoogleAuth({ codeChallenge: pkceS256(v) });
    assert.ok(s.ok);
    const cb = await auth.handleGoogleCallback('code_g', s.state);
    assert.ok(cb.ok);
    const ex = await auth.exchangeMobileTicket(cb.ticket, v);
    assert.ok(ex.ok);
    const hdr = { Authorization: `Bearer ${ex.session.accessToken}`, 'Content-Type': 'application/json' };

    // Facebook 1-tap authorize -> callback -> encrypted vault -> CONNECTED
    const fbAuth = await fetch(`${base}/v1/connections/facebook/authorize`, { method: 'POST', headers: hdr, body: '{}' });
    assert.equal(fbAuth.status, 200);
    const fbJson = (await fbAuth.json()) as { authUrl: string };
    const fbState = new URL(fbJson.authUrl).searchParams.get('state') || '';
    const fbCb = await fetch(`${base}/v1/oauth/meta/callback?code=fbcode&state=${encodeURIComponent(fbState)}`, { redirect: 'manual' });
    assert.equal(fbCb.status, 302);
    assert.equal(fbCb.headers.get('location'), 'com.sara.assistant:/oauth2redirect?connected=facebook&status=ok');

    // Verify token is encrypted (no plaintext token in store)
    const rawFb = await store.getDoc<Record<string, unknown>>('connections', `${ex.session.user.uid}:facebook`);
    assert.ok(rawFb);
    assert.ok(!JSON.stringify(rawFb).includes('meta_tok_secret_123'));

    // TikTok 1-tap authorize -> callback -> encrypted vault -> CONNECTED
    const ttAuth = await fetch(`${base}/v1/connections/tiktok/authorize`, { method: 'POST', headers: hdr, body: '{}' });
    assert.equal(ttAuth.status, 200);
    const ttJson = (await ttAuth.json()) as { authUrl: string };
    const ttState = new URL(ttJson.authUrl).searchParams.get('state') || '';
    const ttCb = await fetch(`${base}/v1/oauth/tiktok/callback?code=ttcode&state=${encodeURIComponent(ttState)}`, { redirect: 'manual' });
    assert.equal(ttCb.status, 302);
    assert.equal(ttCb.headers.get('location'), 'com.sara.assistant:/oauth2redirect?connected=tiktok&status=ok');

    // YouTube 1-tap authorize -> callback -> CONNECTED
    const ytChallenge = pkceS256(randomToken(32));
    const ytAuth = await fetch(`${base}/v1/connections/youtube/authorize`, {
      method: 'POST',
      headers: hdr,
      body: JSON.stringify({ code_challenge: ytChallenge }),
    });
    assert.equal(ytAuth.status, 200);
    const ytJson = (await ytAuth.json()) as { authUrl: string };
    const ytState = new URL(ytJson.authUrl).searchParams.get('state') || '';
    const ytCb = await fetch(`${base}/v1/oauth/google/callback?code=ytcode&state=${encodeURIComponent(ytState)}`, { redirect: 'manual' });
    assert.equal(ytCb.status, 302);
    assert.equal(ytCb.headers.get('location'), 'com.sara.assistant:/oauth2redirect?connected=youtube&status=ok');

    // Verify /v1/connections lists them as CONNECTED and includes exact callbackUris
    const listRes = await fetch(`${base}/v1/connections`, { headers: hdr });
    assert.equal(listRes.status, 200);
    const listBody = (await listRes.json()) as {
      providers: Array<{ provider: string; status: string }>;
      callbackUris: Record<string, string>;
    };
    assert.equal(listBody.providers.find((p) => p.provider === 'facebook')?.status, 'CONNECTED');
    assert.equal(listBody.providers.find((p) => p.provider === 'tiktok')?.status, 'CONNECTED');
    assert.equal(listBody.providers.find((p) => p.provider === 'youtube')?.status, 'CONNECTED');
    assert.equal(listBody.callbackUris.facebook, 'https://aira-api-test.example.run.app/v1/oauth/meta/callback');
    assert.equal(listBody.callbackUris.tiktok, 'https://aira-api-test.example.run.app/v1/oauth/tiktok/callback');

    // Disconnect Facebook
    const disc = await fetch(`${base}/v1/connections/facebook/disconnect`, { method: 'POST', headers: hdr, body: '{}' });
    assert.equal(disc.status, 200);
    assert.equal(await store.getDoc('connections', `${ex.session.user.uid}:facebook`), null);
  });
});

