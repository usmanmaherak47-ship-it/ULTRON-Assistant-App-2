# AIRA Cloud Backend Troubleshooting Guide

## Android App Shows `DISABLED`
- **Cause**: The Cloud Backend feature flag defaults to `OFF` for safety.
- **Fix**: Open **Agent Command Center → AIRA Cloud Backend** (or **Connections Hub → Configure Cloud**), enter your real HTTPS Cloud Run URL, and toggle **Enable AIRA Cloud Backend** ON.

## Android App Shows `NOT_CONFIGURED`
- **Cause**: No URL saved, or URL does not start with `https://`.
- **Fix**: Paste the exact `aira_api_url` from Terraform / Cloud Run (`https://...run.app`). Plain `http://` URLs are rejected by `CloudBackendClient`.

## Health Test Returns Network Error or Timeout
- **Cause**: Service not deployed yet, wrong URL, or Cloud Run cold start.
- **Fix**:
  1. Test `https://<YOUR_URL>/health` in a phone browser.
  2. Check Cloud Run logs in Google Cloud Console → **Cloud Run → aira-api → Logs**.
  3. Wait a few seconds and retry after a scale-to-zero cold start.

## Google Sign-In Fails with `redirect_uri_mismatch`
- **Cause**: The Authorized Redirect URI in Google Cloud Console does not match `PUBLIC_BASE_URL + "/v1/oauth/google/callback"` character-for-character.
- **Fix**: Verify there is no trailing slash difference and that the OAuth client type is **Web application** (not Android).

## Sign-In Returns to App With `Missing exchange ticket` or `Missing PKCE verifier`
- **Cause**: OAuth callback was opened manually, reused an expired 2-minute ticket, or app process restarted before completing sign-in.
- **Fix**: Tap **Sign In** again inside **AIRA Cloud Backend** to start a fresh single-use PKCE session.

## Cloud Tasks Stay `queued` or Return `403` on Dispatcher
- **Cause**: `DISPATCHER_URL` or `DISPATCHER_SERVICE_ACCOUNT` mismatch, or Cloud Tasks invoker IAM missing.
- **Fix**: Verify `google_cloud_run_v2_service_iam_member` grants `roles/run.invoker` to the API/Cloud Tasks service account and check `aira-dispatcher` logs for OIDC verification errors.

## `Production requires Firestore / Cloud KMS` Crash on Startup
- **Cause**: `NODE_ENV=production` is set without `GCP_PROJECT_ID` or `KMS_KEY_RESOURCE`.
- **Fix**: By design, `aira-api` refuses insecure in-memory fallback in production. Confirm Terraform populated the required env vars on the Cloud Run service.

## Browser Worker Rejects a URL With SSRF Block
- **Cause**: Target URL uses a non-HTTP(S) scheme, points to `localhost`, private LAN IPs (`10.x`, `172.16.x`, `192.168.x`), IPv6 loopback/unique-local, or cloud metadata (`169.254.169.254`).
- **Fix**: Expected security behavior. Only public HTTP/HTTPS destinations are permitted.

## GitHub Actions `deploy-cloud-backend.yml` Fails Auth
- **Cause**: `GCP_WIF_PROVIDER`, `GCP_DEPLOYER_SA`, or `github_repo` mismatch.
- **Fix**: Ensure `terraform.tfvars` `github_repo` matches `usmanmaherak47-ship-it/ULTRON-Assistant-App-2` exactly (case-sensitive) and copy the Terraform outputs into GitHub Environment Variables.
