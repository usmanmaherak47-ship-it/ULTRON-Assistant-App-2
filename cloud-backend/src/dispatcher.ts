import http from 'node:http';
import { loadConfig } from './config.ts';
import { getGcpIdentityToken } from './crypto.ts';
import { applySecurityHeaders, safeLog, validateExternalUrlResolved } from './security.ts';
import { createStore, type CloudTaskRecord } from './store.ts';
import { buildBrowserWorkerHeaders, verifyWorkerOidcToken } from './tasks.ts';

/**
 * Private Cloud Run service: aira-dispatcher.
 * Only callable by Cloud Tasks using a verified Google Cloud OIDC ID token.
 * Communicates with private aira-browser-worker using separated credentials:
 *   - X-Serverless-Authorization: Bearer <Google Cloud Run identity token>
 *   - X-Workstation-Token: <Secret Manager WORKSTATION_API_TOKEN>
 */
const cfg = loadConfig();
const store = createStore(cfg);
const allowedSas = cfg.dispatcherServiceAccount ? [cfg.dispatcherServiceAccount] : [];

function send(res: http.ServerResponse, code: number, obj: Record<string, unknown>) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(obj));
}

const server = http.createServer(async (req, res) => {
  applySecurityHeaders(res);
  const url = new URL(req.url || '/', `http://localhost:${cfg.port}`);

  if (url.pathname === '/health' && req.method === 'GET') {
    return send(res, 200, { ok: true, service: 'aira-dispatcher', status: 'UP' });
  }

  if (url.pathname === '/internal/dispatch' && req.method === 'POST') {
    const auth = await verifyWorkerOidcToken(req.headers.authorization, cfg.dispatcherUrl, allowedSas);
    if (!auth.ok) {
      safeLog('WARN', 'dispatcher_oidc_rejected', { reason: auth.reason });
      return send(res, 403, { ok: false, error: auth.reason });
    }
    const chunks: Buffer[] = [];
    let total = 0;
    for await (const c of req) {
      const b = Buffer.isBuffer(c) ? c : Buffer.from(c);
      total += b.length;
      if (total > 64 * 1024) return send(res, 413, { ok: false, error: 'Payload too large' });
      chunks.push(b);
    }
    let body: { taskId?: string; uid?: string };
    try {
      body = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}') as { taskId?: string; uid?: string };
    } catch {
      return send(res, 400, { ok: false, error: 'Invalid JSON payload' });
    }
    if (!body.taskId || !body.uid) return send(res, 400, { ok: false, error: 'Missing taskId or uid' });

    const task = await store.getDoc<CloudTaskRecord>('tasks', body.taskId);
    if (!task || task.uid !== body.uid) return send(res, 404, { ok: false, error: 'Task not found' });
    if (task.status === 'CANCELLED' || task.status === 'COMPLETED') {
      return send(res, 200, { ok: true, skipped: task.status });
    }

    task.status = 'RUNNING';
    task.attempts += 1;
    task.updatedAt = Date.now();
    await store.putDoc('tasks', task.taskId, task);

    try {
      if (task.kind === 'browser_navigate') {
        const targetUrl = String(task.payload.url || '');
        const check = await validateExternalUrlResolved(targetUrl);
        if (!check.ok) throw new Error(check.reason);
        if (!cfg.browserWorkerUrl || !cfg.browserWorkerToken) {
          throw new Error('BROWSER_WORKER_NOT_CONFIGURED');
        }
        const idToken = cfg.browserWorkerUrl.startsWith('https://')
          ? await getGcpIdentityToken(cfg.browserWorkerUrl)
          : undefined;
        const baseHeaders = buildBrowserWorkerHeaders(cfg.browserWorkerToken, idToken);
        const jsonHeaders = buildBrowserWorkerHeaders(cfg.browserWorkerToken, idToken, 'application/json');

        const createRes = await fetch(`${cfg.browserWorkerUrl}/sessions`, {
          method: 'POST',
          headers: baseHeaders,
        });
        if (!createRes.ok) throw new Error(`Worker session HTTP ${createRes.status}`);
        const sess = (await createRes.json()) as { sessionId?: string };
        const sid = sess.sessionId || '';
        try {
          const navRes = await fetch(`${cfg.browserWorkerUrl}/sessions/${encodeURIComponent(sid)}/navigate`, {
            method: 'POST',
            headers: jsonHeaders,
            body: JSON.stringify({ url: check.url.toString() }),
          });
          const navBody = (await navRes.json()) as Record<string, unknown>;
          if (!navRes.ok) throw new Error(String(navBody.error || `Worker navigate HTTP ${navRes.status}`));
          task.status = 'COMPLETED';
          task.progress = 100;
          task.result = navBody;
        } finally {
          if (sid) {
            await fetch(`${cfg.browserWorkerUrl}/sessions/${encodeURIComponent(sid)}`, {
              method: 'DELETE',
              headers: baseHeaders,
            }).catch(() => {});
          }
        }
      } else {
        task.status = 'COMPLETED';
        task.progress = 100;
        task.result = { note: `Task kind '${task.kind}' acknowledged by dispatcher.` };
      }
      task.updatedAt = Date.now();
      await store.putDoc('tasks', task.taskId, task);
      return send(res, 200, { ok: true, taskId: task.taskId, status: task.status });
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : String(e);
      task.error = msg.slice(0, 300);
      task.status = task.attempts >= task.maxAttempts ? 'FAILED' : 'QUEUED';
      task.updatedAt = Date.now();
      await store.putDoc('tasks', task.taskId, task);
      safeLog('ERROR', 'dispatcher_task_error', { taskId: task.taskId, msg });
      return send(res, task.status === 'FAILED' ? 200 : 500, { ok: false, error: task.error, status: task.status });
    }
  }

  return send(res, 404, { ok: false, error: 'Not found' });
});

server.headersTimeout = 10_000;
server.requestTimeout = 90_000;
server.keepAliveTimeout = 5_000;

server.listen(cfg.port, '0.0.0.0', () => {
  safeLog('INFO', 'aira_dispatcher_started', { port: cfg.port });
});
