# AIRA Remote Cloud Workstation Backend

Deployable isolated Linux + Playwright Chromium server for ULTRON's `RemoteWorkstationProvider`.

> **Status:** Scaffold ready. **Not deployed automatically.** Until hosted behind HTTPS and configured inside ULTRON **Connections Hub**, the Android app truthfully reports `REMOTE WORKSTATION: NOT_CONFIGURED`.

## Deploy Steps
1. Copy `.env.example` to `.env` and set a strong random `WORKSTATION_API_TOKEN` (>= 16 chars).
2. Run `docker compose up --build -d` on a secure Linux VPS/host.
3. Place an HTTPS reverse proxy (Caddy/Nginx + TLS) in front of `127.0.0.1:8787`.
4. Open **ULTRON > Connections Hub > Workstation** and enter the HTTPS URL and Bearer token (stored encrypted in Android Keystore `SecureVault`).
