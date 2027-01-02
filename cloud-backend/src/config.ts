export interface AppConfig {
  nodeEnv: string;
  isProduction: boolean;
  port: number;
  publicBaseUrl: string;
  appRedirectScheme: string;
  oauthAllowedRedirectUris: string[];
  corsAllowedOrigins: string[];
  gcpProjectId: string;
  gcpLocation: string;
  firestoreDatabaseId: string;
  gcsBucketName: string;
  kmsKeyResource: string;
  cloudTasksQueuePath: string;
  dispatcherUrl: string;
  dispatcherServiceAccount: string;
  browserWorkerUrl: string;
  googleClientId: string;
  googleClientSecret: string;
  geminiApiKey: string;
  openRouterApiKey: string;
  metaAppId: string;
  metaAppSecret: string;
  tiktokClientKey: string;
  tiktokClientSecret: string;
  browserWorkerToken: string;
  localDevEncryptionKey: string;
  accessTokenTtlSec: number;
  refreshTokenTtlSec: number;
  exchangeTicketTtlSec: number;
  oauthStateTtlSec: number;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  const nodeEnv = (env.NODE_ENV || 'development').trim();
  const isProduction = nodeEnv === 'production';
  const publicBaseUrl = (env.PUBLIC_BASE_URL || '').trim().replace(/\/+$/, '');
  const corsRaw = (env.CORS_ALLOWED_ORIGINS || '').trim();
  const corsAllowedOrigins = corsRaw
    ? corsRaw.split(',').map((s) => s.trim()).filter(Boolean)
    : [];
  const redirectRaw = (env.OAUTH_ALLOWED_REDIRECT_URIS || '').trim();
  const oauthAllowedRedirectUris = redirectRaw
    ? redirectRaw.split(',').map((s) => s.trim()).filter(Boolean)
    : [];

  return {
    nodeEnv,
    isProduction,
    port: Number(env.PORT || 8080),
    publicBaseUrl,
    appRedirectScheme: (env.APP_REDIRECT_SCHEME || 'com.sara.assistant:/oauth2redirect').trim(),
    oauthAllowedRedirectUris,
    corsAllowedOrigins,
    gcpProjectId: (env.GCP_PROJECT_ID || '').trim(),
    gcpLocation: (env.GCP_LOCATION || 'asia-south1').trim(),
    firestoreDatabaseId: (env.FIRESTORE_DATABASE_ID || '(default)').trim(),
    gcsBucketName: (env.GCS_BUCKET_NAME || '').trim(),
    kmsKeyResource: (env.KMS_KEY_RESOURCE || '').trim(),
    cloudTasksQueuePath: (env.CLOUD_TASKS_QUEUE_PATH || '').trim(),
    dispatcherUrl: (env.DISPATCHER_URL || '').trim().replace(/\/+$/, ''),
    dispatcherServiceAccount: (env.DISPATCHER_SERVICE_ACCOUNT || '').trim(),
    browserWorkerUrl: (env.BROWSER_WORKER_URL || '').trim().replace(/\/+$/, ''),
    googleClientId: (env.GOOGLE_OAUTH_CLIENT_ID || '').trim(),
    googleClientSecret: (env.GOOGLE_OAUTH_CLIENT_SECRET || '').trim(),
    geminiApiKey: (env.GEMINI_API_KEY || '').trim(),
    openRouterApiKey: (env.OPENROUTER_API_KEY || '').trim(),
    metaAppId: (env.META_APP_ID || '').trim(),
    metaAppSecret: (env.META_APP_SECRET || '').trim(),
    tiktokClientKey: (env.TIKTOK_CLIENT_KEY || '').trim(),
    tiktokClientSecret: (env.TIKTOK_CLIENT_SECRET || '').trim(),
    browserWorkerToken: (env.BROWSER_WORKER_TOKEN || '').trim(),
    localDevEncryptionKey: (env.LOCAL_DEV_ENCRYPTION_KEY || '').trim(),
    accessTokenTtlSec: 15 * 60, // 15 minutes
    refreshTokenTtlSec: 30 * 24 * 3600, // 30 days
    exchangeTicketTtlSec: 2 * 60, // 2 minutes, single-use
    oauthStateTtlSec: 10 * 60, // 10 minutes
  };
}

export function isValidPublicHttpsUrl(raw: string): boolean {
  if (!raw || !raw.startsWith('https://')) return false;
  try {
    const u = new URL(raw);
    if (u.protocol !== 'https:' || !u.hostname) return false;
    const h = u.hostname.toLowerCase();
    if (h === 'localhost' || h === '127.0.0.1' || h === '::1' || h.endsWith('.local')) return false;
    return true;
  } catch {
    return false;
  }
}

export function buildGoogleCallbackUri(cfg: AppConfig): string {
  if (!isValidPublicHttpsUrl(cfg.publicBaseUrl)) return '';
  return `${cfg.publicBaseUrl}/v1/oauth/google/callback`;
}

export function buildMetaCallbackUri(cfg: AppConfig): string {
  if (!isValidPublicHttpsUrl(cfg.publicBaseUrl)) return '';
  return `${cfg.publicBaseUrl}/v1/oauth/meta/callback`;
}

export function buildTiktokCallbackUri(cfg: AppConfig): string {
  if (!isValidPublicHttpsUrl(cfg.publicBaseUrl)) return '';
  return `${cfg.publicBaseUrl}/v1/oauth/tiktok/callback`;
}

export function missingProductionConfig(cfg: AppConfig): string[] {
  const missing: string[] = [];
  if (!cfg.gcpProjectId) missing.push('GCP_PROJECT_ID');
  if (!cfg.kmsKeyResource) missing.push('KMS_KEY_RESOURCE');
  if (!isValidPublicHttpsUrl(cfg.publicBaseUrl)) missing.push('PUBLIC_BASE_URL (valid public https)');
  if (!cfg.googleClientId) missing.push('GOOGLE_OAUTH_CLIENT_ID');
  if (!cfg.googleClientSecret) missing.push('GOOGLE_OAUTH_CLIENT_SECRET');
  if (!cfg.dispatcherUrl || !isValidPublicHttpsUrl(cfg.dispatcherUrl)) missing.push('DISPATCHER_URL (https)');
  if (!cfg.dispatcherServiceAccount) missing.push('DISPATCHER_SERVICE_ACCOUNT');
  return missing;
}
