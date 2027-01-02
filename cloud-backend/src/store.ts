import fs from 'node:fs';
import path from 'node:path';
import type { AppConfig } from './config.ts';
import { getGcpMetadataToken, type EncryptedBlob } from './crypto.ts';

export interface UserProfile {
  uid: string;
  email: string;
  name: string;
  picture?: string;
  createdAt: number;
  updatedAt: number;
}

export type OAuthPurpose =
  | 'login'
  | 'connect_google'
  | 'connect_youtube'
  | 'connect_facebook'
  | 'connect_instagram'
  | 'connect_tiktok';

export interface OAuthStateRecord {
  stateHash: string;
  purpose: OAuthPurpose;
  uid?: string;
  nonce: string;
  codeChallenge: string;
  codeVerifier?: string;
  appRedirectUri: string;
  requestedScopes: string[];
  expiresAt: number;
  used: boolean;
}

export interface MobileExchangeTicket {
  ticketHash: string;
  uid: string;
  purpose: OAuthPurpose;
  codeChallenge: string;
  grantedScopes: string[];
  expiresAt: number;
  used: boolean;
}

export interface SessionRecord {
  sessionId: string;
  uid: string;
  accessTokenHash: string;
  refreshTokenHash: string;
  refreshFamilyId: string;
  accessExpiresAt: number;
  refreshExpiresAt: number;
  revoked: boolean;
  rotatedToSessionId?: string;
  createdAt: number;
  lastUsedAt: number;
}

export interface ConnectionMetadata {
  id: string; // `${uid}:${provider}`
  uid: string;
  provider: 'google' | 'youtube' | 'facebook' | 'instagram' | 'tiktok';
  status: 'CONNECTED' | 'NOT_CONFIGURED' | 'AUTHORIZATION_REQUIRED' | 'PERMISSION_REQUIRED' | 'APPROVAL_REQUIRED' | 'TOKEN_EXPIRED' | 'DISCONNECTED';
  accountId: string;
  accountName: string;
  grantedScopes: string[];
  encryptedToken?: EncryptedBlob;
  updatedAt: number;
  lastValidatedAt: number;
  expiresAt?: number;
}

export type TaskStatus = 'QUEUED' | 'RUNNING' | 'PAUSED' | 'COMPLETED' | 'FAILED' | 'CANCELLED';

export interface CloudTaskRecord {
  taskId: string;
  uid: string;
  kind: 'browser_navigate' | 'browser_action' | 'research' | 'connector_sync' | 'custom';
  status: TaskStatus;
  idempotencyKey?: string;
  payload: Record<string, unknown>;
  progress: number;
  attempts: number;
  maxAttempts: number;
  checkpoint?: Record<string, unknown>;
  result?: Record<string, unknown>;
  error?: string;
  createdAt: number;
  updatedAt: number;
}

export interface AuditEvent {
  eventId: string;
  uid: string;
  action: string;
  resource: string;
  outcome: 'allow' | 'deny' | 'error' | 'info';
  detail: string;
  ts: number;
}

export interface BackendStore {
  readonly mode: 'firestore' | 'memory';
  putDoc<T>(collection: string, docId: string, value: T): Promise<void>;
  getDoc<T>(collection: string, docId: string): Promise<T | null>;
  deleteDoc(collection: string, docId: string): Promise<void>;
  listDocsByOwner<T extends { uid: string }>(collection: string, uid: string, limit?: number): Promise<T[]>;
  findOneByField<T>(collection: string, field: string, value: string): Promise<T | null>;
  deleteAllUserData(uid: string): Promise<number>;
}

/** Deterministic in-memory store for local tests and offline dev mode. */
export class InMemoryStore implements BackendStore {
  readonly mode = 'memory' as const;
  private collections: Map<string, Map<string, unknown>> = new Map();

  private col(name: string): Map<string, unknown> {
    let c = this.collections.get(name);
    if (!c) {
      c = new Map();
      this.collections.set(name, c);
    }
    return c;
  }

  async putDoc<T>(collection: string, docId: string, value: T): Promise<void> {
    this.col(collection).set(docId, structuredClone(value));
  }

  async getDoc<T>(collection: string, docId: string): Promise<T | null> {
    const v = this.col(collection).get(docId);
    return v === undefined ? null : (structuredClone(v) as T);
  }

  async deleteDoc(collection: string, docId: string): Promise<void> {
    this.col(collection).delete(docId);
  }

  async listDocsByOwner<T extends { uid: string }>(collection: string, uid: string, limit = 50): Promise<T[]> {
    const out: T[] = [];
    for (const v of this.col(collection).values()) {
      const rec = v as T;
      if (rec && rec.uid === uid) out.push(structuredClone(rec));
      if (out.length >= limit) break;
    }
    return out;
  }

