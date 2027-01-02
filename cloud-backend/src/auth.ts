import { buildGoogleCallbackUri, buildMetaCallbackUri, buildTiktokCallbackUri, type AppConfig } from './config.ts';
import { buildTokenAad, type TokenVaultCrypto } from './crypto.ts';
import { hashToken, isSafeRedirectUri, isValidCodeChallenge, isValidCodeVerifier, pkceS256, randomToken, safeEqual, safeLog } from './security.ts';
import type { BackendStore, ConnectionMetadata, MobileExchangeTicket, OAuthPurpose, OAuthStateRecord, SessionRecord, UserProfile } from './store.ts';

export interface OAuthProviderExchange {
  exchangeCode(code: string, redirectUri: string, clientId: string, clientSecret: string): Promise<{
    accessToken: string;
    refreshToken?: string;
    idToken?: string;
    scope: string;
    expiresIn: number;
  }>;
  verifyIdToken(idToken: string, expectedAudience: string, expectedNonce: string): Promise<{
    sub: string;
    email: string;
    name: string;
    picture?: string;
  }>;
  revokeToken?(token: string): Promise<void>;
}

/** Real Google OAuth 2.0 + OIDC token exchange & tokeninfo verification. */
export const liveGoogleOAuthProvider: OAuthProviderExchange = {
  async exchangeCode(code, redirectUri, clientId, clientSecret) {
    const body = new URLSearchParams({
      code,
      client_id: clientId,
      client_secret: clientSecret,
      redirect_uri: redirectUri,
      grant_type: 'authorization_code',
    });
    const res = await fetch('https://oauth2.googleapis.com/token', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body.toString(),
    });
    if (!res.ok) throw new Error(`Google token exchange failed (HTTP ${res.status})`);
    const j = (await res.json()) as {
      access_token?: string;
      refresh_token?: string;
      id_token?: string;
      scope?: string;
      expires_in?: number;
    };
    if (!j.access_token) throw new Error('Google token response missing access_token');
    return {
      accessToken: j.access_token,
      refreshToken: j.refresh_token,
      idToken: j.id_token,
      scope: j.scope || 'openid email profile',
      expiresIn: Number(j.expires_in || 3600),
    };
  },

  async verifyIdToken(idToken, expectedAudience, expectedNonce) {
    const res = await fetch(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`);
    if (!res.ok) throw new Error(`ID token verification failed (HTTP ${res.status})`);
    const claims = (await res.json()) as {
      aud?: string;
      iss?: string;
      nonce?: string;
      sub?: string;
      email?: string;
      email_verified?: string;
      name?: string;
      picture?: string;
    };
    const validIss = claims.iss === 'https://accounts.google.com' || claims.iss === 'accounts.google.com';
    if (!validIss || claims.aud !== expectedAudience) {
      throw new Error('Invalid OIDC issuer or audience');
    }
    if (expectedNonce && !safeEqual(claims.nonce || '', expectedNonce)) {
      throw new Error('OIDC nonce validation failed');
    }
    if (claims.email_verified !== 'true' && claims.email_verified !== (true as unknown)) {
      throw new Error('Google account email is not verified');
    }
    if (!claims.sub || !claims.email) {
      throw new Error('OIDC token missing required sub/email claims');
    }
    return { sub: claims.sub, email: claims.email, name: claims.name || claims.email, picture: claims.picture };
  },

  async revokeToken(token) {
    try {
      await fetch(`https://oauth2.googleapis.com/revoke?token=${encodeURIComponent(token)}`, { method: 'POST' });
    } catch {
      // Best-effort revocation
    }
  },
};

export interface IssuedSessionTokens {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
  sessionId: string;
  user: UserProfile;
}

export class AuthService {
  private cfg: AppConfig;
  private store: BackendStore;
  private crypto: TokenVaultCrypto;
  private oauth: OAuthProviderExchange;
  private refreshLocks: Map<string, Promise<{ ok: true; session: IssuedSessionTokens } | { ok: false; status: number; error: string }>> = new Map();

