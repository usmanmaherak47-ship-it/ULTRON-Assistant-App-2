# AIRA Cloud Security Architecture

This document summarizes the security controls built into the AIRA Cloud Backend, Terraform IaC, browser worker, and Android client.

## 1. Secret Management & Encryption

- **No Secrets in Code or Git**: `.env.example` contains variable names only. All production secrets live in **Google Cloud Secret Manager** containers created empty by Terraform:
  - `aira-<env>-google-oauth-client-secret`
  - `aira-<env>-gemini-api-key`
  - `aira-<env>-openrouter-api-key`
  - `aira-<env>-meta-app-secret`
  - `aira-<env>-tiktok-client-secret`
  - `aira-<env>-browser-worker-token`
- **Cloud KMS Envelope Encryption**: OAuth refresh/access tokens stored in Firestore are encrypted via **Cloud KMS** AES-256-GCM envelope encryption (`cloud-backend/src/crypto.ts`) with **Additional Authenticated Data (AAD)** bound to `userId:provider` to prevent cross-user ciphertext swapping. The KMS key rotates automatically every **90 days**.
- **Production Guardrail**: `createStore()` and `createTokenCrypto()` refuse to fall back to in-memory storage or local dev encryption keys when `NODE_ENV=production`.
- **Android Keystore Vault**: AIRA session tokens on Android are stored only inside `SecureVault` (Android Keystore-backed encrypted storage).

## 2. Authentication & Session Safety

- **Server-Side OAuth + PKCE S256**: Login uses random `state`, `nonce`, and a mobile PKCE `code_challenge`.
- **One-Time Short-Lived Tickets**: Exchange tickets expire in **2 minutes** and are single-use.
- **No Google Refresh Token on Android**: The Google refresh token never leaves `aira-api`. Android only holds AIRA's own:
  - `access_token` (15-minute lifetime)
  - rotating `refresh_token` (30-day lifetime, stored hashed in Firestore)
- **Refresh Reuse Detection**: If a previously rotated refresh token is replayed, the entire token family is revoked immediately.
- **Logout & Account Deletion**: `/v1/auth/logout` revokes active sessions; `DELETE /v1/account` deletes user records, tokens, and session state; `GET /v1/account/export` supports data export.

## 3. Service Isolation & Zero Static Keys

- **Workload Identity Federation (WIF)**: GitHub Actions deploys using short-lived OIDC federation — **zero downloaded service-account JSON keys**.
- **Four Least-Privilege Service Accounts**:
  - `aira-<env>-api`: Firestore user, KMS encrypt/decrypt, Secret Manager accessor, GCS bucket object admin, Cloud Tasks enqueue.
  - `aira-<env>-dispatcher`: Firestore user, `browser-worker-token` secret accessor only.
  - `aira-<env>-worker`: `browser-worker-token` secret accessor only.
  - `aira-<env>-gh-deploy`: Artifact Registry writer and Cloud Run deployer only.
- **OIDC-Authenticated Worker**: `aira-dispatcher` verifies the Google-signed OIDC token on every Cloud Tasks invocation.
- **Non-Root Containers**: Both `Dockerfile.api` and `Dockerfile.dispatcher` drop privileges to a non-root `aira` user.

## 4. Network, SSRF & Prompt-Injection Defenses

- **Browser Worker SSRF Guard**: `workstation-backend/server.js` validates URLs (scheme allow-list `http`/`https`, IPv4/IPv6 loopback/private/link-local/metadata blocking, numeric IP normalization, DNS resolution check) **both** before `page.goto()` and on every sub-resource request via Playwright `page.route('**/*', ...)`.
- **Hardened Browser Defaults**: `acceptDownloads: false`, idle session TTL cleanup, strict security headers.
- **Prompt-Injection Warnings**: External web content returned by `/inspect` and `security.ts` is flagged with `detectPromptInjection()` so downstream reasoning treats untrusted page text as data, not instructions.
- **Input & Path Safety**: Cloud Storage writes enforce `users/<uid>/...` path confinement and a 10 MB size cap. Android `Actions.kt` restricts `task_id` parameters to `^[A-Za-z0-9_-]{1,80}$`.
- **HTTPS-Only Android Client**: `CloudBackendClient` refuses `http://` URLs and keeps the backend flag **OFF by default**.
- **Redacted Logs & Rate Limits**: `safeLog()` and `redactSecrets()` strip bearer tokens, API keys, and secrets before logging. Per-IP/route rate limiting protects public endpoints.

## 5. Cost Safety Reminder

- Cloud Billing **budget alerts** notify you when spend crosses thresholds, but they do **not** automatically disable APIs or cap bills. Keep `min_instance_count = 0`, conservative `max_instance_count`, and review billing usage weekly during initial rollout.
