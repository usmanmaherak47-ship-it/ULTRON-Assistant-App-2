import type { AppConfig } from './config.ts';
import { getGcpMetadataToken } from './crypto.ts';
import { sanitizeObjectPath } from './security.ts';

/** Confined Google Cloud Storage helper — all user files live strictly under users/<uid>/. */
export class CloudStorageClient {
  private bucket: string;
  private tokenFn: () => Promise<string>;

  constructor(cfg: AppConfig, tokenFn: () => Promise<string> = getGcpMetadataToken) {
    this.bucket = cfg.gcsBucketName;
    this.tokenFn = tokenFn;
  }

  isConfigured(): boolean {
    return Boolean(this.bucket);
  }

  /** Builds a strictly confined object key; returns null on traversal or invalid names. */
  buildUserObjectPath(uid: string, fileName: string): string | null {
    return sanitizeObjectPath(uid, fileName);
  }

  async uploadBuffer(uid: string, fileName: string, contentType: string, buf: Buffer): Promise<{ ok: boolean; objectPath?: string; error?: string }> {
    if (!this.bucket) return { ok: false, error: 'GCS_BUCKET_NAME NOT_CONFIGURED.' };
    if (buf.length > 10 * 1024 * 1024) return { ok: false, error: 'File exceeds 10 MB upload limit.' };
    const objectPath = this.buildUserObjectPath(uid, fileName);
    if (!objectPath) return { ok: false, error: 'Invalid object path.' };
    const tok = await this.tokenFn();
    const res = await fetch(
      `https://storage.googleapis.com/upload/storage/v1/b/${encodeURIComponent(this.bucket)}/o?uploadType=media&name=${encodeURIComponent(objectPath)}`,
      {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': contentType },
        body: new Uint8Array(buf),
      },
    );
    if (!res.ok) return { ok: false, error: `GCS upload HTTP ${res.status}` };
    return { ok: true, objectPath };
  }
}