  private fetchFn: typeof fetch;

  constructor(
    cfg: AppConfig,
    store: BackendStore,
    crypto: TokenVaultCrypto,
    oauth: OAuthProviderExchange = liveGoogleOAuthProvider,
    fetchFn: typeof fetch = fetch,
  ) {
    this.cfg = cfg;
    this.store = store;
    this.crypto = crypto;
    this.oauth = oauth;
    this.fetchFn = fetchFn;
  }

  /** Step 1: Start Google OAuth Authorization Code + OIDC flow (identity scopes only by default). */
  async startGoogleAuth(params: {
    codeChallenge: string;
    appRedirectUri?: string;
    purpose?: 'login' | 'connect_google' | 'connect_youtube';
    uid?: string;
    requestedScopes?: string[];
  }): Promise<{ ok: true; authUrl: string; state: string } | { ok: false; status: number; error: string }> {
    if (!this.cfg.googleClientId || !this.cfg.googleClientSecret) {
      return { ok: false, status: 503, error: 'Google OAuth Web client is NOT_CONFIGURED on server.' };
    }
    const callbackUri = buildGoogleCallbackUri(this.cfg);
    if (!callbackUri) {
      return { ok: false, status: 503, error: 'PUBLIC_BASE_URL is NOT_CONFIGURED on server.' };
    }
    if (!isValidCodeChallenge(params.codeChallenge)) {
      return { ok: false, status: 400, error: 'Valid PKCE S256 code_challenge (43-128 chars) is required.' };
    }
    const appRedirect = params.appRedirectUri || this.cfg.appRedirectScheme;
    if (!isSafeRedirectUri(appRedirect, this.cfg.appRedirectScheme, this.cfg.oauthAllowedRedirectUris)) {
      return { ok: false, status: 400, error: 'Invalid or disallowed app redirect URI.' };
    }
    const purpose = params.purpose || 'login';
    const scopes =
      purpose === 'login'
        ? ['openid', 'email', 'profile']
        : Array.from(new Set(['openid', 'email', 'profile', ...(params.requestedScopes || [])]));

    const state = randomToken(32);
    const nonce = randomToken(24);
    const rec: OAuthStateRecord = {
      stateHash: hashToken(state),
      purpose,
      uid: params.uid,
      nonce,
      codeChallenge: params.codeChallenge,
      appRedirectUri: appRedirect,
      requestedScopes: scopes,
      expiresAt: Date.now() + this.cfg.oauthStateTtlSec * 1000,
      used: false,
    };
    await this.store.putDoc('oauth_states', rec.stateHash, rec);

    const authUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
    authUrl.searchParams.set('client_id', this.cfg.googleClientId);
    authUrl.searchParams.set('redirect_uri', callbackUri);
    authUrl.searchParams.set('response_type', 'code');
    authUrl.searchParams.set('scope', scopes.join(' '));
    authUrl.searchParams.set('include_granted_scopes', 'true');
    authUrl.searchParams.set('access_type', 'offline');
    authUrl.searchParams.set('state', state);
    authUrl.searchParams.set('nonce', nonce);
    if (purpose === 'connect_google' || purpose === 'connect_youtube') {
      authUrl.searchParams.set('prompt', 'consent');
    }
    return { ok: true, authUrl: authUrl.toString(), state };
  }

