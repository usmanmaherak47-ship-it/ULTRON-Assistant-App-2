# AIRA Cloud Backend سیٹ اپ گائیڈ (آسان اردو میں)

یہ گائیڈ آپ کو اپنے **Android فون** سے Google Cloud Shell کے ذریعے AIRA کا Cloud Backend سیٹ اپ کرنے کا آسان طریقہ بتاتی ہے۔

> **اہم بات**: یہ کلاؤڈ بیک اینڈ **اختیاری (Optional)** ہے۔ جب تک آپ خود اسے deploy نہ کریں، آپ کا ULTRON / AIRA ایپ پہلے کی طرح فون پر مقامی (Local) موڈ میں چلتا رہے گا۔ ایپ میں `AIRA Cloud Backend` سوئچ پہلے سے **OFF** رکھا گیا ہے۔

---

## مرحلہ 1: Google Cloud پروجیکٹ بنائیں
1. اپنے فون کے براؤزر میں کھولیں: `https://console.cloud.google.com`
2. اپنے Google اکاؤنٹ سے سائن ان کریں۔
3. اوپر **Select a project** → **New Project** پر ٹیپ کریں۔
4. نام لکھیں جیسے `aira-cloud-prod` اور **Create** دبا دیں۔
5. نیا **Project ID** کہیں محفوظ نوٹ کر لیں (مثلاً `aira-cloud-prod-12345`)۔
6. بائیں مینو سے **Billing** کھول کر اپنا Billing اکاؤنٹ لنک کریں۔
   - **بجٹ الرٹ ضرور لگائیں**: Billing → Budgets & alerts → Create Budget۔ (یاد رکھیں: بجٹ الرٹ صرف ای میل الرٹ بھیجتا ہے، یہ سخت خرچ کی حد یعنی hard cap نہیں ہے۔)

---

## مرحلہ 2: Google Cloud Shell کھولیں (لیپ ٹاپ کی ضرورت نہیں)
1. Google Cloud Console کے اوپر دائیں کونے میں **Cloud Shell** (`>_`) آئیکن دبائیں۔
2. نیچے ایک ٹرمینل کھل جائے گا۔ اس میں اپنا GitHub repo کلون کریں:
   ```bash
   git clone https://github.com/usmanmaherak47-ship-it/ULTRON-Assistant-App-2.git
   cd ULTRON-Assistant-App-2
   ```
   *(یہ کمانڈ آپ کا پروجیکٹ Cloud Shell میں لے آتی ہے۔)*

---

## مرحلہ 3: Artifact Registry (Terraform خود بنائے گا)
اب `infra/terraform/main.tf` خود ہی **`aira`** نام کا Artifact Registry repository بنا دیتا ہے۔ اگر آپ پہلے سے الگ بنانا چاہیں تو یہی نام استعمال کریں:
```bash
export PROJECT_ID="اپنا-STAGING-PROJECT-ID-یہاں-لکھیں"
export REGION="asia-south1"
gcloud config set project $PROJECT_ID
gcloud services enable artifactregistry.googleapis.com run.googleapis.com
gcloud artifacts repositories create aira \
  --repository-format=docker \
  --location=$REGION \
  --description="AIRA Cloud Backend Containers"
```
*(اہم: `staging` اور `production` کے لیے **الگ الگ Google Cloud projects** استعمال کریں۔)*

---

## مرحلہ 4: Terraform سے انفراسٹرکچر بنائیں
```bash
cd infra/terraform
cp terraform.tfvars.example terraform.tfvars
```
`terraform.tfvars` میں اپنی `project_id`, `region`, `environment`, اور `github_repo` سیٹ کریں (`nano terraform.tfvars` سے)۔ پھر چلائیں:
```bash
terraform init
terraform plan
terraform apply
```
*(پہلے `plan` آپ کو دکھائے گا کہ کیا بننے والا ہے؛ جب مطمئن ہوں تو `apply` پر `yes` لکھیں۔)*

