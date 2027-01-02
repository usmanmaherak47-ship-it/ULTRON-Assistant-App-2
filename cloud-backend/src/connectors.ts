import type { AppConfig } from './config.ts';

export interface ScopeCapability {
  id: string;
  provider: 'google' | 'youtube' | 'facebook' | 'instagram' | 'tiktok';
  label: string;
  requiredScopes: string[];
  approvalRequired: boolean;
  sensitiveOrRestricted: boolean;
  notes: string;
}

/** Centralized Google & Social Scope Registry — never requests broad scopes at first login. */
export const GOOGLE_SCOPE_REGISTRY: ScopeCapability[] = [
  {
    id: 'google_identity',
    provider: 'google',
    label: 'Google Sign-In Identity',
    requiredScopes: ['openid', 'email', 'profile'],
    approvalRequired: false,
    sensitiveOrRestricted: false,
    notes: 'Used at first login only. Separate from Drive, Gmail, Calendar, or YouTube access.',
  },
  {
    id: 'google_drive_read',
    provider: 'google',
    label: 'Google Drive Metadata Search',
    requiredScopes: ['https://www.googleapis.com/auth/drive.metadata.readonly'],
    approvalRequired: false,
    sensitiveOrRestricted: true,
    notes: 'Read-only metadata scope; requested incrementally only when enabled.',
  },
  {
    id: 'google_calendar_read',
    provider: 'google',
    label: 'Google Calendar Read',
    requiredScopes: ['https://www.googleapis.com/auth/calendar.readonly'],
    approvalRequired: false,
    sensitiveOrRestricted: true,
    notes: 'Read-only upcoming events lookup; requested incrementally.',
  },
  {
    id: 'gmail_read',
    provider: 'google',
    label: 'Gmail Read-Only',
    requiredScopes: ['https://www.googleapis.com/auth/gmail.readonly'],
    approvalRequired: false,
    sensitiveOrRestricted: true,
    notes: 'Restricted Google scope — requires OAuth verification before public multi-user production.',
  },
  {
    id: 'gmail_compose_send',
    provider: 'google',
    label: 'Gmail Draft & Send',
    requiredScopes: ['https://www.googleapis.com/auth/gmail.compose'],
    approvalRequired: true,
    sensitiveOrRestricted: true,
    notes: 'Always requires explicit Sentinel approval before sending email.',
  },
  {
    id: 'youtube_read',
    provider: 'youtube',
    label: 'YouTube Channel & Videos Read',
    requiredScopes: ['https://www.googleapis.com/auth/youtube.readonly'],
    approvalRequired: false,
    sensitiveOrRestricted: false,
    notes: 'Channel profile, statistics, and video listing.',
  },
  {
    id: 'youtube_analytics',
    provider: 'youtube',
    label: 'YouTube Analytics Read',
    requiredScopes: ['https://www.googleapis.com/auth/yt-analytics.readonly'],
    approvalRequired: false,
    sensitiveOrRestricted: false,
    notes: 'Official analytics typically carry a 48–72 hour reporting delay.',
  },
  {
    id: 'youtube_upload',
    provider: 'youtube',
    label: 'YouTube Video Upload',
    requiredScopes: ['https://www.googleapis.com/auth/youtube.upload'],
    approvalRequired: true,
    sensitiveOrRestricted: true,
    notes: 'Always requires explicit Sentinel approval before uploading.',
  },
];

export const SOCIAL_SCOPE_REGISTRY: ScopeCapability[] = [
  {
    id: 'facebook_pages',
    provider: 'facebook',
    label: 'Facebook Pages (Meta Graph v21.0)',
    requiredScopes: ['pages_show_list', 'pages_read_engagement', 'pages_manage_posts'],
    approvalRequired: true,
    sensitiveOrRestricted: true,
    notes: 'Requires Meta App + App Review for production users. Publishing requires Sentinel approval.',
  },
  {
    id: 'instagram_pro',
    provider: 'instagram',
    label: 'Instagram Professional / Creator',
    requiredScopes: ['instagram_business_basic', 'instagram_business_content_publishing', 'instagram_business_manage_comments'],
    approvalRequired: true,
    sensitiveOrRestricted: true,
    notes: 'Personal accounts unsupported. Requires Meta App Review for publishing.',
  },
  {
    id: 'tiktok_posting',
    provider: 'tiktok',
    label: 'TikTok Content Posting API v2',
    requiredScopes: ['user.info.basic', 'video.upload', 'video.publish'],
    approvalRequired: true,
    sensitiveOrRestricted: true,
    notes: 'Unaudited apps are restricted by TikTok to private SELF_ONLY posts. Draft upload supported.',
  },
];