  /** Step 2: Handle Google OAuth callback, verify state+nonce, encrypt refresh token in KMS, issue single-use ticket. */
  async handleGoogleCallback(code: string, state: string): Promise<
    { ok: true; redirectTo: string; ticket: string } | { ok: false; status: number; error: string }
  > {
    if (!code || !state) {
      return { ok: false, status: 400, error: 'Missing authorization code or state.' };
    }
    const stateHash = hashToken(state);
    const rec = await this.store.getDoc<OAuthStateRecord>('oauth_states', stateHash);
    if (!rec || rec.used || rec.expiresAt < Date.now()) {
      return { ok: false, status: 400, error: 'Invalid, expired, or reused OAuth state.' };
    }
    rec.used = true;
    await this.store.putDoc('oauth_states', stateHash, rec);

    const callbackUri = buildGoogleCallbackUri(this.cfg);
    if (!callbackUri) {
      return { ok: false, status: 503, error: 'PUBLIC_BASE_URL is NOT_CONFIGURED on server.' };
    }
    const tokens = await this.oauth.exchangeCode(code, callbackUri, this.cfg.googleClientId, this.cfg.googleClientSecret);
    if (!tokens.idToken) {
      return { ok: false, status: 400, error: 'Google response missing OIDC id_token.' };
    }
    const profile = await this.oauth.verifyIdToken(tokens.idToken, this.cfg.googleClientId, rec.nonce);
    const isConnect = rec.purpose === 'connect_google' || rec.purpose === 'connect_youtube';
    const uid = isConnect && rec.uid ? rec.uid : `usr_${hashToken(profile.sub).slice(0, 24)}`;

    const existingUser = await this.store.getDoc<UserProfile>('users', uid);
    const user: UserProfile = {
      uid,
      email: profile.email,
      name: profile.name,
      picture: profile.picture,
      createdAt: existingUser?.createdAt || Date.now(),
      updatedAt: Date.now(),
    };
    await this.store.putDoc('users', uid, user);

    // Encrypt Google token bundle via Cloud KMS with AAD bound to uid+provider+accountId.
    const aad = buildTokenAad(uid, 'google', profile.sub);
    const existingConn = await this.store.getDoc<ConnectionMetadata>('connections', `${uid}:google`);
    const prevScopes = existingConn?.grantedScopes || [];
    const mergedScopes = Array.from(new Set([...prevScopes, ...tokens.scope.split(/\s+/).filter(Boolean)]));

    let encryptedToken = existingConn?.encryptedToken;
    if (tokens.refreshToken) {
      encryptedToken = await this.crypto.encryptJson(
        { refreshToken: tokens.refreshToken, accessToken: tokens.accessToken, scope: mergedScopes.join(' ') },
        aad,
      );
    }

    const conn: ConnectionMetadata = {
      id: `${uid}:google`,
      uid,
      provider: 'google',
      status: 'CONNECTED',
      accountId: profile.sub,
      accountName: profile.email,
      grantedScopes: mergedScopes,
      encryptedToken,
      updatedAt: Date.now(),
      lastValidatedAt: Date.now(),
      expiresAt: Date.now() + tokens.expiresIn * 1000,
    };
    await this.store.putDoc('connections', conn.id, conn);

    // If connecting YouTube specifically (or YouTube scope granted), record YouTube connection status too.
    if (rec.purpose === 'connect_youtube' || mergedScopes.some((s) => s.includes('youtube'))) {
      const ytConn: ConnectionMetadata = {
        ...conn,
        id: `${uid}:youtube`,
        provider: 'youtube',
      };
      await this.store.putDoc('connections', ytConn.id, ytConn);
    }

    // For direct connector connect flows initiated by an authenticated user, redirect cleanly back to the app.
    if (rec.purpose === 'connect_youtube') {
      const sep = rec.appRedirectUri.includes('?') ? '&' : '?';
      const redirectTo = `${rec.appRedirectUri}${sep}connected=youtube&status=ok`;
      safeLog('INFO', 'oauth_callback_success', { uid, purpose: rec.purpose, scopeCount: mergedScopes.length });
      return { ok: true, redirectTo, ticket: '' };
    }

    // Single-use short-lived mobile handoff ticket (NEVER sends Google refresh token to Android!)
    const ticket = randomToken(32);
    const ticketRec: MobileExchangeTicket = {
      ticketHash: hashToken(ticket),
      uid,
      purpose: rec.purpose,
      codeChallenge: rec.codeChallenge,
      grantedScopes: mergedScopes,
      expiresAt: Date.now() + this.cfg.exchangeTicketTtlSec * 1000,
      used: false,
    };
    await this.store.putDoc('exchange_tickets', ticketRec.ticketHash, ticketRec);

    const sep = rec.appRedirectUri.includes('?') ? '&' : '?';
    const redirectTo = `${rec.appRedirectUri}${sep}ticket=${encodeURIComponent(ticket)}&purpose=${encodeURIComponent(rec.purpose)}`;
    safeLog('INFO', 'oauth_callback_success', { uid, purpose: rec.purpose, scopeCount: mergedScopes.length });
    return { ok: true, redirectTo, ticket };
  }

