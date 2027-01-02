output "artifact_registry_repository" {
  value       = "${var.region}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.aira.repository_id}"
  description = "Canonical Artifact Registry Docker path."
}

output "aira_api_url" {
  value       = google_cloud_run_v2_service.api.uri
  description = "Stage B: Set PUBLIC_BASE_URL and Android Cloud Backend URL to this exact HTTPS URL."
}

output "google_oauth_callback_uri" {
  value       = "${google_cloud_run_v2_service.api.uri}/v1/oauth/google/callback"
  description = "Stage B: Add this EXACT URI under Authorized redirect URIs in your Google Web OAuth client."
}

output "dispatcher_url" {
  value       = google_cloud_run_v2_service.dispatcher.uri
  description = "Stage B: Set DISPATCHER_URL on aira-dispatcher for strict OIDC audience validation."
}

output "browser_worker_url" {
  value       = google_cloud_run_v2_service.browser_worker.uri
  description = "Internal-only browser worker URL (not publicly reachable)."
}

output "workload_identity_provider" {
  value       = google_iam_workload_identity_pool_provider.github.name
  description = "Store as GitHub Actions variable GCP_WIF_PROVIDER."
}

output "deployer_service_account" {
  value       = google_service_account.deployer.email
  description = "Store as GitHub Actions variable GCP_DEPLOYER_SA."
}

output "kms_key_resource" {
  value = google_kms_crypto_key.oauth_tokens.id
}
