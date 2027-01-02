# AIRA Cloud Architecture (Phase 1)

This document explains how the optional **AIRA Google Cloud Backend** connects to the existing **ULTRON / AIRA Android app** (`com.sara.assistant`) without replacing any existing local feature.

## High-Level Diagram

```text
Android App (ULTRON / AIRA, com.sara.assistant)
  ├── Local Brain 2.0, GeminiLive voice, Sentinel, Connections Hub (always work offline/local)
  └── Optional CloudBackendClient (FEATURE FLAG OFF BY DEFAULT)
        │  HTTPS (Bearer access token, short-lived 15m)
        ▼
Google Cloud Run: aira-api (Public HTTPS, Node 22 native TS, scale-to-zero)
  ├── Auth Service (OAuth 2.0 + OIDC + PKCE S256 mobile handoff)
  ├── AI Gateway (Gemini REST + Search Grounding, OpenRouter fallback)
  ├── Connector Registry & Approval Guards (Google, YouTube, Meta, TikTok)
  ├── Cloud KMS Envelope Crypto (AES-256-GCM + AAD bound to userId:provider)
  ├── Firestore REST Store (users, sessions, tasks, encrypted oauth_tokens)
  ├── Private Cloud Storage (users/<uid>/..., 30-day lifecycle deletion)
  └── Cloud Tasks Enqueue (rate-limited, max 3 retries)
        │  Private OIDC-signed HTTP POST
        ▼
Google Cloud Run: aira-dispatcher (Private/IAM-only, Node 22 native TS)
  ├── Verifies Google OIDC token from Cloud Tasks caller
  ├── Reads task ownership & executes bounded job state transitions
  └── Optional call with Bearer BROWSER_WORKER_TOKEN
        │  Internal VPC/IAM + SSRF-guarded
        ▼
Google Cloud Run: aira-browser-worker (Internal-only, Playwright)
  ├── Pre-navigation + per-request Playwright route SSRF validation
  ├── Idle session TTL cleanup, acceptDownloads=false
  └── Prompt-injection warning flags on extracted page text
```

## Components & Responsibilities

| Component | Path | Exposure | Purpose |
| --- | --- | --- | --- |
| `aira-api` | `cloud-backend/src/server.ts` | Public HTTPS (rate-limited) | REST API (`/health`, `/v1/*`), OAuth callback, token exchange, task CRUD, AI gateway |
| `aira-dispatcher` | `cloud-backend/src/dispatcher.ts` | Private (OIDC-verified) | Asynchronous background task execution triggered by Cloud Tasks |
| `aira-browser-worker` | `workstation-backend/server.js` | Internal-only | Hardened headless browser worker with SSRF & download blocking |
| Infrastructure as Code | `infra/terraform/` | Declarative | APIs, SAs, Firestore, GCS, KMS, Secret Manager containers, Cloud Tasks, Cloud Run, WIF |
| CI/CD Deploy | `.github/workflows/deploy-cloud-backend.yml` | Manual `workflow_dispatch` | Tests backend, builds/pushes containers via WIF, deploys to staging/production |
| Android Client | `app/src/main/java/com/sara/assistant/cloud/` | App-local (flag OFF) | HTTPS client, SecureVault token storage, PKCE OAuth handoff, UI screen |

## What Remains Unchanged in Android

- AIRA Brain 2.0 reasoning, memory, planning, and `ToolRegistry` (now **105** unique tools: 101 existing + 4 cloud tools).
- `GeminiLive.kt` live voice assistant.
- Dashboard, hologram, and obsidian-crimson theme.
- `Sentinel` human-in-the-loop approval gate.
- `build-apk.yml` and `promote-stable.yml` APK build/release workflows.
- `debug.keystore*`, signing configs, `applicationId`, and `namespace`.

## Data Flow: Why Google Refresh Tokens Stay on the Server

1. The Android app generates a PKCE `code_verifier` + `code_challenge` and opens `/v1/auth/google/start`.
2. `aira-api` redirects to Google OAuth using **its server-side Web OAuth client**.
3. Google calls `https://<CLOUD_RUN_URL>/v1/oauth/google/callback` with an authorization `code`.
4. `aira-api` exchanges `code` using `GOOGLE_OAUTH_CLIENT_SECRET` (from Secret Manager), encrypts the Google refresh token with Cloud KMS AES-256-GCM + AAD, and stores it in Firestore.
5. `aira-api` redirects back to `com.sara.assistant:/oauth2redirect?ticket=<one-time-2min-ticket>`.
6. Android exchanges the ticket + `code_verifier` at `POST /v1/auth/mobile/exchange` and receives only AIRA's own short-lived `access_token` (15 min) and rotating `refresh_token` (30 days). The Google refresh token **never touches the phone**.

## Cost & Quota Design

- Scale-to-zero (`min_instance_count = 0`) and conservative `max_instance_count`.
- Cloud Tasks capped at 5 dispatches/sec, 4 concurrent, 3 attempts max.
- Cloud Storage auto-deletes objects after 30 days.
- **Note**: Cloud Billing budget alerts send notifications only — they are **not** hard spending caps.

## Current Verification Status

- Backend unit tests (`cloud-backend/test/backend.test.ts`): run with Node 22 native test runner.
- Browser worker syntax (`workstation-backend/server.js`): verified with `node --check`.
- Terraform & Dockerfiles: authored and structurally reviewed (`terraform` and `docker` CLI binaries are not available in this build environment, so `terraform validate` and container builds must be run in Cloud Shell or GitHub Actions).
- Live Google Cloud deployment: **NOT_CONFIGURED / DEPLOYMENT_REQUIRED** (no GCP project was guessed or provisioned automatically).