  /** Step 1 (Meta Graph v21.0): Start 1-tap Facebook or Instagram OAuth directly in the browser. */
  async startMetaAuth(params: {
    uid: string;
    provider: 'facebook' | 'instagram';
    appRedirectUri?: string;
  }): Promise<{ ok: true; authUrl: string; state: string } | { ok: false; status: number; error: string }> {
    if (!this.cfg.metaAppId || !this.cfg.metaAppSecret) {
      return {
        ok: false,
        status: 503,
        error: 'Meta OAuth is NOT_CONFIGURED on server (add META_APP_ID and META_APP_SECRET).',
      };
    }
    const callbackUri = buildMetaCallbackUri(this.cfg);
    if (!callbackUri) {
      return { ok: false, status: 503, error: 'PUBLIC_BASE_URL is NOT_CONFIGURED on server.' };
    }
    const appRedirect = params.appRedirectUri || this.cfg.appRedirectScheme;
    if (!isSafeRedirectUri(appRedirect, this.cfg.appRedirectScheme, this.cfg.oauthAllowedRedirectUris)) {
      return { ok: false, status: 400, error: 'Invalid or disallowed app redirect URI.' };
    }
    const scopes = params.provider === 'instagram'
      ? ['public_profile', 'instagram_business_basic', 'instagram_business_content_publishing', 'instagram_business_manage_comments']
      : ['public_profile', 'pages_show_list', 'pages_read_engagement', 'pages_manage_posts'];

    const purpose: OAuthPurpose = params.provider === 'instagram' ? 'connect_instagram' : 'connect_facebook';
    const state = randomToken(32);
    const rec: OAuthStateRecord = {
      stateHash: hashToken(state),
      purpose,
      uid: params.uid,
      nonce: randomToken(16),
      codeChallenge: pkceS256(randomToken(32)),
      appRedirectUri: appRedirect,
      requestedScopes: scopes,
      expiresAt: Date.now() + this.cfg.oauthStateTtlSec * 1000,
      used: false,
    };
    await this.store.putDoc('oauth_states', rec.stateHash, rec);

    const authUrl = new URL('https://www.facebook.com/v21.0/dialog/oauth');
    authUrl.searchParams.set('client_id', this.cfg.metaAppId);
    authUrl.searchParams.set('redirect_uri', callbackUri);
    authUrl.searchParams.set('response_type', 'code');
    authUrl.searchParams.set('scope', scopes.join(','));
    authUrl.searchParams.set('state', state);
    return { ok: true, authUrl: authUrl.toString(), state };
  }