export function resolveScopesForFeatures(features: string[]): string[] {
  const scopes = new Set<string>(['openid', 'email', 'profile']);
  for (const f of features) {
    const cap = GOOGLE_SCOPE_REGISTRY.find((c) => c.id === f);
    if (cap) {
      for (const s of cap.requiredScopes) scopes.add(s);
    }
  }
  return Array.from(scopes);
}

export interface ConnectorStatusView {
  provider: string;
  status: string;
  configured: boolean;
  approvalRequired: boolean;
  capabilities: Array<{ id: string; label: string; approvalRequired: boolean; notes: string }>;
  note: string;
}

export function listProviderStatuses(cfg: AppConfig, connectedProviders: Set<string>): ConnectorStatusView[] {
  const googleConfigured = Boolean(cfg.googleClientId && cfg.googleClientSecret);
  const metaConfigured = Boolean(cfg.metaAppId && cfg.metaAppSecret);
  const tiktokConfigured = Boolean(cfg.tiktokClientKey && cfg.tiktokClientSecret);

  return [
    {
      provider: 'google',
      status: !googleConfigured ? 'NOT_CONFIGURED' : connectedProviders.has('google') ? 'CONNECTED' : 'AUTHORIZATION_REQUIRED',
      configured: googleConfigured,
      approvalRequired: false,
      capabilities: GOOGLE_SCOPE_REGISTRY.filter((c) => c.provider === 'google').map((c) => ({
        id: c.id, label: c.label, approvalRequired: c.approvalRequired, notes: c.notes,
      })),
      note: googleConfigured ? 'Google OAuth Web client configured on server.' : 'Add GOOGLE_OAUTH_CLIENT_ID and Secret Manager GOOGLE_OAUTH_CLIENT_SECRET.',
    },
    {
      provider: 'youtube',
      status: !googleConfigured ? 'NOT_CONFIGURED' : connectedProviders.has('youtube') ? 'CONNECTED' : 'AUTHORIZATION_REQUIRED',
      configured: googleConfigured,
      approvalRequired: false,
      capabilities: GOOGLE_SCOPE_REGISTRY.filter((c) => c.provider === 'youtube').map((c) => ({
        id: c.id, label: c.label, approvalRequired: c.approvalRequired, notes: c.notes,
      })),
      note: 'Uses incremental YouTube OAuth scopes on top of Google identity.',
    },
    {
      provider: 'facebook',
      status: !metaConfigured ? 'NOT_CONFIGURED' : connectedProviders.has('facebook') ? 'CONNECTED' : 'APPROVAL_REQUIRED',
      configured: metaConfigured,
      approvalRequired: true,
      capabilities: SOCIAL_SCOPE_REGISTRY.filter((c) => c.provider === 'facebook').map((c) => ({
        id: c.id, label: c.label, approvalRequired: c.approvalRequired, notes: c.notes,
      })),
      note: metaConfigured ? 'Meta credentials set; App Review required for live publishing.' : 'Set META_APP_ID and Secret Manager META_APP_SECRET.',
    },
    {
      provider: 'instagram',
      status: !metaConfigured ? 'NOT_CONFIGURED' : connectedProviders.has('instagram') ? 'CONNECTED' : 'APPROVAL_REQUIRED',
      configured: metaConfigured,
      approvalRequired: true,
      capabilities: SOCIAL_SCOPE_REGISTRY.filter((c) => c.provider === 'instagram').map((c) => ({
        id: c.id, label: c.label, approvalRequired: c.approvalRequired, notes: c.notes,
      })),
      note: 'Instagram Professional/Creator only; Meta App Review required for publishing.',
    },
    {
      provider: 'tiktok',
      status: !tiktokConfigured ? 'NOT_CONFIGURED' : connectedProviders.has('tiktok') ? 'CONNECTED' : 'APPROVAL_REQUIRED',
      configured: tiktokConfigured,
      approvalRequired: true,
      capabilities: SOCIAL_SCOPE_REGISTRY.filter((c) => c.provider === 'tiktok').map((c) => ({
        id: c.id, label: c.label, approvalRequired: c.approvalRequired, notes: c.notes,
      })),
      note: tiktokConfigured ? 'TikTok credentials set; unaudited posts remain SELF_ONLY.' : 'Set TIKTOK_CLIENT_KEY and Secret Manager TIKTOK_CLIENT_SECRET.',
    },
  ];
}

/** Validates that a social publishing action carries an explicit owner Sentinel approval flag. */
export function enforcePublishApproval(approvalGranted: boolean, provider: string): { ok: boolean; error?: string } {
  if (!approvalGranted) {
    return { ok: false, error: `Publishing to ${provider} requires explicit owner Sentinel approval.` };
  }
  return { ok: true };
}
