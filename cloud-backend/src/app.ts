import type { IncomingMessage, ServerResponse } from 'node:http';
import { buildGoogleCallbackUri, buildMetaCallbackUri, buildTiktokCallbackUri, missingProductionConfig, type AppConfig } from './config.ts';
import { AiModelGateway } from './ai-gateway.ts';
import { AuthService } from './auth.ts';
import { enforcePublishApproval, listProviderStatuses, resolveScopesForFeatures } from './connectors.ts';
import { createTokenCrypto, type TokenVaultCrypto } from './crypto.ts';
import { applyCorsHeaders, applySecurityHeaders, extractTrustedClientIp, randomToken, RateLimiter, safeLog } from './security.ts';
import { CloudStorageClient } from './storage.ts';
import { createStore, type AuditEvent, type BackendStore, type CloudTaskRecord, type ConnectionMetadata } from './store.ts';
import { CloudTaskService, CloudTasksDispatcher, type TaskDispatcher } from './tasks.ts';

export interface ApiDeps {
  cfg: AppConfig;
  store: BackendStore;
  crypto: TokenVaultCrypto;
  auth: AuthService;
  tasks: CloudTaskService;
  ai: AiModelGateway;
  storage: CloudStorageClient;
  limiter: RateLimiter;
}

export function buildDefaultDeps(cfg: AppConfig, overrides: Partial<ApiDeps> = {}): ApiDeps {
  const store = overrides.store || createStore(cfg);
  const crypto = overrides.crypto || createTokenCrypto(cfg);
  const auth = overrides.auth || new AuthService(cfg, store, crypto);
  const dispatcher: TaskDispatcher = new CloudTasksDispatcher(cfg);
  const tasks = overrides.tasks || new CloudTaskService(store, dispatcher);
  const ai = overrides.ai || new AiModelGateway(cfg);
  const storage = overrides.storage || new CloudStorageClient(cfg);
  const limiter = overrides.limiter || new RateLimiter();
  return { cfg, store, crypto, auth, tasks, ai, storage, limiter };
}

function sendJson(res: ServerResponse, status: number, body: Record<string, unknown>): void {
  const raw = JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': Buffer.byteLength(raw) });
  res.end(raw);
}

async function readJsonBody(req: IncomingMessage, maxBytes = 64 * 1024): Promise<Record<string, unknown>> {
  const chunks: Buffer[] = [];
  let total = 0;
  for await (const chunk of req) {
    const b = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
    total += b.length;
    if (total > maxBytes) throw new Error('PAYLOAD_TOO_LARGE');
    chunks.push(b);
  }
  const text = Buffer.concat(chunks).toString('utf8').trim();
  if (!text) return {};
  const parsed = JSON.parse(text) as unknown;
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('INVALID_JSON_OBJECT');
  return parsed as Record<string, unknown>;
}

function clientIp(req: IncomingMessage): string {
  return extractTrustedClientIp(req);
}

async function recordAudit(store: BackendStore, uid: string, action: string, resource: string, outcome: AuditEvent['outcome'], detail: string): Promise<void> {
  const ev: AuditEvent = {
    eventId: `aud_${randomToken(8)}`,
    uid,
    action,
    resource,
    outcome,
    detail: detail.slice(0, 200),
    ts: Date.now(),
  };
  await store.putDoc('audit_events', ev.eventId, ev);
}