  /** Step 2 (Meta Graph v21.0): Exchange code server-side, encrypt token, return straight back to ULTRON. */
  async handleMetaCallback(code: string, state: string): Promise<
    { ok: true; redirectTo: string; provider: 'facebook' | 'instagram' } | { ok: false; status: number; error: string }
  > {
    if (!code || !state) return { ok: false, status: 400, error: 'Missing authorization code or state.' };
    const stateHash = hashToken(state);
    const rec = await this.store.getDoc<OAuthStateRecord>('oauth_states', stateHash);
    if (!rec || rec.used || rec.expiresAt < Date.now() || !rec.uid) {
      return { ok: false, status: 400, error: 'Invalid, expired, or reused Meta OAuth state.' };
    }
    if (rec.purpose !== 'connect_facebook' && rec.purpose !== 'connect_instagram') {
      return { ok: false, status: 400, error: 'Invalid OAuth purpose for Meta callback.' };
    }
    rec.used = true;
    await this.store.putDoc('oauth_states', stateHash, rec);

    const callbackUri = buildMetaCallbackUri(this.cfg);
    if (!callbackUri) return { ok: false, status: 503, error: 'PUBLIC_BASE_URL is NOT_CONFIGURED.' };

    const tokenUrl = new URL('https://graph.facebook.com/v21.0/oauth/access_token');
    tokenUrl.searchParams.set('client_id', this.cfg.metaAppId);
    tokenUrl.searchParams.set('client_secret', this.cfg.metaAppSecret);
    tokenUrl.searchParams.set('redirect_uri', callbackUri);
    tokenUrl.searchParams.set('code', code);

    const res = await this.fetchFn(tokenUrl.toString());
    if (!res.ok) return { ok: false, status: 502, error: `Meta token exchange failed (HTTP ${res.status})` };
    const j = (await res.json()) as { access_token?: string; expires_in?: number };
    if (!j.access_token) return { ok: false, status: 502, error: 'Meta response missing access_token.' };

    // Upgrade to long-lived token when supported by Meta
    let accessToken = j.access_token;
    let expiresIn = Number(j.expires_in || 3600);
    try {
      const llUrl = new URL('https://graph.facebook.com/v21.0/oauth/access_token');
      llUrl.searchParams.set('grant_type', 'fb_exchange_token');
      llUrl.searchParams.set('client_id', this.cfg.metaAppId);
      llUrl.searchParams.set('client_secret', this.cfg.metaAppSecret);
      llUrl.searchParams.set('fb_exchange_token', accessToken);
      const llRes = await this.fetchFn(llUrl.toString());
      if (llRes.ok) {
        const ll = (await llRes.json()) as { access_token?: string; expires_in?: number };
        if (ll.access_token) {
          accessToken = ll.access_token;
          expiresIn = Number(ll.expires_in || 5184000);
        }
      }
    } catch {
      // Fall back to short-lived token if long-lived exchange fails
    }

    let accountId = 'meta_primary';
    let accountName = rec.purpose === 'connect_instagram' ? 'Instagram Account' : 'Facebook Account';
    try {
      const meRes = await this.fetchFn(`https://graph.facebook.com/v21.0/me?fields=id,name&access_token=${encodeURIComponent(accessToken)}`);
      if (meRes.ok) {
        const me = (await meRes.json()) as { id?: string; name?: string };
        if (me.id) accountId = me.id;
        if (me.name) accountName = me.name;
      }
    } catch {
      // Keep default label
    }

    const provider: 'facebook' | 'instagram' = rec.purpose === 'connect_instagram' ? 'instagram' : 'facebook';
    const aad = buildTokenAad(rec.uid, provider, accountId);
    const encryptedToken = await this.crypto.encryptJson(
      { accessToken, scope: rec.requestedScopes.join(' ') },
      aad,
    );
    const conn: ConnectionMetadata = {
      id: `${rec.uid}:${provider}`,
      uid: rec.uid,
      provider,
      status: 'CONNECTED',
      accountId,
      accountName,
      grantedScopes: rec.requestedScopes,
      encryptedToken,
      updatedAt: Date.now(),
      lastValidatedAt: Date.now(),
      expiresAt: Date.now() + expiresIn * 1000,
    };
    await this.store.putDoc('connections', conn.id, conn);

    const sep = rec.appRedirectUri.includes('?') ? '&' : '?';
    const redirectTo = `${rec.appRedirectUri}${sep}connected=${provider}&status=ok`;
    safeLog('INFO', 'meta_oauth_connected', { uid: rec.uid, provider });
    return { ok: true, redirectTo, provider };
  }

