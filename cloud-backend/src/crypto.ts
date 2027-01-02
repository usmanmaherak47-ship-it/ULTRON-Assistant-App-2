import crypto from 'node:crypto';
import type { AppConfig } from './config.ts';

export interface EncryptedBlob {
  alg: 'AES-256-GCM+KMS' | 'AES-256-GCM+LOCAL_DEV';
  wrappedDekB64: string;
  ivB64: string;
  tagB64: string;
  ciphertextB64: string;
  aadContext: string;
  keyRef: string;
  encryptedAt: number;
}

export interface TokenVaultCrypto {
  readonly mode: 'gcp_kms' | 'local_dev';
  encryptJson(payload: Record<string, unknown>, aadContext: string): Promise<EncryptedBlob>;
  decryptJson(blob: EncryptedBlob, expectedAadContext: string): Promise<Record<string, unknown>>;
}

/** Build strict authenticated context binding encrypted OAuth tokens to user + provider + account. */
export function buildTokenAad(uid: string, provider: string, accountId: string): string {
  return `aira-token-v1|uid=${uid}|provider=${provider}|account=${accountId || 'primary'}`;
}

/** Fetches an OAuth2 access token from the GCP metadata server (Application Default Credentials). */
export async function getGcpMetadataToken(): Promise<string> {
  const res = await fetch(
    'http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token',
    { headers: { 'Metadata-Flavor': 'Google' } },
  );
  if (!res.ok) throw new Error(`GCP metadata token HTTP ${res.status}`);
  const data = (await res.json()) as { access_token?: string };
  if (!data.access_token) throw new Error('GCP metadata server returned empty token');
  return data.access_token;
}

/** Fetches a Google-signed OIDC ID token from the metadata server for Cloud Run service-to-service IAM. */
export async function getGcpIdentityToken(audience: string): Promise<string> {
  if (!audience || !audience.startsWith('https://')) {
    throw new Error('Valid HTTPS audience is required for GCP identity token');
  }
  const url = `http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity?audience=${encodeURIComponent(audience)}&format=full`;
  const res = await fetch(url, { headers: { 'Metadata-Flavor': 'Google' } });
  if (!res.ok) throw new Error(`GCP identity token HTTP ${res.status}`);
  const tok = (await res.text()).trim();
  if (!tok) throw new Error('GCP metadata server returned empty identity token');
  return tok;
}

/** Fetches a Google-signed OIDC ID token from the metadata server for Cloud Run service-to-service IAM. */
export async function getGcpIdentityToken(audience: string): Promise<string> {
  if (!audience || !audience.startsWith('https://')) {
    throw new Error('Valid HTTPS audience is required for GCP identity token');
  }
  const url = `http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity?audience=${encodeURIComponent(audience)}&format=full`;
  const res = await fetch(url, { headers: { 'Metadata-Flavor': 'Google' } });
  if (!res.ok) throw new Error(`GCP identity token HTTP ${res.status}`);
  const tok = (await res.text()).trim();
  if (!tok) throw new Error('GCP metadata server returned empty identity token');
  return tok;
}

/** Production Envelope Encryption backed by Google Cloud KMS REST API (no plaintext refresh tokens in Firestore). */
export class KmsEnvelopeCrypto implements TokenVaultCrypto {
  readonly mode = 'gcp_kms' as const;
  private keyResource: string;
  private tokenFn: () => Promise<string>;

  constructor(keyResource: string, tokenFn: () => Promise<string> = getGcpMetadataToken) {
    if (!keyResource) throw new Error('KMS_KEY_RESOURCE is required for KmsEnvelopeCrypto');
    this.keyResource = keyResource;
    this.tokenFn = tokenFn;
  }

  async encryptJson(payload: Record<string, unknown>, aadContext: string): Promise<EncryptedBlob> {
    const dek = crypto.randomBytes(32);
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', dek, iv);
    cipher.setAAD(Buffer.from(aadContext, 'utf8'));
    const plaintext = Buffer.from(JSON.stringify(payload), 'utf8');
    const ciphertext = Buffer.concat([cipher.update(plaintext), cipher.final()]);
    const tag = cipher.getAuthTag();

    const gcpTok = await this.tokenFn();
    const res = await fetch(`https://cloudkms.googleapis.com/v1/${this.keyResource}:encrypt`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${gcpTok}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        plaintext: dek.toString('base64'),
        additionalAuthenticatedData: Buffer.from(aadContext, 'utf8').toString('base64'),
      }),
    });
    if (!res.ok) throw new Error(`Cloud KMS encrypt failed (HTTP ${res.status})`);
    const body = (await res.json()) as { ciphertext?: string };
    if (!body.ciphertext) throw new Error('Cloud KMS returned empty ciphertext');
    dek.fill(0);

    return {
      alg: 'AES-256-GCM+KMS',
      wrappedDekB64: body.ciphertext,
      ivB64: iv.toString('base64'),
      tagB64: tag.toString('base64'),
      ciphertextB64: ciphertext.toString('base64'),
      aadContext,
      keyRef: this.keyResource,
      encryptedAt: Date.now(),
    };
  }

  async decryptJson(blob: EncryptedBlob, expectedAadContext: string): Promise<Record<string, unknown>> {
    if (blob.aadContext !== expectedAadContext) {
      throw new Error('Encrypted token context mismatch (possible cross-user tampering)');
    }
    const gcpTok = await this.tokenFn();
    const res = await fetch(`https://cloudkms.googleapis.com/v1/${this.keyResource}:decrypt`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${gcpTok}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        ciphertext: blob.wrappedDekB64,
        additionalAuthenticatedData: Buffer.from(expectedAadContext, 'utf8').toString('base64'),
      }),
    });
    if (!res.ok) throw new Error(`Cloud KMS decrypt failed (HTTP ${res.status})`);
    const body = (await res.json()) as { plaintext?: string };
    if (!body.plaintext) throw new Error('Cloud KMS returned empty plaintext');

    const dek = Buffer.from(body.plaintext, 'base64');
    try {
      const decipher = crypto.createDecipheriv('aes-256-gcm', dek, Buffer.from(blob.ivB64, 'base64'));
      decipher.setAAD(Buffer.from(expectedAadContext, 'utf8'));
      decipher.setAuthTag(Buffer.from(blob.tagB64, 'base64'));
      const plain = Buffer.concat([
        decipher.update(Buffer.from(blob.ciphertextB64, 'base64')),
        decipher.final(),
      ]);
      return JSON.parse(plain.toString('utf8')) as Record<string, unknown>;
    } finally {
      dek.fill(0);
    }
  }
}