`terraform apply` کے آخر میں یہ اہم outputs ملیں گے — ان کو نوٹ کر لیں:
- `aira_api_url` (یہ آپ کی HTTPS Cloud Run URL ہے)
- `google_oauth_callback_uri` (یہ Google OAuth میں لگانی ہے)
- `workload_identity_provider` (GitHub Actions کے لیے)
- `deployer_service_account` (GitHub Actions کے لیے)

---

## مرحلہ 5: Secret Manager میں خفیہ چابیاں محفوظ کریں
**خبردار**: کوئی بھی خفیہ چابی یا پاس ورڈ GitHub یا چیٹ میں کبھی پیسٹ نہ کریں۔ صرف Google Cloud Secret Manager میں ڈالیں:

| Secret کا نام (staging/prod میں `aira-<env>-` پہلے لگے گا) | کہاں سے ملے گا |
| --- | --- |
| `aira-staging-google-oauth-client-secret` | Google Cloud Console → APIs & Services → Credentials |
| `aira-staging-gemini-api-key` | Google AI Studio API Key |
| `aira-staging-openrouter-api-key` | OpenRouter (اختیاری backup) |
| `aira-staging-meta-app-secret` | Meta Developer Console (اختیاری) |
| `aira-staging-tiktok-client-secret` | TikTok Developer Console (اختیاری) |
| `aira-staging-browser-worker-token` | کوئی بھی لمبی random string (`openssl rand -hex 32`) |

فون سے شامل کرنے کا آسان طریقہ:
1. Console میں **Security → Secret Manager** کھولیں۔
2. ہر secret پر ٹیپ کریں → **New Version** → ویلیو پیسٹ کریں → **Add New Version**۔

---

## مرحلہ 6: Google OAuth Callback URI شامل کریں
تفصیلی قدم `docs/AIRA_OAUTH_SETUP.md` میں ہیں۔ خلاصہ یہ ہے:
1. Console → **APIs & Services → Credentials → Create Credentials → OAuth client ID**۔
2. Type منتخب کریں: **Web application** (Android type نہیں، کیونکہ token exchange سرور پر ہو رہا ہے)۔
3. **Authorized redirect URIs** میں بالکل یہ URI شامل کریں:
   `https://<آپ-کا-aira_api_url>/v1/oauth/google/callback`
4. Client ID کو `GOOGLE_OAUTH_CLIENT_ID` میں اور Secret کو Secret Manager میں رکھیں۔

---

## مرحلہ 7: GitHub Actions سے Deploy کریں
اپنے GitHub repository کی **Settings → Environments** میں `staging` (اور بعد میں `production`) بنائیں۔
**Variables** میں یہ شامل کریں:
- `GCP_PROJECT_ID`
- `GCP_REGION` (مثلاً `asia-south1`)
- `GCP_WIF_PROVIDER` (Terraform output سے)
- `GCP_DEPLOYER_SA` (Terraform output سے)

پھر GitHub → **Actions → Deploy AIRA Cloud Backend → Run workflow** دبائیں۔
*(آپ کے APK بنانے والے workflows `build-apk.yml` اور `promote-stable.yml` پہلے کی طرح ہی کام کرتے رہیں گے۔)*

---

## مرحلہ 8: ULTRON Android ایپ میں کنیکٹ کریں
1. فون میں **ULTRON** ایپ کھولیں۔
2. **Agent Command Center → AIRA Cloud Backend** (یا **Connections Hub → Configure Cloud**) پر ٹیپ کریں۔
3. **Set HTTPS URL** میں اپنا `aira_api_url` پیسٹ کریں۔
4. **Enable AIRA Cloud Backend** سوئچ ON کریں۔
5. **Health Test** دبائیں — `CONNECTED` نظر آنا چاہیے۔
6. **Sign In** دبا کر Google سے لاگ ان کریں۔ لاگ ان کے بعد ایپ خود کھل جائے گا۔

---

## مسئلہ آئے تو کیا کریں؟
- `docs/AIRA_CLOUD_TROUBLESHOOTING.md` دیکھیں۔
- اگر فوراً بند کرنا ہو تو ULTRON ایپ میں **Enable AIRA Cloud Backend** سوئچ OFF کر دیں — ایپ فوراً مقامی موڈ پر واپس آ جائے گا۔
