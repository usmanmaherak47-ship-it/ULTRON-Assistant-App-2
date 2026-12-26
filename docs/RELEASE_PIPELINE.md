# ULTRON / AIRA — Google AI Studio → GitHub → Signed APK → In-App OTA Pipeline

This document records the **actual verified state** of `usmanmaherak47-ship-it/ULTRON-Assistant-App-2`, the implemented automated pipeline, and the exact manual blockers that require owner action before production OTA updates can ship.

---

## 1. Verified Repository & Branch State (Live Inspection)

| Item | Verified Value |
|---|---|
| Repository | `https://github.com/usmanmaherak47-ship-it/ULTRON-Assistant-App-2` |
| Visibility | **Public** (`private: false`) — no GitHub token is needed in the APK |
| Default branch | **`main`** (HEAD `abb490ed`) |
| Existing branches on GitHub | `main`, `feature/aira-qa-foundation-01`, `feature/aira-permanent-memory-02` |
| Branch `feature/muse-mind-phase1` | **Does NOT exist on GitHub yet** |
| Local `.git` in AI Studio workspace | **Not present** (`fatal: not a git repository`) — external sync happens only via AI Studio's GitHub Push UI |
| Existing GitHub Releases | `v1.0.14.3` (latest, `ULTRON.apk`, `versionCode=29`, run `51839832395`), `v1.0.13` (`versionCode=25`), `v1.0.12`, `v1.0.10` |
| Application ID | `com.sara.assistant` (preserved across builds) |

### Signing Key Status (VERIFIED LIVE)

Verified via `apksigner verify --print-certs` and `keytool -list -v`:

| Artifact | Signer DN | Certificate SHA-256 |
|---|---|---|
| Published `v1.0.14.3/ULTRON.apk` (CI run `51839832395`) | `C=US, O=Android, CN=Android Debug` | `a6ab921375ad861a56986dae391982548c584976776a6b26ad8616e810c3a45b` |
| Published `v1.0.13/ULTRON.apk` (installed app) | `C=US, O=Android, CN=Android Debug` | `a6ab921375ad861a56986dae391982548c584976776a6b26ad8616e810c3a45b` |
| Published `v1.0.10/ULTRON.apk` | `C=US, O=Android, CN=Android Debug` | `a6ab921375ad861a56986dae391982548c584976776a6b26ad8616e810c3a45b` |
| Published `v1.0.12/app-debug.apk` (old CI run) | `C=US, O=Android, CN=Android Debug` | `65d2183783f1fa17db3221597cdf7ada17914d550671198d8d4d2b79b8e92e99` (different!) |
| AI Studio workspace `debug.keystore` | `CN=Android Debug, O=Android, C=US` | `f2be29a1197e130fb1a284b438367494dc42aaa1c76f33c15e5f572f1667d8eb` (different!) |

**Good news:** GitHub Actions secret `DEBUG_KEYSTORE_B64` is already configured and signed `v1.0.14.3` with the **exact same certificate** (`a6ab9213...`) as `v1.0.13` and `v1.0.10`, so GitHub CI APKs update cleanly over the installed app while preserving user data!
**Important:** AI Studio's local emulator preview keystore (`f2be29a1...`) is different, so never side-load an AI Studio debug APK over the GitHub/Termux-installed app. Always update the phone from **GitHub Releases / in-app Updater**. `.github/workflows/build-apk.yml` enforces strict certificate matching against `a6ab9213...` and refuses to generate a replacement key.

---

## 2. Google AI Studio Push Workflow & Branch Limitations

1. AI Studio's sandbox workspace does not expose a `.git` repository or GitHub credentials to the agent. Therefore, **the agent cannot push commits, create `feature/muse-mind-phase1`, or merge into `main` directly**.
2. Use AI Studio's **Push to GitHub** UI to sync workspace changes to your linked GitHub repository.
3. Verify which branch AI Studio targets before pushing:
   - By default, AI Studio pushes to the repo's linked/default branch (`main`).
   - If you want AI Studio changes isolated on `feature/muse-mind-phase1`, create that branch on GitHub from `main` (or your preferred baseline) and select it in AI Studio's GitHub sync settings if supported.
4. Both `main` and `feature/muse-mind-phase1` are wired in `.github/workflows/build-apk.yml` so pushes to either branch trigger **BETA prerelease** builds only — **never** overwriting the stable production release (`--latest`).
5. Never force-push or overwrite unpushed AI Studio changes.

---

## 3. Required Manual Setup in GitHub (One-Time)

### A. Upload the Original Signing Keystore to GitHub Secrets
On the Termux device/machine that built `v1.0.13` and `v1.0.10`:

```bash
# Verify it matches a6ab921375ad861a56986dae391982548c584976776a6b26ad8616e810c3a45b
keytool -list -v -keystore ~/.android/debug.keystore -storepass android -alias androiddebugkey | grep SHA256

# Encode to base64 (do NOT commit this file to git!)
base64 -w 0 ~/.android/debug.keystore > /tmp/ks.b64
```

