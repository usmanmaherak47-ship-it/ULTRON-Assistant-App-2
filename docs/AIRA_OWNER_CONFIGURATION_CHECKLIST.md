# AIRA Owner Configuration Checklist

Complete this checklist ONLY when you are ready to deploy to Google Cloud. **Never paste real secret values into chat, Git, or this document.**

## 1. Google Cloud Projects (Isolated)
- [ ] Create separate GCP project for **staging** (e.g., `aira-cloud-staging-<unique>`).
- [ ] Create separate GCP project for **production** later (after staging passes real phone tests).
- [ ] Link Billing account to each project.
- [ ] Configure **Billing → Budgets & alerts** (e.g., `$10`/month with alerts at 50%, 90%, 100%). *Reminder: budget alerts send email only — they do NOT automatically cap spending.*

## 2. Terraform Stage A Infrastructure
- [ ] Copy `infra/terraform/terraform.tfvars.example` to `infra/terraform/terraform.tfvars` (untracked).
- [ ] Set real `project_id`, `region` (`asia-south1`), `environment` (`staging`), `github_repository`, and canonical repo `artifact_registry_repo = "aira"`.
- [ ] Run `terraform init && terraform fmt -check -recursive && terraform validate && terraform plan`.
- [ ] Explicitly review plan, then run `terraform apply`.
- [ ] Save outputs: `artifact_registry_repository`, `aira_api_url`, `google_oauth_callback_uri`, `dispatcher_url`, `browser_worker_url`, `workload_identity_provider`, `deployer_service_account`, `kms_key_resource`.

## 3. Secret Manager Values (Names Only)
Populate values manually in Google Cloud Console → **Security → Secret Manager**:

| Secret Name | Consumed By | Required? |
| --- | --- | --- |
| `aira-<env>-google-oauth-client-secret` | `aira-api` | Yes (for Google OAuth) |
| `aira-<env>-gemini-api-key` | `aira-api` | Yes (for Cloud AI Gateway) |
| `aira-<env>-browser-worker-token` | `aira-dispatcher`, `aira-browser-worker` | Yes (>=16 random chars) |
| `aira-<env>-openrouter-api-key` | `aira-api` | Optional (`enable_optional_secrets = true`) |
| `aira-<env>-meta-app-secret` | `aira-api` | Optional (`enable_optional_secrets = true`) |
| `aira-<env>-tiktok-client-secret` | `aira-api` | Optional (`enable_optional_secrets = true`) |

## 4. Google OAuth Consent & Web Client
- [ ] Configure OAuth consent screen (**External**, Testing mode, add your Google account as Test User).
- [ ] Create OAuth Client ID of type **Web application** (separate clients for staging and production).
- [ ] Add exact Authorized redirect URI: `https://<YOUR_AIRA_API_URL>/v1/oauth/google/callback`.
- [ ] Start with identity scopes only (`openid`, `email`, `profile`); add Drive/Calendar/YouTube incrementally later.

## 5. GitHub Environments & Variables
In GitHub → **Settings → Environments**, create `staging` and `production` (enable **Required reviewers** on `production`).

Non-secret variables per environment:
- [ ] `GCP_PROJECT_ID`
- [ ] `GCP_REGION` (e.g., `asia-south1`)
- [ ] `GCP_WIF_PROVIDER` (Terraform output `workload_identity_provider`)
- [ ] `GCP_DEPLOYER_SA` (Terraform output `deployer_service_account`)
- [ ] `GOOGLE_OAUTH_CLIENT_ID` *(public Web OAuth client ID — NOT the secret)*

## 6. External Platform Reviews (Optional Later)
- [ ] **YouTube Data API v3**: Enable API, monitor daily quota; uploads require user approval via Sentinel.
- [ ] **Meta (Facebook Pages / Instagram Professional)**: Register Meta App, complete App Review for `pages_manage_posts` / `instagram_content_publish`.
- [ ] **TikTok Content Posting API v2**: Register developer app; unaudited apps remain private (`SELF_ONLY`) drafts only.
- [ ] **Gmail Restricted Scopes**: Requires Google security assessment before public multi-user launch.

## 7. Private Browser Worker VPC (Optional)
- [ ] If enabling `aira-browser-worker` calls from `aira-dispatcher`, enable Private Google Access on the chosen subnetwork and set `enable_private_worker_vpc = true` in Terraform.
