# AIRA Cloud OAuth 2.0 Setup Guide

Because `aira-api` performs authorization-code exchange on the server (so your **Google OAuth Client Secret** and **Google refresh tokens** never touch the Android device), you must configure a **Web application** OAuth client in Google Cloud Console.

## 1. Configure OAuth Consent Screen

1. Open Google Cloud Console → **APIs & Services → OAuth consent screen**.
2. Choose **External** (or **Internal** if using Google Workspace).
3. Enter App Name (`ULTRON AIRA`), user support email, and developer contact email.
4. While in **Testing** mode, add your own Google account under **Test users** so you can sign in immediately without waiting for Google verification.

## 2. Create a Web Application OAuth Client

1. Go to **APIs & Services → Credentials → Create Credentials → OAuth client ID**.
2. Application type: **Web application** (required for server-side callback exchange).
3. Name: `AIRA Cloud Backend (Staging)` (use a separate client for Production).
4. Under **Authorized redirect URIs**, add the **exact** Cloud Run callback URI:
   ```text
   https://<YOUR_AIRA_API_CLOUD_RUN_URL>/v1/oauth/google/callback
   ```
   > Example format only (replace with your real Terraform output `google_oauth_callback_uri`):
   > `https://aira-staging-api-xxxxxxxx-el.a.run.app/v1/oauth/google/callback`
5. Click **Create**.
   - Store the **Client ID** in the `GOOGLE_OAUTH_CLIENT_ID` env var on Cloud Run (`aira-api`).
   - Store the **Client Secret** ONLY in Google Cloud Secret Manager (`aira-<env>-google-oauth-client-secret`). **Never** put it in Android code, `.env` committed to Git, or chat messages.

## 3. Android Deep-Link Callback

After `aira-api` validates the Google callback, it redirects the browser back to your phone using:

```text
com.sara.assistant:/oauth2redirect?ticket=<ONE_TIME_2MIN_TICKET>
```

This matches the `<intent-filter>` declared in `app/src/main/AndroidManifest.xml` on `MainActivity` and is validated strictly by `CloudAuthManager.parseCallbackTicket()` before exchanging the ticket with your PKCE `code_verifier`.

## 4. Incremental Scopes & Google Verification Notes

AIRA uses **incremental authorization** so login stays lightweight:

| Feature | Google Scopes Requested | Sensitivity |
| --- | --- | --- |
| Sign-In (Default) | `openid`, `email`, `profile` | Basic (no sensitive review) |
| Drive (read-only) | `https://www.googleapis.com/auth/drive.readonly` | Restricted/Sensitive (Google review required for public users) |
| Calendar (read-only) | `https://www.googleapis.com/auth/calendar.readonly` | Sensitive |
| YouTube (read/analytics) | `youtube.readonly`, `yt-analytics.readonly` | Sensitive |
| YouTube Upload | `https://www.googleapis.com/auth/youtube.upload` | Sensitive (Sentinel approval required before publish) |
| Gmail (optional) | `gmail.readonly` / `gmail.send` | Restricted (security assessment required for public launch) |

> **Tip**: Start with `openid email profile` while testing. Add Drive/YouTube/Calendar scopes only after verifying basic Cloud sign-in works.

## 5. Social Connectors (Optional — Phase 2 Live Publishing)

- **Meta (Facebook Pages / Instagram Professional)**: Requires Meta App Review (`pages_manage_posts`, `instagram_content_publish`). Store `META_APP_SECRET` in Secret Manager (`aira-<env>-meta-app-secret`).
- **TikTok Content Posting API**: Unaudited apps are limited to drafts/private posts. Store `TIKTOK_CLIENT_SECRET` in Secret Manager (`aira-<env>-tiktok-client-secret`).
- Every external publish endpoint in `aira-api` enforces explicit approval (`enforcePublishApproval`) and mirrors Android's `Sentinel` approval gate.