  /** Step 1 (TikTok OAuth v2): Start 1-tap TikTok login with server-side PKCE. */
  async startTiktokAuth(params: {
    uid: string;
    appRedirectUri?: string;
  }): Promise<{ ok: true; authUrl: string; state: string } | { ok: false; status: number; error: string }> {
    if (!this.cfg.tiktokClientKey || !this.cfg.tiktokClientSecret) {
      return {
        ok: false,
        status: 503,
        error: 'TikTok OAuth is NOT_CONFIGURED on server (add TIKTOK_CLIENT_KEY and TIKTOK_CLIENT_SECRET).',
      };
    }
    const callbackUri = buildTiktokCallbackUri(this.cfg);
    if (!callbackUri) {
      return { ok: false, status: 503, error: 'PUBLIC_BASE_URL is NOT_CONFIGURED on server.' };
    }
    const appRedirect = params.appRedirectUri || this.cfg.appRedirectScheme;
    if (!isSafeRedirectUri(appRedirect, this.cfg.appRedirectScheme, this.cfg.oauthAllowedRedirectUris)) {
      return { ok: false, status: 400, error: 'Invalid or disallowed app redirect URI.' };
    }

    const state = randomToken(32);
    const verifier = randomToken(48);
    const challenge = pkceS256(verifier);
    const scopes = ['user.info.basic', 'video.upload'];
    const rec: OAuthStateRecord = {
      stateHash: hashToken(state),
      purpose: 'connect_tiktok',
      uid: params.uid,
      nonce: randomToken(16),
      codeChallenge: challenge,
      codeVerifier: verifier,
      appRedirectUri: appRedirect,
      requestedScopes: scopes,
      expiresAt: Date.now() + this.cfg.oauthStateTtlSec * 1000,
      used: false,
    };
    await this.store.putDoc('oauth_states', rec.stateHash, rec);

    const authUrl = new URL('https://www.tiktok.com/v2/auth/authorize/');
    authUrl.searchParams.set('client_key', this.cfg.tiktokClientKey);
    authUrl.searchParams.set('redirect_uri', callbackUri);
    authUrl.searchParams.set('response_type', 'code');
    authUrl.searchParams.set('scope', scopes.join(','));
    authUrl.searchParams.set('state', state);
    authUrl.searchParams.set('code_challenge', challenge);
    authUrl.searchParams.set('code_challenge_method', 'S256');
    return { ok: true, authUrl: authUrl.toString(), state };
  }

  /** Step 2 (TikTok OAuth v2): Exchange code server-side using stored PKCE verifier and redirect back to app. */
  async handleTiktokCallback(code: string, state: string): Promise<
    { ok: true; redirectTo: string } | { ok: false; status: number; error: string }
  > {
    if (!code || !state) return { ok: false, status: 400, error: 'Missing authorization code or state.' };
    const stateHash = hashToken(state);
    const rec = await this.store.getDoc<OAuthStateRecord>('oauth_states', stateHash);
    if (!rec || rec.used || rec.expiresAt < Date.now() || !rec.uid || rec.purpose !== 'connect_tiktok') {
      return { ok: false, status: 400, error: 'Invalid, expired, or reused TikTok OAuth state.' };
    }
    rec.used = true;
    await this.store.putDoc('oauth_states', stateHash, rec);

    const callbackUri = buildTiktokCallbackUri(this.cfg);
    if (!callbackUri) return { ok: false, status: 503, error: 'PUBLIC_BASE_URL is NOT_CONFIGURED.' };

    const body = new URLSearchParams({
      client_key: this.cfg.tiktokClientKey,
      client_secret: this.cfg.tiktokClientSecret,
      code,
      grant_type: 'authorization_code',
      redirect_uri: callbackUri,
      code_verifier: rec.codeVerifier || '',
    });
    const res = await this.fetchFn('https://open.tiktokapis.com/v2/oauth/token/', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body.toString(),
    });
    if (!res.ok) return { ok: false, status: 502, error: `TikTok token exchange failed (HTTP ${res.status})` };
    const j = (await res.json()) as {
      access_token?: string;
      refresh_token?: string;
      open_id?: string;
      scope?: string;
      expires_in?: number;
    };
    if (!j.access_token) return { ok: false, status: 502, error: 'TikTok response missing access_token.' };