export function createApiHandler(deps: ApiDeps) {
  const { cfg, store, crypto, auth, tasks, ai, storage, limiter } = deps;

  return async (req: IncomingMessage, res: ServerResponse): Promise<void> => {
    applySecurityHeaders(res);
    const corsOk = applyCorsHeaders(req, res, cfg.corsAllowedOrigins);
    if (!corsOk) {
      return sendJson(res, 403, { ok: false, error: 'Origin not allowed by CORS policy' });
    }
    if (req.method === 'OPTIONS') {
      res.writeHead(204);
      res.end();
      return;
    }

    const url = new URL(req.url || '/', `http://localhost:${cfg.port}`);
    const path = url.pathname;
    const method = (req.method || 'GET').toUpperCase();
    const ip = clientIp(req);

    try {
      // -------- Health & Readiness (public — minimal metadata, zero secrets/internals) --------
      if ((path === '/health' || path === '/v1/health') && method === 'GET') {
        return sendJson(res, 200, {
          ok: true,
          service: 'aira-api',
          status: 'UP',
          googleOAuthConfigured: Boolean(cfg.googleClientId && cfg.googleClientSecret),
        });
      }

      if (path === '/ready' && method === 'GET') {
        const missing = cfg.isProduction ? missingProductionConfig(cfg) : [];
        return sendJson(res, missing.length === 0 ? 200 : 503, {
          ok: missing.length === 0,
          status: missing.length === 0 ? 'READY' : 'NOT_CONFIGURED',
          missingCount: missing.length,
        });
      }

      // -------- Rate-limited OAuth / Auth Public Routes --------
      if (path === '/v1/auth/google/start' && method === 'GET') {
        if (!limiter.allow(`oauth_start:${ip}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Too many login attempts. Please wait a minute.' });
        }
        const challenge = url.searchParams.get('code_challenge') || '';
        const appRedirect = url.searchParams.get('redirect_uri') || undefined;
        const result = await auth.startGoogleAuth({ codeChallenge: challenge, appRedirectUri: appRedirect, purpose: 'login' });
        if (!result.ok) return sendJson(res, result.status, { ok: false, error: result.error });
        if (url.searchParams.get('mode') === 'json') {
          return sendJson(res, 200, { ok: true, authUrl: result.authUrl, callbackUri: buildGoogleCallbackUri(cfg) });
        }
        res.writeHead(302, { Location: result.authUrl });
        res.end();
        return;
      }

      if (path === '/v1/oauth/google/callback' && method === 'GET') {
        if (!limiter.allow(`oauth_cb:${ip}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Too many callback requests.' });
        }
        const err = url.searchParams.get('error');
        if (err) return sendJson(res, 400, { ok: false, error: `Google OAuth denied: ${err}` });
        const code = url.searchParams.get('code') || '';
        const state = url.searchParams.get('state') || '';
        const result = await auth.handleGoogleCallback(code, state);
        if (!result.ok) return sendJson(res, result.status, { ok: false, error: result.error });
        res.writeHead(302, { Location: result.redirectTo });
        res.end();
        return;
      }

      if (path === '/v1/oauth/meta/callback' && method === 'GET') {
        if (!limiter.allow(`oauth_cb:${ip}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Too many callback requests.' });
        }
        const err = url.searchParams.get('error');
        if (err) return sendJson(res, 400, { ok: false, error: `Meta OAuth denied: ${err}` });
        const code = url.searchParams.get('code') || '';
        const state = url.searchParams.get('state') || '';
        const result = await auth.handleMetaCallback(code, state);
        if (!result.ok) return sendJson(res, result.status, { ok: false, error: result.error });
        res.writeHead(302, { Location: result.redirectTo });
        res.end();
        return;
      }

      if (path === '/v1/oauth/tiktok/callback' && method === 'GET') {
        if (!limiter.allow(`oauth_cb:${ip}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Too many callback requests.' });
        }
        const err = url.searchParams.get('error');
        if (err) return sendJson(res, 400, { ok: false, error: `TikTok OAuth denied: ${err}` });
        const code = url.searchParams.get('code') || '';
        const state = url.searchParams.get('state') || '';
        const result = await auth.handleTiktokCallback(code, state);
        if (!result.ok) return sendJson(res, result.status, { ok: false, error: result.error });
        res.writeHead(302, { Location: result.redirectTo });
        res.end();
        return;
      }

      if (path === '/v1/auth/mobile/exchange' && method === 'POST') {
        if (!limiter.allow(`mobile_ex:${ip}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        const body = await readJsonBody(req);
        const result = await auth.exchangeMobileTicket(String(body.ticket || ''), String(body.code_verifier || ''));
        if (!result.ok) return sendJson(res, result.status, { ok: false, error: result.error });
        await recordAudit(store, result.session.user.uid, 'auth_login', 'session', 'allow', 'Mobile PKCE exchange succeeded');
        return sendJson(res, 200, {
          ok: true,
          access_token: result.session.accessToken,
          refresh_token: result.session.refreshToken,
          expires_in: result.session.expiresIn,
          session_id: result.session.sessionId,
          user: result.session.user,
        });
      }

      if (path === '/v1/auth/refresh' && method === 'POST') {
        if (!limiter.allow(`refresh:${ip}`, 30, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        const body = await readJsonBody(req);
        const result = await auth.rotateRefreshToken(String(body.refresh_token || ''));
        if (!result.ok) return sendJson(res, result.status, { ok: false, error: result.error });
        return sendJson(res, 200, {
          ok: true,
          access_token: result.session.accessToken,
          refresh_token: result.session.refreshToken,
          expires_in: result.session.expiresIn,
          session_id: result.session.sessionId,
          user: result.session.user,
        });
      }

      // -------- Authenticated Routes Below --------
      const ctx = await auth.authenticateAccessToken(req.headers.authorization);
      if (!ctx) {
        return sendJson(res, 401, { ok: false, error: 'Authentication required. Invalid or expired session token.' });
      }
      const { user, session } = ctx;

      if (path === '/v1/auth/me' && method === 'GET') {
        return sendJson(res, 200, { ok: true, user, sessionId: session.sessionId });
      }

      if (path === '/v1/auth/logout' && method === 'POST') {
        await auth.logoutSession(session);
        await recordAudit(store, user.uid, 'auth_logout', session.sessionId, 'allow', 'User signed out');
        return sendJson(res, 200, { ok: true, loggedOut: true });
      }

      // Google incremental authorization & status
      if (path === '/v1/connections/google/authorize' && method === 'POST') {
        if (!limiter.allow(`conn_auth:${user.uid}`, 15, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Too many authorization requests.' });
        }
        const body = await readJsonBody(req);
        const features = Array.isArray(body.features) ? body.features.map(String) : [];
        const scopes = resolveScopesForFeatures(features);
        const resAuth = await auth.startGoogleAuth({
          codeChallenge: String(body.code_challenge || ''),
          appRedirectUri: typeof body.redirect_uri === 'string' ? body.redirect_uri : undefined,
          purpose: 'connect_google',
          uid: user.uid,
          requestedScopes: scopes,
        });
        if (!resAuth.ok) return sendJson(res, resAuth.status, { ok: false, error: resAuth.error });
        return sendJson(res, 200, { ok: true, authUrl: resAuth.authUrl, requestedScopes: scopes });
      }

      if (path === '/v1/connections/google/status' && method === 'GET') {
        if (!limiter.allow(`conn_read:${user.uid}`, 60, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        const conn = await store.getDoc<ConnectionMetadata>('connections', `${user.uid}:google`);
        return sendJson(res, 200, {
          ok: true,
          status: !cfg.googleClientId || !cfg.googleClientSecret ? 'NOT_CONFIGURED' : conn?.status || 'AUTHORIZATION_REQUIRED',
          accountName: conn?.accountName || '',
          grantedScopes: conn?.grantedScopes || [],
          callbackUri: buildGoogleCallbackUri(cfg),
        });
      }

      if (path === '/v1/connections/google/disconnect' && method === 'POST') {
        if (!limiter.allow(`conn_auth:${user.uid}`, 15, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        await auth.disconnectGoogle(user.uid);
        await recordAudit(store, user.uid, 'google_disconnect', 'google', 'allow', 'Disconnected & revoked encrypted token');
        return sendJson(res, 200, { ok: true, status: 'DISCONNECTED' });
      }

      if (path === '/v1/connections' && method === 'GET') {
        if (!limiter.allow(`conn_read:${user.uid}`, 60, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        const userConns = await store.listDocsByOwner<ConnectionMetadata>('connections', user.uid, 20);
        const connected = new Set(userConns.filter((c) => c.status === 'CONNECTED').map((c) => c.provider));
        return sendJson(res, 200, {
          ok: true,
          providers: listProviderStatuses(cfg, connected),
          callbackUris: {
            google: buildGoogleCallbackUri(cfg),
            youtube: buildGoogleCallbackUri(cfg),
            facebook: buildMetaCallbackUri(cfg),
            instagram: buildMetaCallbackUri(cfg),
            tiktok: buildTiktokCallbackUri(cfg),
          },
        });
      }

      // Unified 1-tap OAuth authorize & disconnect for YouTube, Facebook, Instagram, TikTok
      const connAuthMatch = path.match(/^\/v1\/connections\/(youtube|facebook|instagram|tiktok)\/authorize$/);
      if (connAuthMatch && method === 'POST') {
        if (!limiter.allow(`conn_auth:${user.uid}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Too many authorization requests.' });
        }
        const provider = connAuthMatch[1] as 'youtube' | 'facebook' | 'instagram' | 'tiktok';
        const body = await readJsonBody(req);
        const appRedirectUri = typeof body.redirect_uri === 'string' ? body.redirect_uri : undefined;
        if (provider === 'youtube') {
          const challenge = String(body.code_challenge || '');
          const ytScopes = resolveScopesForFeatures(['youtube_read', 'youtube_analytics', 'youtube_upload']);
          const r = await auth.startGoogleAuth({
            codeChallenge: challenge,
            appRedirectUri,
            purpose: 'connect_youtube',
            uid: user.uid,
            requestedScopes: ytScopes,
          });
          if (!r.ok) return sendJson(res, r.status, { ok: false, error: r.error });
          return sendJson(res, 200, { ok: true, provider, authUrl: r.authUrl });
        }
        if (provider === 'facebook' || provider === 'instagram') {
          const r = await auth.startMetaAuth({ uid: user.uid, provider, appRedirectUri });
          if (!r.ok) return sendJson(res, r.status, { ok: false, error: r.error });
          return sendJson(res, 200, { ok: true, provider, authUrl: r.authUrl });
        }
        const r = await auth.startTiktokAuth({ uid: user.uid, appRedirectUri });
        if (!r.ok) return sendJson(res, r.status, { ok: false, error: r.error });
        return sendJson(res, 200, { ok: true, provider, authUrl: r.authUrl });
      }

      const connDiscMatch = path.match(/^\/v1\/connections\/(youtube|facebook|instagram|tiktok)\/disconnect$/);
      if (connDiscMatch && method === 'POST') {
        if (!limiter.allow(`conn_auth:${user.uid}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        const provider = connDiscMatch[1] as 'youtube' | 'facebook' | 'instagram' | 'tiktok';
        await auth.disconnectProvider(user.uid, provider);
        await recordAudit(store, user.uid, 'connector_disconnect', provider, 'allow', `Disconnected ${provider}`);
        return sendJson(res, 200, { ok: true, provider, status: 'DISCONNECTED' });
      }

      // Social publish guard (always requires explicit Sentinel approval flag)
      const pubMatch = path.match(/^\/v1\/connectors\/(facebook|instagram|tiktok|youtube)\/publish$/);
      if (pubMatch && method === 'POST') {
        if (!limiter.allow(`publish:${user.uid}`, 10, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Publish rate limit exceeded.' });
        }
        const provider = pubMatch[1];
        const body = await readJsonBody(req);
        const gate = enforcePublishApproval(body.sentinel_approved === true, provider);
        if (!gate.ok) {
          await recordAudit(store, user.uid, 'publish_blocked', provider, 'deny', gate.error || 'Approval missing');
          return sendJson(res, 403, { ok: false, error: gate.error, status: 'APPROVAL_REQUIRED' });
        }
        return sendJson(res, 503, {
          ok: false,
          provider,
          status: provider === 'youtube' ? 'NOT_CONFIGURED' : 'APPROVAL_REQUIRED',
          error: `Live publishing adapter for ${provider} requires configured credentials, verified account scopes, and platform App Review.`,
        });
      }

      // AI Model Gateway (no server keys ever returned to Android)
      if (path === '/v1/ai/generate' && method === 'POST') {
        if (!limiter.allow(`ai:${user.uid}`, 30, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'AI rate limit exceeded.' });
        }
        const body = await readJsonBody(req);
        const prompt = String(body.prompt || '').trim();
        if (!prompt) return sendJson(res, 400, { ok: false, error: 'Prompt is required.' });
        const out = await ai.generate({
          prompt: prompt.slice(0, 8000),
          systemInstruction: typeof body.system_instruction === 'string' ? body.system_instruction.slice(0, 2000) : undefined,
          useGoogleSearchGrounding: body.grounding === true,
          maxOutputTokens: Number(body.max_tokens || 1024),
        });
        return sendJson(res, out.ok ? 200 : 503, { ...out });
      }

      // Durable Cloud Tasks
      if (path === '/v1/tasks' && method === 'POST') {
        if (!limiter.allow(`task_create:${user.uid}`, 20, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Task creation rate limit exceeded.' });
        }
        const body = await readJsonBody(req);
        const allowedKinds: Array<CloudTaskRecord['kind']> = ['browser_navigate', 'browser_action', 'research', 'connector_sync', 'custom'];
        const kind = String(body.kind || 'custom') as CloudTaskRecord['kind'];
        if (!allowedKinds.includes(kind)) {
          return sendJson(res, 400, { ok: false, error: `Invalid task kind: ${kind}` });
        }
        const idemKey = String(req.headers['idempotency-key'] || body.idempotency_key || '').trim() || undefined;
        const payload = body.payload && typeof body.payload === 'object' && !Array.isArray(body.payload)
          ? (body.payload as Record<string, unknown>)
          : {};
        const created = await tasks.createTask(user.uid, kind, payload, idemKey);
        await recordAudit(store, user.uid, 'task_create', created.task.taskId, 'allow', kind);
        return sendJson(res, created.deduplicated ? 200 : 201, {
          ok: true,
          deduplicated: created.deduplicated,
          dispatch: created.dispatchDetail,
          task: created.task,
        });
      }

      if (path === '/v1/tasks' && method === 'GET') {
        if (!limiter.allow(`task_read:${user.uid}`, 60, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
        }
        const list = await tasks.listTasksForOwner(user.uid);
        return sendJson(res, 200, { ok: true, tasks: list });
      }

      const taskMatch = path.match(/^\/v1\/tasks\/(tsk_[A-Za-z0-9_-]+)(?:\/(cancel))?$/);
      if (taskMatch) {
        const [, taskId, sub] = taskMatch;
        if (!sub && method === 'GET') {
          if (!limiter.allow(`task_read:${user.uid}`, 60, 60_000)) {
            return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
          }
          const t = await tasks.getTaskForOwner(user.uid, taskId);
          if (!t) return sendJson(res, 404, { ok: false, error: 'Task not found' });
          return sendJson(res, 200, { ok: true, task: t });
        }
        if (sub === 'cancel' && method === 'POST') {
          if (!limiter.allow(`task_cancel:${user.uid}`, 20, 60_000)) {
            return sendJson(res, 429, { ok: false, error: 'Rate limit exceeded.' });
          }
          const t = await tasks.cancelTaskForOwner(user.uid, taskId);
          if (!t) return sendJson(res, 404, { ok: false, error: 'Task not found' });
          await recordAudit(store, user.uid, 'task_cancel', taskId, 'allow', 'Cancelled by owner');
          return sendJson(res, 200, { ok: true, task: t });
        }
      }

      // Account data export & deletion foundations
      if (path === '/v1/account/export' && method === 'GET') {
        if (!limiter.allow(`acct_export:${user.uid}`, 5, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Export rate limit exceeded.' });
        }
        const [conns, userTasks, audits] = await Promise.all([
          store.listDocsByOwner<ConnectionMetadata>('connections', user.uid, 50),
          store.listDocsByOwner<CloudTaskRecord>('tasks', user.uid, 100),
          store.listDocsByOwner<AuditEvent>('audit_events', user.uid, 100),
        ]);
        const safeConns = conns.map(({ encryptedToken: _omit, ...rest }) => rest);
        return sendJson(res, 200, { ok: true, exportedAt: Date.now(), user, connections: safeConns, tasks: userTasks, auditEvents: audits });
      }

      if (path === '/v1/account' && method === 'DELETE') {
        if (!limiter.allow(`acct_delete:${user.uid}`, 3, 60_000)) {
          return sendJson(res, 429, { ok: false, error: 'Account deletion rate limit exceeded.' });
        }
        const deletedCount = await store.deleteAllUserData(user.uid);
        safeLog('INFO', 'account_deleted', { uid: user.uid, deletedCount });
        return sendJson(res, 200, { ok: true, deletedRecords: deletedCount });
      }

      return sendJson(res, 404, { ok: false, error: 'Route not found' });
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : String(e);
      if (msg === 'PAYLOAD_TOO_LARGE') return sendJson(res, 413, { ok: false, error: 'Request body too large' });
      if (msg === 'INVALID_JSON_OBJECT' || e instanceof SyntaxError) return sendJson(res, 400, { ok: false, error: 'Invalid JSON body' });
      safeLog('ERROR', 'api_unhandled_error', { path, method, msg });
      return sendJson(res, 500, { ok: false, error: 'Internal server error' });
    }
  };
}