Then in GitHub → **Settings → Secrets and variables → Actions → New repository secret**:
- `DEBUG_KEYSTORE_B64`: paste contents of `/tmp/ks.b64` (delete `/tmp/ks.b64` immediately after).
- *(Optional, for a future dedicated release keystore)*:
  - `RELEASE_KEYSTORE_B64`
  - `RELEASE_KEYSTORE_PASSWORD`
  - `RELEASE_KEY_ALIAS`
  - `RELEASE_KEY_PASSWORD`
  - `EXPECTED_CERT_SHA256` (only override after explicitly approving a key migration — changing keys requires users to back up data, uninstall once, and reinstall).

### B. Configure GitHub Workflow Permissions & Environment Protection
1. **Settings → Actions → General → Workflow permissions**: select **Read and write permissions**.
2. **Settings → Environments**: create an environment named **`production-release`** and enable **Required reviewers** (add yourself) so no Beta build can ever be promoted to Stable without your explicit approval.

---

## 4. Implemented Workflows

1. **`.github/workflows/build-apk.yml` (`Build, Verify & Release Beta APK`)**
   - Triggers: `push` to `main` or `feature/muse-mind-phase1`, `pull_request` to `main` (checks only, no release), and `workflow_dispatch`.
   - Job 1 (`checks`): runs `:app:testDebugUnitTest` and `:app:lintDebug`, uploads reports. Blocks release on any failure.
   - Job 2 (`build-and-release-beta`):
     - Restores signing keystore strictly from GitHub Secrets (`RELEASE_KEYSTORE_B64` or `DEBUG_KEYSTORE_B64`).
     - Verifies certificate SHA-256 against `EXPECTED_CERT_SHA256` / `a6ab9213...`. Stops immediately on missing or mismatched key.
     - Computes strictly monotonic `versionCode` from `app/build.gradle.kts` + highest `update.json` across existing GitHub Releases (baseline `29` from `v1.0.14.3`).
     - Compiles signed release APK (`:app:assembleRelease`).
     - Verifies `com.sara.assistant`, exact `versionCode`, `versionName`, and signing cert via `aapt2` and `apksigner`.
     - Computes SHA-256 checksum and generates `update.json` + `build-info.txt`.
     - Publishes as a GitHub **BETA prerelease** (`--prerelease --latest=false`).

2. **`.github/workflows/promote-stable.yml` (`Promote Beta to Stable Release`)**
   - Trigger: manual `workflow_dispatch` only, gated by the `production-release` environment and typing `PROMOTE`.
   - Downloads the **already-built** beta APK and `update.json` (never rebuilds untested code).
   - Re-verifies SHA-256 checksum, package ID, `versionCode`, and signer certificate fingerprint.
   - Rewrites `update.json` with `"channel": "stable"`, `"prerelease": false`, and publishes the **Stable** release (`--latest`).

---

## 5. `update.json` Manifest Schema

```json
{
  "schemaVersion": 1,
  "packageId": "com.sara.assistant",
  "channel": "beta",
  "versionName": "1.0.14.12",
  "versionCode": 38,
  "apkName": "ULTRON-1.0.14.12-beta.apk",
  "apkUrl": "https://github.com/usmanmaherak47-ship-it/ULTRON-Assistant-App-2/releases/download/v1.0.14.12-beta/ULTRON-1.0.14.12-beta.apk",
  "sha256": "<64-hex-sha256>",
  "sizeBytes": 6123456,
  "commitSha": "<40-hex-sha>",
  "releaseNotes": "...",
  "publishedAt": "2026-12-25T19:56:00Z",
  "prerelease": true,
  "minSdk": 26,
  "signerSha256": "a6ab921375ad861a56986dae391982548c584976776a6b26ad8616e810c3a45b"
}
```

---

## 6. In-App Updater (`Updater.kt` + `UpdateManifest.kt`)

No duplicate updater was created; the existing `Updater.kt` was upgraded to support:
- Channel selection inside **Settings → About → Update Channel** (`Beta` vs `Stable`).
- Permanent manifest lookup (`update.json`) with fallback for legacy releases (`v1.0.13` and older).
- Strict HTTPS GitHub host allowlist (blocks arbitrary URLs, `http://`, and userinfo spoofing).
- Mandatory SHA-256 verification before installing manifest-backed releases.
- Package ID (`com.sara.assistant`), monotonic `versionCode`, `minSdk`, and signing certificate compatibility checks.
- Live progress bar with cancel button.
- Clear explanation when Android requires **Install unknown apps** permission.
- User-confirmed installation only via Android's official `PackageInstaller` session (never silent installation).

---

## 7. Private Repository Security Design (If Repo Ever Becomes Private)

Currently `ULTRON-Assistant-App-2` is **public**, so no token is needed or embedded in the APK.

If you ever switch the repository to **private**, **do not** embed a GitHub PAT or secret in the APK. Instead:
1. Deploy a minimal HTTPS backend proxy (e.g., Cloud Run / Cloudflare Worker) holding a fine-grained read-only GitHub token (`Contents: Read`) strictly in server-side environment secrets.
2. Authenticate app users/devices before issuing short-lived pre-signed download URLs for `update.json` and the APK (or streaming the asset).
3. Keep SHA-256 + signing-certificate verification enabled inside `Updater.kt`.