/** Local dev & unit-test envelope encryption using in-memory AES-256 master key (never used in production). */
export class LocalDevEnvelopeCrypto implements TokenVaultCrypto {
  readonly mode = 'local_dev' as const;
  private masterKey: Buffer;

  constructor(hexOrRawKey?: string) {
    if (hexOrRawKey && hexOrRawKey.length >= 32) {
      this.masterKey = crypto.createHash('sha256').update(hexOrRawKey, 'utf8').digest();
    } else {
      this.masterKey = crypto.randomBytes(32);
    }
  }

  async encryptJson(payload: Record<string, unknown>, aadContext: string): Promise<EncryptedBlob> {
    const dek = crypto.randomBytes(32);
    const wrapIv = crypto.randomBytes(12);
    const wrap = crypto.createCipheriv('aes-256-gcm', this.masterKey, wrapIv);
    wrap.setAAD(Buffer.from(aadContext, 'utf8'));
    const wrappedCt = Buffer.concat([wrap.update(dek), wrap.final()]);
    const wrapTag = wrap.getAuthTag();
    const wrappedDekB64 = Buffer.concat([wrapIv, wrapTag, wrappedCt]).toString('base64');

    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', dek, iv);
    cipher.setAAD(Buffer.from(aadContext, 'utf8'));
    const ciphertext = Buffer.concat([cipher.update(Buffer.from(JSON.stringify(payload), 'utf8')), cipher.final()]);
    const tag = cipher.getAuthTag();
    dek.fill(0);

    return {
      alg: 'AES-256-GCM+LOCAL_DEV',
      wrappedDekB64,
      ivB64: iv.toString('base64'),
      tagB64: tag.toString('base64'),
      ciphertextB64: ciphertext.toString('base64'),
      aadContext,
      keyRef: 'local-dev-memory-key',
      encryptedAt: Date.now(),
    };
  }

  async decryptJson(blob: EncryptedBlob, expectedAadContext: string): Promise<Record<string, unknown>> {
    if (blob.aadContext !== expectedAadContext) {
      throw new Error('Encrypted token context mismatch');
    }
    const packed = Buffer.from(blob.wrappedDekB64, 'base64');
    const wrapIv = packed.subarray(0, 12);
    const wrapTag = packed.subarray(12, 28);
    const wrappedCt = packed.subarray(28);
    const unwrap = crypto.createDecipheriv('aes-256-gcm', this.masterKey, wrapIv);
    unwrap.setAAD(Buffer.from(expectedAadContext, 'utf8'));
    unwrap.setAuthTag(wrapTag);
    const dek = Buffer.concat([unwrap.update(wrappedCt), unwrap.final()]);

    try {
      const decipher = crypto.createDecipheriv('aes-256-gcm', dek, Buffer.from(blob.ivB64, 'base64'));
      decipher.setAAD(Buffer.from(expectedAadContext, 'utf8'));
      decipher.setAuthTag(Buffer.from(blob.tagB64, 'base64'));
      const plain = Buffer.concat([
        decipher.update(Buffer.from(blob.ciphertextB64, 'base64')),
        decipher.final(),
      ]);
      return JSON.parse(plain.toString('utf8')) as Record<string, unknown>;
    } finally {
      dek.fill(0);
    }
  }
}

export function createTokenCrypto(cfg: AppConfig): TokenVaultCrypto {
  if (cfg.kmsKeyResource) {
    return new KmsEnvelopeCrypto(cfg.kmsKeyResource);
  }
  if (cfg.isProduction) {
    throw new Error('KMS_KEY_RESOURCE must be configured in production to encrypt OAuth tokens.');
  }
  return new LocalDevEnvelopeCrypto(cfg.localDevEncryptionKey || undefined);
}
