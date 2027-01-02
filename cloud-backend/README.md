# AIRA Cloud Backend (`aira-api` + `aira-dispatcher`)

Zero-dependency Node.js 22 native TypeScript backend built for **Google Cloud Run**, **Firestore**, **Cloud KMS**, **Secret Manager**, **Cloud Tasks**, and **Cloud Storage**.

## Local Testing (no GCP project required)
```bash
cd cloud-backend
npm test
```

## Local Development Server (in-memory store + local dev envelope encryption)
```bash
cd cloud-backend
npm start
# Health check: curl http://localhost:8080/health
```

> **Production Safety:** When `NODE_ENV=production`, the server refuses to run without `GCP_PROJECT_ID` and `KMS_KEY_RESOURCE` (no insecure in-memory fallback in production).
