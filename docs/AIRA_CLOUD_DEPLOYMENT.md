# AIRA Cloud Deployment Guide

This guide covers building, deploying, verifying, and rolling back the AIRA Cloud Backend (`aira-api`, `aira-dispatcher`, and optional `aira-browser-worker`) using Terraform and GitHub Actions.

> **Important Status Note**: Inside this AI Studio sandbox, `terraform` and `docker` CLI binaries are not installed, and no live Google Cloud project has been deployed yet. Run the steps below from **Google Cloud Shell** or a workstation with `gcloud`, `terraform`, and `docker`.

## 1. Prerequisites

- A Google Cloud Project with Billing enabled.
- Billing **budget alerts** configured (reminder: alerts notify only — they are not hard spending caps).
- Artifact Registry Docker repository **`aira`** (Terraform creates this automatically; or pre-create with exact name `aira`):
  ```bash
  gcloud artifacts repositories create aira \
    --repository-format=docker \
    --location=asia-south1
  ```
- Separate Google Cloud projects for `staging` and `production` (required so Firestore `(default)` databases stay strictly isolated).
- Google Web OAuth client created (`docs/AIRA_OAUTH_SETUP.md`).

## 2. Provision Infrastructure with Terraform (Stage A Bootstrap)

```bash
cd infra/terraform
cp terraform.tfvars.example terraform.tfvars
# Edit terraform.tfvars with your real project_id, region, environment, and github_repository
terraform init
terraform fmt -check -recursive
terraform validate
terraform plan
terraform apply
```

Save the Terraform outputs:
- `artifact_registry_repository`
- `aira_api_url`
- `google_oauth_callback_uri`
- `dispatcher_url`
- `browser_worker_url`
- `workload_identity_provider`
- `deployer_service_account`
- `kms_key_resource`

## 3. Populate Secret Manager Values (By Name Only)

Terraform creates empty secret containers so secret values **never** enter Terraform state. Add real values in Google Cloud Console → **Security → Secret Manager** (or via `gcloud secrets versions add`):

- `aira-<env>-google-oauth-client-secret` (consumed by `aira-api`)
- `aira-<env>-gemini-api-key` (consumed by `aira-api`)
- `aira-<env>-openrouter-api-key` (optional; consumed by `aira-api` when `enable_optional_secrets = true`)
- `aira-<env>-meta-app-secret` (optional; consumed by `aira-api` when `enable_optional_secrets = true`)
- `aira-<env>-tiktok-client-secret` (optional; consumed by `aira-api` when `enable_optional_secrets = true`)
- `aira-<env>-browser-worker-token` (consumed ONLY by `aira-dispatcher` and `aira-browser-worker`)

## 4. Configure GitHub Actions Deployment (No JSON Keys)

1. In GitHub → **Settings → Environments**, create `staging` and `production` (enable **Required reviewers** on `production`).
2. Add these **Environment Variables**:
   - `GCP_PROJECT_ID`
   - `GCP_REGION`
   - `GCP_WIF_PROVIDER` (from Terraform output `workload_identity_provider`)
   - `GCP_DEPLOYER_SA` (from Terraform output `deployer_service_account`)
   - `GOOGLE_OAUTH_CLIENT_ID` *(Stage B, optional public Web OAuth Client ID — NOT the secret)*

## 5. Run the Manual Deploy Workflow (Stage B URL Self-Wiring)

Go to **Actions → Deploy AIRA Cloud Backend → Run workflow**, choose `staging` first and type `DEPLOY`:
1. Verifies Node `>=22.18.0` and runs `cloud-backend` + `workstation-backend` tests.
2. Authenticates to Google Cloud via environment-scoped Workload Identity Federation (WIF).
3. Builds & pushes all 3 containers to canonical Artifact Registry repo **`aira`**.
4. Deploys Cloud Run revisions and automatically sets `BROWSER_WORKER_URL`, `DISPATCHER_URL` (strict OIDC audience), and `PUBLIC_BASE_URL`.
5. Calls `GET /health` and prints the exact Google OAuth callback URI.

*(Existing `build-apk.yml` and `promote-stable.yml` APK workflows are completely unaffected.)*

## 6. Post-Deploy Verification

```bash
curl -sS https://<YOUR_AIRA_API_URL>/health | jq .
curl -sS https://<YOUR_AIRA_API_URL>/ready | jq .
```

Expected `/health` response fields (minimal public metadata only):
- `ok`: `true`
- `service`: `"aira-api"`
- `status`: `"UP"`
- `googleOAuthConfigured`: `true` (after Stage B OAuth client setup)

Expected `/ready` response fields:
- `ok`: `true`
- `status`: `"READY"`
- `missingCount`: `0`

Then configure the URL in ULTRON Android: **Agent Command Center → AIRA Cloud Backend → Set HTTPS URL → Enable → Health Test → Sign In**.

## 7. Rollback Instructions

### Option A: Cloud Run Revision Rollback (Fastest)
```bash
gcloud run revisions list --service=aira-staging-api --region=asia-south1
gcloud run services update-traffic aira-staging-api \
  --region=asia-south1 \
  --to-revisions=<PREVIOUS_HEALTHY_REVISION>=100
```

### Option B: Instant Client Fallback
Toggle **Enable AIRA Cloud Backend** to **OFF** inside the ULTRON Android app. All local Brain 2.0, Gemini Live, Sentinel, and Connections Hub features continue operating unchanged.