  async findOneByField<T>(collection: string, field: string, value: string): Promise<T | null> {
    for (const v of this.col(collection).values()) {
      const rec = v as Record<string, unknown>;
      if (rec && rec[field] === value) return structuredClone(v) as T;
    }
    return null;
  }

  async deleteAllUserData(uid: string): Promise<number> {
    let count = 0;
    for (const name of ['users', 'sessions', 'connections', 'tasks', 'audit_events']) {
      const c = this.col(name);
      for (const [k, v] of Array.from(c.entries())) {
        const rec = v as Record<string, unknown>;
        if (rec && rec.uid === uid) {
          c.delete(k);
          count++;
        }
      }
    }
    return count;
  }
}

const ALLOWED_QUERY_FIELDS = new Set([
  'uid',
  'accessTokenHash',
  'refreshTokenHash',
  'refreshFamilyId',
  'provider',
  'idempotencyKey',
  'email',
]);

/**
 * Production Google Cloud Firestore REST v1 client using Application Default Credentials.
 * NOTE: Server SDK / REST calls use IAM credentials and bypass Firestore Security Rules,
 * so every backend route strictly validates session ownership before reading/writing.
 */
export class FirestoreRestStore implements BackendStore {
  readonly mode = 'firestore' as const;
  private baseUrl: string;
  private tokenFn: () => Promise<string>;
  private fetchFn: typeof fetch;