    const accountId = j.open_id || 'tiktok_primary';
    const grantedScopes = j.scope ? j.scope.split(/[,\s]+/).filter(Boolean) : rec.requestedScopes;
    const aad = buildTokenAad(rec.uid, 'tiktok', accountId);
    const encryptedToken = await this.crypto.encryptJson(
      { accessToken: j.access_token, refreshToken: j.refresh_token, scope: grantedScopes.join(' ') },
      aad,
    );
    const conn: ConnectionMetadata = {
      id: `${rec.uid}:tiktok`,
      uid: rec.uid,
      provider: 'tiktok',
      status: 'CONNECTED',
      accountId,
      accountName: 'TikTok Account',
      grantedScopes,
      encryptedToken,
      updatedAt: Date.now(),
      lastValidatedAt: Date.now(),
      expiresAt: Date.now() + Number(j.expires_in || 86400) * 1000,
    };
    await this.store.putDoc('connections', conn.id, conn);

    const sep = rec.appRedirectUri.includes('?') ? '&' : '?';
    const redirectTo = `${rec.appRedirectUri}${sep}connected=tiktok&status=ok`;
    safeLog('INFO', 'tiktok_oauth_connected', { uid: rec.uid });
    return { ok: true, redirectTo };
  }

  /** Step 3: Mobile exchanges single-use ticket + PKCE verifier for short-lived access + rotating refresh session. */
  async exchangeMobileTicket(ticket: string, codeVerifier: string): Promise<
    { ok: true; session: IssuedSessionTokens } | { ok: false; status: number; error: string }
  > {
    if (!ticket || !isValidCodeVerifier(codeVerifier)) {
      return { ok: false, status: 400, error: 'Missing ticket or invalid PKCE code_verifier.' };
    }
    const ticketHash = hashToken(ticket);
    const rec = await this.store.getDoc<MobileExchangeTicket>('exchange_tickets', ticketHash);
    if (!rec || rec.used || rec.expiresAt < Date.now()) {
      return { ok: false, status: 401, error: 'Exchange ticket invalid, expired, or already used.' };
    }
    const computedChallenge = pkceS256(codeVerifier);
    if (!safeEqual(computedChallenge, rec.codeChallenge)) {
      return { ok: false, status: 401, error: 'PKCE code_verifier verification failed.' };
    }
    rec.used = true;
    await this.store.putDoc('exchange_tickets', ticketHash, rec);

    const user = await this.store.getDoc<UserProfile>('users', rec.uid);
    if (!user) return { ok: false, status: 404, error: 'User profile not found.' };

    const session = await this.issueSession(user);
    return { ok: true, session };
  }

  private async issueSession(user: UserProfile, familyId = randomToken(16)): Promise<IssuedSessionTokens> {
    const sessionId = `ses_${randomToken(12)}`;
    const accessToken = randomToken(32);
    const refreshToken = randomToken(40);
    const now = Date.now();
    const rec: SessionRecord = {
      sessionId,
      uid: user.uid,
      accessTokenHash: hashToken(accessToken),
      refreshTokenHash: hashToken(refreshToken),
      refreshFamilyId: familyId,
      accessExpiresAt: now + this.cfg.accessTokenTtlSec * 1000,
      refreshExpiresAt: now + this.cfg.refreshTokenTtlSec * 1000,
      revoked: false,
      createdAt: now,
      lastUsedAt: now,
    };
    await this.store.putDoc('sessions', sessionId, rec);
    return {
      accessToken,
      refreshToken,
      expiresIn: this.cfg.accessTokenTtlSec,
      sessionId,
      user,
    };
  }

  async authenticateAccessToken(authHeader: string | undefined): Promise<{ session: SessionRecord; user: UserProfile } | null> {
    if (!authHeader || !authHeader.startsWith('Bearer ')) return null;
    const raw = authHeader.slice(7).trim();
    if (!raw || raw.length < 20) return null;
    const accessHash = hashToken(raw);
    const rec = await this.store.findOneByField<SessionRecord>('sessions', 'accessTokenHash', accessHash);
    if (!rec || rec.revoked || rec.accessExpiresAt < Date.now()) return null;
    const user = await this.store.getDoc<UserProfile>('users', rec.uid);
    if (!user) return null;
    return { session: rec, user };
  }

  /** Rotating refresh session with replay detection (revokes entire family on reuse) and per-token serialization. */
  async rotateRefreshToken(refreshToken: string): Promise<
    { ok: true; session: IssuedSessionTokens } | { ok: false; status: number; error: string }
  > {
    if (!refreshToken || refreshToken.length < 20) {
      return { ok: false, status: 401, error: 'Invalid refresh token.' };
    }
    const rHash = hashToken(refreshToken);
    const inFlight = this.refreshLocks.get(rHash);
    if (inFlight) {
      return { ok: false, status: 409, error: 'Concurrent refresh already in progress for this session token.' };
    }
    const run = this.performRefreshRotation(rHash);
    this.refreshLocks.set(rHash, run);
    try {
      return await run;
    } finally {
      this.refreshLocks.delete(rHash);
    }
  }

  private async performRefreshRotation(rHash: string): Promise<
    { ok: true; session: IssuedSessionTokens } | { ok: false; status: number; error: string }
  > {
    const rec = await this.store.findOneByField<SessionRecord>('sessions', 'refreshTokenHash', rHash);
    if (!rec || rec.refreshExpiresAt < Date.now()) {
      return { ok: false, status: 401, error: 'Refresh session invalid or expired.' };
    }
    if (rec.revoked) {
      // Reuse of a rotated/revoked refresh token — revoke entire family immediately!
      const family = await this.store.listDocsByOwner<SessionRecord>('sessions', rec.uid, 100);
      for (const s of family) {
        if (s.refreshFamilyId === rec.refreshFamilyId && !s.revoked) {
          s.revoked = true;
          await this.store.putDoc('sessions', s.sessionId, s);
        }
      }
      safeLog('WARN', 'refresh_token_reuse_detected', { uid: rec.uid, familyId: rec.refreshFamilyId });
      return { ok: false, status: 401, error: 'Refresh session revoked due to reuse detection.' };
    }
    const user = await this.store.getDoc<UserProfile>('users', rec.uid);
    if (!user) return { ok: false, status: 401, error: 'User not found.' };

    const next = await this.issueSession(user, rec.refreshFamilyId);
    rec.revoked = true;
    rec.rotatedToSessionId = next.sessionId;
    rec.lastUsedAt = Date.now();
    await this.store.putDoc('sessions', rec.sessionId, rec);
    return { ok: true, session: next };
  }

  async logoutSession(session: SessionRecord): Promise<void> {
    session.revoked = true;
    session.lastUsedAt = Date.now();
    await this.store.putDoc('sessions', session.sessionId, session);
  }

  async disconnectGoogle(uid: string): Promise<void> {
    const conn = await this.store.getDoc<ConnectionMetadata>('connections', `${uid}:google`);
    if (!conn) return;
    if (conn.encryptedToken && this.oauth.revokeToken) {
      try {
        const aad = buildTokenAad(uid, 'google', conn.accountId);
        const plain = await this.crypto.decryptJson(conn.encryptedToken, aad);
        if (typeof plain.refreshToken === 'string') {
          await this.oauth.revokeToken(plain.refreshToken);
        }
      } catch {
        // Proceed with deleting encrypted record even if upstream revoke fails
      }
    }
    await this.store.deleteDoc('connections', conn.id);
    safeLog('INFO', 'google_disconnected', { uid });
  }

  async disconnectProvider(
    uid: string,
    provider: 'google' | 'youtube' | 'facebook' | 'instagram' | 'tiktok',
  ): Promise<void> {
    if (provider === 'google') {
      await this.disconnectGoogle(uid);
      return;
    }
    await this.store.deleteDoc('connections', `${uid}:${provider}`);
    safeLog('INFO', 'connector_disconnected', { uid, provider });
  }
}
