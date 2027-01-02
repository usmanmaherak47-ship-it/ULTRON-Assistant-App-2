import type { AppConfig } from './config.ts';
import { getGcpMetadataToken } from './crypto.ts';
import { randomToken, safeEqual, safeLog } from './security.ts';
import type { BackendStore, CloudTaskRecord } from './store.ts';

export interface TaskDispatcher {
  dispatch(task: CloudTaskRecord): Promise<{ queued: boolean; detail: string }>;
}

/**
 * Separates Cloud Run service identity token from the private application worker token.
 * Never combines both credentials inside the same Authorization header.
 */
export function buildBrowserWorkerHeaders(
  workerToken: string,
  cloudRunIdentityToken?: string,
  contentType?: string,
): Record<string, string> {
  const headers: Record<string, string> = {};
  if (workerToken) headers['X-Workstation-Token'] = workerToken;
  if (cloudRunIdentityToken) headers['X-Serverless-Authorization'] = `Bearer ${cloudRunIdentityToken}`;
  if (contentType) headers['Content-Type'] = contentType;
  return headers;
}

/**
 * Separates Cloud Run service identity token from the private application worker token.
 * Never combines both credentials inside the same Authorization header.
 */
export function buildBrowserWorkerHeaders(
  workerToken: string,
  cloudRunIdentityToken?: string,
  contentType?: string,
): Record<string, string> {
  const headers: Record<string, string> = {};
  if (workerToken) headers['X-Workstation-Token'] = workerToken;
  if (cloudRunIdentityToken) headers['X-Serverless-Authorization'] = `Bearer ${cloudRunIdentityToken}`;
  if (contentType) headers['Content-Type'] = contentType;
  return headers;
}

/** Real Google Cloud Tasks REST dispatcher with OIDC service-to-service auth. */
export class CloudTasksDispatcher implements TaskDispatcher {
  private cfg: AppConfig;
  private tokenFn: () => Promise<string>;

  constructor(cfg: AppConfig, tokenFn: () => Promise<string> = getGcpMetadataToken) {
    this.cfg = cfg;
    this.tokenFn = tokenFn;
  }

  async dispatch(task: CloudTaskRecord): Promise<{ queued: boolean; detail: string }> {
    if (!this.cfg.cloudTasksQueuePath || !this.cfg.dispatcherUrl) {
      return { queued: false, detail: 'Cloud Tasks queue not configured (task saved in Firestore as QUEUED).' };
    }
    const tok = await this.tokenFn();
    const body = {
      task: {
        httpRequest: {
          httpMethod: 'POST',
          url: `${this.cfg.dispatcherUrl}/internal/dispatch`,
          headers: { 'Content-Type': 'application/json' },
          oidcToken: this.cfg.dispatcherServiceAccount
            ? { serviceAccountEmail: this.cfg.dispatcherServiceAccount, audience: this.cfg.dispatcherUrl }
            : undefined,
          body: Buffer.from(JSON.stringify({ taskId: task.taskId, uid: task.uid })).toString('base64'),
        },
      },
    };
    const res = await fetch(`https://cloudtasks.googleapis.com/v2/${this.cfg.cloudTasksQueuePath}/tasks`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    });
    if (!res.ok) return { queued: false, detail: `Cloud Tasks HTTP ${res.status}` };
    return { queued: true, detail: 'Dispatched to Cloud Tasks' };
  }
}