  constructor(
    projectId: string,
    databaseId = '(default)',
    tokenFn: () => Promise<string> = getGcpMetadataToken,
    fetchFn: typeof fetch = fetch,
  ) {
    if (!projectId) throw new Error('GCP_PROJECT_ID required for FirestoreRestStore');
    this.baseUrl = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/${encodeURIComponent(databaseId)}/documents`;
    this.tokenFn = tokenFn;
    this.fetchFn = fetchFn;
  }

  private async headers(): Promise<Record<string, string>> {
    return {
      Authorization: `Bearer ${await this.tokenFn()}`,
      'Content-Type': 'application/json',
    };
  }

  private buildIndexedFields<T>(value: T): Record<string, { stringValue: string } | { integerValue: string }> {
    const rec = (value && typeof value === 'object' ? value : {}) as Record<string, unknown>;
    const fields: Record<string, { stringValue: string } | { integerValue: string }> = {
      uid: { stringValue: String(rec.uid || '') },
      jsonPayload: { stringValue: JSON.stringify(value) },
      updatedAtMs: { integerValue: String(Date.now()) },
    };
    for (const key of ALLOWED_QUERY_FIELDS) {
      if (key === 'uid') continue;
      const v = rec[key];
      if (typeof v === 'string' && v.length > 0) {
        fields[key] = { stringValue: v };
      }
    }
    return fields;
  }

  async putDoc<T>(collection: string, docId: string, value: T): Promise<void> {
    const res = await this.fetchFn(
      `${this.baseUrl}/${encodeURIComponent(collection)}/${encodeURIComponent(docId)}`,
      {
        method: 'PATCH',
        headers: await this.headers(),
        body: JSON.stringify({ fields: this.buildIndexedFields(value) }),
      },
    );
    if (!res.ok) throw new Error(`Firestore putDoc failed (HTTP ${res.status})`);
  }

  async getDoc<T>(collection: string, docId: string): Promise<T | null> {
    const res = await this.fetchFn(
      `${this.baseUrl}/${encodeURIComponent(collection)}/${encodeURIComponent(docId)}`,
      { headers: await this.headers() },
    );
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`Firestore getDoc failed (HTTP ${res.status})`);
    const body = (await res.json()) as { fields?: { jsonPayload?: { stringValue?: string } } };
    const raw = body.fields?.jsonPayload?.stringValue;
    return raw ? (JSON.parse(raw) as T) : null;
  }

  async deleteDoc(collection: string, docId: string): Promise<void> {
    const res = await this.fetchFn(
      `${this.baseUrl}/${encodeURIComponent(collection)}/${encodeURIComponent(docId)}`,
      { method: 'DELETE', headers: await this.headers() },
    );
    if (!res.ok && res.status !== 404) throw new Error(`Firestore deleteDoc failed (HTTP ${res.status})`);
  }

  private async runEqualQuery<T>(collection: string, field: string, value: string, limit: number): Promise<T[]> {
    const res = await this.fetchFn(`${this.baseUrl}:runQuery`, {
      method: 'POST',
      headers: await this.headers(),
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId: collection }],
          where: {
            fieldFilter: {
              field: { fieldPath: field },
              op: 'EQUAL',
              value: { stringValue: value },
            },
          },
          limit,
        },
      }),
    });
    if (!res.ok) throw new Error(`Firestore structured query failed (HTTP ${res.status})`);
    const rows = (await res.json()) as Array<{ document?: { fields?: { jsonPayload?: { stringValue?: string } } } }>;
    const out: T[] = [];
    for (const r of rows) {
      const raw = r.document?.fields?.jsonPayload?.stringValue;
      if (raw) out.push(JSON.parse(raw) as T);
    }
    return out;
  }

  async listDocsByOwner<T extends { uid: string }>(collection: string, uid: string, limit = 50): Promise<T[]> {
    if (!uid) return [];
    const safeLimit = Math.max(1, Math.min(limit, 500));
    const rows = await this.runEqualQuery<T>(collection, 'uid', uid, safeLimit);
    return rows.filter((item) => item && item.uid === uid);
  }

  async findOneByField<T>(collection: string, field: string, value: string): Promise<T | null> {
    if (!ALLOWED_QUERY_FIELDS.has(field)) {
      throw new Error(`Disallowed Firestore query field: ${field}`);
    }
    if (!value) return null;
    const rows = await this.runEqualQuery<T>(collection, field, value, 1);
    return rows.length > 0 ? rows[0] : null;
  }

  async deleteAllUserData(uid: string): Promise<number> {
    let deleted = 0;
    const batchSize = 100;
    for (const col of ['sessions', 'connections', 'tasks', 'audit_events']) {
      for (let page = 0; page < 20; page++) {
        const items = await this.listDocsByOwner<{
          uid: string;
          sessionId?: string;
          id?: string;
          taskId?: string;
          eventId?: string;
        }>(col, uid, batchSize);
        if (items.length === 0) break;
        let removedInPass = 0;
        for (const item of items) {
          const id = item.sessionId || item.id || item.taskId || item.eventId;
          if (id) {
            await this.deleteDoc(col, id);
            deleted++;
            removedInPass++;
          }
        }
        if (removedInPass === 0 || items.length < batchSize) break;
      }
    }
    await this.deleteDoc('users', uid);
    return deleted + 1;
  }
}

/** Persistent local JSON-file store for free card-free personal hosting (Render Free, Termux, VPS). */
export class JsonFileStore extends InMemoryStore {
  private filePath: string;

  constructor(filePath: string) {
    super();
    this.filePath = path.resolve(filePath);
    this.loadFromDisk();
  }

  private loadFromDisk(): void {
    try {
      if (!fs.existsSync(this.filePath)) return;
      const raw = JSON.parse(fs.readFileSync(this.filePath, 'utf8')) as Record<string, Array<[string, unknown]>>;
      if (!raw || typeof raw !== 'object') return;
      for (const [colName, entries] of Object.entries(raw)) {
        if (!Array.isArray(entries)) continue;
        for (const [k, v] of entries) {
          void super.putDoc(colName, String(k), v);
        }
      }
    } catch {
      // Start fresh if store file is missing or corrupt
    }
  }

  private persistToDisk(): void {
    try {
      const dir = path.dirname(this.filePath);
      fs.mkdirSync(dir, { recursive: true });
      const snapshot = (this as unknown as { collections: Map<string, Map<string, unknown>> }).collections;
      const out: Record<string, Array<[string, unknown]>> = {};
      for (const [colName, map] of snapshot.entries()) {
        out[colName] = Array.from(map.entries());
      }
      const tmp = `${this.filePath}.tmp`;
      fs.writeFileSync(tmp, JSON.stringify(out), 'utf8');
      fs.renameSync(tmp, this.filePath);
    } catch {
      // Best-effort persistence (e.g. read-only serverless FS)
    }
  }

  override async putDoc<T>(collection: string, docId: string, value: T): Promise<void> {
    await super.putDoc(collection, docId, value);
    this.persistToDisk();
  }

  override async deleteDoc(collection: string, docId: string): Promise<void> {
    await super.deleteDoc(collection, docId);
    this.persistToDisk();
  }

  override async deleteAllUserData(uid: string): Promise<number> {
    const n = await super.deleteAllUserData(uid);
    this.persistToDisk();
    return n;
  }
}

export function createStore(cfg: AppConfig): BackendStore {
  if (cfg.gcpProjectId) {
    return new FirestoreRestStore(cfg.gcpProjectId, cfg.firestoreDatabaseId);
  }
  if (cfg.isProduction) {
    throw new Error('GCP_PROJECT_ID must be configured in production for Firestore.');
  }
  const storePath = (process.env.LOCAL_STORE_PATH || '').trim();
  if (storePath || cfg.nodeEnv === 'personal') {
    return new JsonFileStore(storePath || path.join(process.cwd(), '.aira-data', 'store.json'));
  }
  return new InMemoryStore();
}
