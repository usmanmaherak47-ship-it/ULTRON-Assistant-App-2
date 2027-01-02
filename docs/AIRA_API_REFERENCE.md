# AIRA Cloud Backend API Reference

Base URL: `https://<YOUR_AIRA_API_CLOUD_RUN_URL>` (HTTPS required in production).

## Public Endpoints (No Bearer Token)

| Method & Path | Rate Limit | Response Notes |
| --- | --- | --- |
| `GET /health` | None | Minimal health status: `{ ok, service, status, googleOAuthConfigured }`. No secrets or internal topology. |
| `GET /v1/health` | None | Alias of `GET /health`. |
| `GET /ready` | None | Returns `200 { ok: true, status: "READY", missingCount: 0 }` or `503 { ok: false, status: "NOT_CONFIGURED", missingCount }`. |
| `GET /v1/auth/google/start` | 20/min per IP | Params: `code_challenge`, optional `redirect_uri` (strict allow-list), optional `mode=json`. Starts OAuth + PKCE S256. |
| `GET /v1/oauth/google/callback` | 20/min per IP | Google redirect callback. Validates `state`, `nonce`, `email_verified`, encrypts Google tokens in KMS, issues single-use 2-min ticket. |
| `POST /v1/auth/mobile/exchange` | 20/min per IP | Body: `{ ticket, code_verifier }`. Returns AIRA `access_token` (15m) + rotating `refresh_token` (30d). Never returns Google refresh token. |
| `POST /v1/auth/refresh` | 30/min per IP | Body: `{ refresh_token }`. Rotates session; concurrent duplicate returns `409`; post-rotation replay revokes entire token family. |

## Authenticated Endpoints (`Authorization: Bearer <access_token>`)

All routes enforce `401` on invalid/expired/revoked tokens and strict `user.uid` ownership.

| Method & Path | Rate Limit (per user) | Notes |
| --- | --- | --- |
| `GET /v1/auth/me` | Session | Returns authenticated user profile & session ID. |
| `POST /v1/auth/logout` | Session | Revokes current session record. |
| `POST /v1/connections/google/authorize` | 15/min | Incremental scope OAuth start (`features[]`, `code_challenge`). |
| `GET /v1/connections/google/status` | 60/min | Connection state, granted scopes, callback URI. |
| `POST /v1/connections/google/disconnect` | 15/min | Best-effort upstream revocation + deletes encrypted token record. |
| `GET /v1/connections` | 60/min | Honest statuses for Google, YouTube, Facebook, Instagram, TikTok. |
| `POST /v1/connectors/{facebook\|instagram\|tiktok\|youtube}/publish` | 10/min | Requires `sentinel_approved: true` (`403` otherwise). Returns `503` until live credentials + platform review exist. |
| `POST /v1/ai/generate` | 30/min | Server-side Gemini (+ optional Search Grounding) / OpenRouter fallback. Server keys never leave backend. |
| `POST /v1/tasks` | 20/min | Body: `{ kind, payload }`. Supports `Idempotency-Key`. Enqueues Cloud Task with OIDC token. |
| `GET /v1/tasks` | 60/min | Lists caller's tasks only. |
| `GET /v1/tasks/tsk_<id>` | 60/min | Returns caller's task (`404` for other users). |
| `POST /v1/tasks/tsk_<id>/cancel` | 20/min | Cancels caller's task (`404` for other users). |
| `GET /v1/account/export` | 5/min | Exports caller's profile, metadata (no encrypted tokens), tasks, and audit events. |
| `DELETE /v1/account` | 3/min | Deletes caller's profile and owned Firestore documents via paginated batches. |

## Internal Service Endpoints

| Service & Path | Authentication | Notes |
| --- | --- | --- |
| `aira-dispatcher`: `POST /internal/dispatch` | Cloud Tasks OIDC Bearer (`verifyWorkerOidcToken`, fails closed on missing audience/SA/issuer/expiry) | Processes bounded retries (`maxAttempts = 3`). Calls browser worker using `X-Serverless-Authorization` + `X-Workstation-Token`. |
| `aira-browser-worker`: `POST /sessions`, `POST /sessions/:id/navigate`, `GET /sessions/:id/inspect`, `GET /sessions/:id/screenshot`, `POST /sessions/:id/action`, `DELETE /sessions/:id` | Cloud Run IAM (`roles/run.invoker`) + `X-Workstation-Token` (strict in production) | Internal-only ingress; SSRF + port + redirect + DNS validation; downloads disabled. |