/** Verifies Google Cloud OIDC ID token sent by Cloud Tasks to private worker endpoints (fails closed). */
export async function verifyWorkerOidcToken(
  authHeader: string | undefined,
  expectedAudience: string,
  allowedServiceAccounts: string[],
  fetchFn: typeof fetch = fetch,
  nowSec = Math.floor(Date.now() / 1000),
): Promise<{ ok: true; email: string } | { ok: false; reason: string }> {
  if (!expectedAudience || !expectedAudience.startsWith('https://')) {
    return { ok: false, reason: 'Server DISPATCHER_URL audience is not configured (failing closed)' };
  }
  if (!allowedServiceAccounts || allowedServiceAccounts.length === 0) {
    return { ok: false, reason: 'Allowed dispatcher service accounts are not configured (failing closed)' };
  }
  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    return { ok: false, reason: 'Missing OIDC bearer token' };
  }
  const token = authHeader.slice(7).trim();
  if (!token) return { ok: false, reason: 'Empty OIDC bearer token' };
  const res = await fetchFn(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(token)}`);
  if (!res.ok) return { ok: false, reason: 'OIDC token rejected by Google tokeninfo' };
  const claims = (await res.json()) as {
    aud?: string;
    iss?: string;
    exp?: string | number;
    email?: string;
    email_verified?: string | boolean;
  };
  const validIss = claims.iss === 'https://accounts.google.com' || claims.iss === 'accounts.google.com';
  if (!validIss) {
    return { ok: false, reason: 'Invalid OIDC issuer' };
  }
  const exp = Number(claims.exp || 0);
  if (!Number.isFinite(exp) || exp <= nowSec) {
    return { ok: false, reason: 'OIDC token missing expiry or expired' };
  }
  if (!claims.aud || !safeEqual(claims.aud, expectedAudience)) {
    return { ok: false, reason: 'OIDC audience mismatch' };
  }
  const verified = claims.email_verified === 'true' || claims.email_verified === true;
  if (!claims.email || !verified) {
    return { ok: false, reason: 'Unverified service account email' };
  }
  if (!allowedServiceAccounts.includes(claims.email)) {
    return { ok: false, reason: 'Service account not authorized to call worker' };
  }
  return { ok: true, email: claims.email };
}

export class CloudTaskService {
  private store: BackendStore;
  private dispatcher: TaskDispatcher;

  constructor(store: BackendStore, dispatcher: TaskDispatcher) {
    this.store = store;
    this.dispatcher = dispatcher;
  }

  async createTask(
    uid: string,
    kind: CloudTaskRecord['kind'],
    payload: Record<string, unknown>,
    idempotencyKey?: string,
  ): Promise<{ task: CloudTaskRecord; deduplicated: boolean; dispatchDetail: string }> {
    if (idempotencyKey) {
      const existing = await this.store.listDocsByOwner<CloudTaskRecord>('tasks', uid, 100);
      const hit = existing.find((t) => t.idempotencyKey === idempotencyKey);
      if (hit) return { task: hit, deduplicated: true, dispatchDetail: 'Idempotent replay returned existing task' };
    }
    const now = Date.now();
    const task: CloudTaskRecord = {
      taskId: `tsk_${randomToken(10)}`,
      uid,
      kind,
      status: 'QUEUED',
      idempotencyKey: idempotencyKey || undefined,
      payload,
      progress: 0,
      attempts: 0,
      maxAttempts: 3,
      createdAt: now,
      updatedAt: now,
    };
    await this.store.putDoc('tasks', task.taskId, task);
    const d = await this.dispatcher.dispatch(task);
    safeLog('INFO', 'task_created', { uid, taskId: task.taskId, kind, queued: d.queued });
    return { task, deduplicated: false, dispatchDetail: d.detail };
  }

  async getTaskForOwner(uid: string, taskId: string): Promise<CloudTaskRecord | null> {
    const task = await this.store.getDoc<CloudTaskRecord>('tasks', taskId);
    if (!task || task.uid !== uid) return null;
    return task;
  }

  async listTasksForOwner(uid: string): Promise<CloudTaskRecord[]> {
    return this.store.listDocsByOwner<CloudTaskRecord>('tasks', uid, 50);
  }

  async cancelTaskForOwner(uid: string, taskId: string): Promise<CloudTaskRecord | null> {
    const task = await this.getTaskForOwner(uid, taskId);
    if (!task) return null;
    if (task.status === 'COMPLETED' || task.status === 'CANCELLED') return task;
    task.status = 'CANCELLED';
    task.updatedAt = Date.now();
    await this.store.putDoc('tasks', task.taskId, task);
    return task;
  }

  async recordAttemptFailure(task: CloudTaskRecord, errorMessage: string): Promise<CloudTaskRecord> {
    task.attempts += 1;
    task.error = errorMessage.slice(0, 300);
    task.status = task.attempts >= task.maxAttempts ? 'FAILED' : 'QUEUED';
    task.updatedAt = Date.now();
    await this.store.putDoc('tasks', task.taskId, task);
    return task;
  }
}
