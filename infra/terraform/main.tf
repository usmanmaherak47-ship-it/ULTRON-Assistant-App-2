locals {
  prefix = "aira-${var.environment}"
  apis = [
    "run.googleapis.com",
    "firestore.googleapis.com",
    "secretmanager.googleapis.com",
    "cloudkms.googleapis.com",
    "cloudtasks.googleapis.com",
    "storage.googleapis.com",
    "artifactregistry.googleapis.com",
    "iamcredentials.googleapis.com",
    "logging.googleapis.com",
    "monitoring.googleapis.com"
  ]
  api_secrets = [
    "google-oauth-client-secret",
    "gemini-api-key",
    "openrouter-api-key",
    "meta-app-secret",
    "tiktok-client-secret"
  ]
  all_secrets = concat(local.api_secrets, ["browser-worker-token"])
}

resource "google_project_service" "enabled" {
  for_each           = toset(local.apis)
  service            = each.key
  disable_on_destroy = false
}

# Canonical Artifact Registry Docker repository (matches deploy-cloud-backend.yml)
resource "google_artifact_registry_repository" "aira" {
  location      = var.region
  repository_id = var.artifact_registry_repo
  description   = "AIRA Cloud Backend container images (${var.environment})"
  format        = "DOCKER"
  depends_on    = [google_project_service.enabled]
}

# Least-privilege Service Accounts (NO downloaded JSON keys!)
resource "google_service_account" "api" {
  account_id   = "${local.prefix}-api"
  display_name = "AIRA API (${var.environment})"
}

resource "google_service_account" "dispatcher" {
  account_id   = "${local.prefix}-dispatcher"
  display_name = "AIRA Task Dispatcher (${var.environment})"
}

resource "google_service_account" "browser_worker" {
  account_id   = "${local.prefix}-worker"
  display_name = "AIRA Browser Worker (${var.environment})"
}

resource "google_service_account" "deployer" {
  account_id   = "${local.prefix}-gh-deploy"
  display_name = "AIRA GitHub Actions Deployer (${var.environment})"
}

# Firestore Native Mode database (use SEPARATE GCP projects for staging vs production)
resource "google_firestore_database" "default" {
  name        = var.firestore_database_id
  location_id = var.region
  type        = "FIRESTORE_NATIVE"
  depends_on  = [google_project_service.enabled]
}

# Private Cloud Storage bucket for screenshots, artifacts & backups
resource "google_storage_bucket" "data" {
  name                        = "${var.project_id}-${local.prefix}-data"
  location                    = var.region
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  force_destroy               = false

  lifecycle_rule {
    action { type = "Delete" }
    condition { age = 30 }
  }
  depends_on = [google_project_service.enabled]
}

# Cloud KMS key ring & encryption key for per-user OAuth token bundles
resource "google_kms_key_ring" "vault" {
  name       = "${local.prefix}-vault"
  location   = var.region
  depends_on = [google_project_service.enabled]
}

resource "google_kms_crypto_key" "oauth_tokens" {
  name            = "oauth-tokens"
  key_ring        = google_kms_key_ring.vault.id
  rotation_period = "7776000s" # 90 days
}

# Empty Secret Manager secret containers (values added manually by owner — NEVER in Terraform state!)
resource "google_secret_manager_secret" "secrets" {
  for_each  = toset(local.all_secrets)
  secret_id = "${local.prefix}-${each.key}"
  replication {
    auto {}
  }
  depends_on = [google_project_service.enabled]
}

# Cloud Tasks queue for bounded asynchronous task dispatch
resource "google_cloud_tasks_queue" "tasks" {
  name     = "${local.prefix}-tasks"
  location = var.region
  rate_limits {
    max_dispatches_per_second = 5
    max_concurrent_dispatches = 4
  }
  retry_config {
    max_attempts = 3
    min_backoff  = "10s"
    max_backoff  = "300s"
  }
  depends_on = [google_project_service.enabled]
}

# ---------------- Runtime Least-Privilege IAM ----------------
resource "google_project_iam_member" "api_firestore" {
  project = var.project_id
  role    = "roles/datastore.user"
  member  = "serviceAccount:${google_service_account.api.email}"
}

resource "google_project_iam_member" "dispatcher_firestore" {
  project = var.project_id
  role    = "roles/datastore.user"
  member  = "serviceAccount:${google_service_account.dispatcher.email}"
}

resource "google_kms_crypto_key_iam_member" "api_kms" {
  crypto_key_id = google_kms_crypto_key.oauth_tokens.id
  role          = "roles/cloudkms.cryptoKeyEncrypterDecrypter"
  member        = "serviceAccount:${google_service_account.api.email}"
}

# aira-api only accesses API/OAuth/AI/connector secrets (NOT browser-worker-token)
resource "google_secret_manager_secret_iam_member" "api_secrets" {
  for_each  = toset(local.api_secrets)
  secret_id = google_secret_manager_secret.secrets[each.key].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.api.email}"
}

resource "google_secret_manager_secret_iam_member" "dispatcher_worker_token" {
  secret_id = google_secret_manager_secret.secrets["browser-worker-token"].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.dispatcher.email}"
}

resource "google_secret_manager_secret_iam_member" "worker_token" {
  secret_id = google_secret_manager_secret.secrets["browser-worker-token"].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.browser_worker.email}"
}

resource "google_storage_bucket_iam_member" "api_storage" {
  bucket = google_storage_bucket.data.name
  role   = "roles/storage.objectAdmin"
  member = "serviceAccount:${google_service_account.api.email}"
}

resource "google_cloud_tasks_queue_iam_member" "api_enqueue" {
  name     = google_cloud_tasks_queue.tasks.name
  location = var.region
  role     = "roles/cloudtasks.enqueuer"
  member   = "serviceAccount:${google_service_account.api.email}"
}

# Required so aira-api can enqueue Cloud Tasks minting an OIDC token as dispatcher SA
resource "google_service_account_iam_member" "api_act_as_dispatcher" {
  service_account_id = google_service_account.dispatcher.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.api.email}"
}

# ---------------- Deployer Least-Privilege IAM (NO Owner/Editor!) ----------------
resource "google_artifact_registry_repository_iam_member" "deployer_push" {
  location   = google_artifact_registry_repository.aira.location
  repository = google_artifact_registry_repository.aira.name
  role       = "roles/artifactregistry.writer"
  member     = "serviceAccount:${google_service_account.deployer.email}"
}

resource "google_project_iam_member" "deployer_run_admin" {
  project = var.project_id
  role    = "roles/run.admin"
  member  = "serviceAccount:${google_service_account.deployer.email}"
}

resource "google_service_account_iam_member" "deployer_act_as_api" {
  service_account_id = google_service_account.api.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.deployer.email}"
}

resource "google_service_account_iam_member" "deployer_act_as_dispatcher" {
  service_account_id = google_service_account.dispatcher.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.deployer.email}"
}

resource "google_service_account_iam_member" "deployer_act_as_worker" {
  service_account_id = google_service_account.browser_worker.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.deployer.email}"
}

# ---------------- Cloud Run Services ----------------

# Private aira-browser-worker (NOT publicly callable; requires IAM + X-Workstation-Token)
resource "google_cloud_run_v2_service" "browser_worker" {
  name     = "${local.prefix}-browser-worker"
  location = var.region
  ingress  = "INGRESS_TRAFFIC_INTERNAL_ONLY"

  template {
    service_account = google_service_account.browser_worker.email
    scaling {
      min_instance_count = 0
      max_instance_count = 1
    }
    timeout = "120s"
    containers {
      image = var.browser_worker_image
      ports {
        container_port = 8080
      }
      resources {
        limits = { cpu = "1", memory = "1Gi" }
      }
      env {
        name  = "NODE_ENV"
        value = "production"
      }
      env {
        name  = "ALLOW_BEARER_FALLBACK"
        value = "false"
      }
      env {
        name  = "MAX_SESSIONS"
        value = "1"
      }
      env {
        name = "WORKSTATION_API_TOKEN"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.secrets["browser-worker-token"].secret_id
            version = "latest"
          }
        }
      }
    }
  }
  depends_on = [google_project_service.enabled]
}

# Private aira-dispatcher (OIDC invoked by Cloud Tasks; sends X-Serverless-Authorization + X-Workstation-Token)
resource "google_cloud_run_v2_service" "dispatcher" {
  name     = "${local.prefix}-dispatcher"
  location = var.region
  ingress  = "INGRESS_TRAFFIC_ALL"

  template {
    service_account = google_service_account.dispatcher.email
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    timeout = "120s"
    dynamic "vpc_access" {
      for_each = var.enable_private_worker_vpc ? [1] : []
      content {
        network_interfaces {
          network    = var.vpc_network
          subnetwork = var.vpc_subnetwork
        }
        egress = "ALL_TRAFFIC"
      }
    }
    containers {
      image = var.dispatcher_image
      ports {
        container_port = 8080
      }
      resources {
        limits = { cpu = "1", memory = "512Mi" }
      }
      env { name = "NODE_ENV", value = "production" }
      env { name = "GCP_PROJECT_ID", value = var.project_id }
      env { name = "FIRESTORE_DATABASE_ID", value = var.firestore_database_id }
      env { name = "DISPATCHER_URL", value = var.dispatcher_public_url }
      env { name = "DISPATCHER_SERVICE_ACCOUNT", value = google_service_account.dispatcher.email }
      env { name = "BROWSER_WORKER_URL", value = google_cloud_run_v2_service.browser_worker.uri }
      env {
        name = "BROWSER_WORKER_TOKEN"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.secrets["browser-worker-token"].secret_id
            version = "latest"
          }
        }
      }
    }
  }
  depends_on = [google_project_service.enabled]
}

# Public HTTPS aira-api (scale-to-zero, conservative max instances)
resource "google_cloud_run_v2_service" "api" {
  name     = "${local.prefix}-api"
  location = var.region
  ingress  = "INGRESS_TRAFFIC_ALL"

  template {
    service_account = google_service_account.api.email
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    timeout = "60s"
    containers {
      image = var.api_image
      ports {
        container_port = 8080
      }
      resources {
        limits = { cpu = "1", memory = "512Mi" }
      }
      env { name = "NODE_ENV", value = "production" }
      env { name = "GCP_PROJECT_ID", value = var.project_id }
      env { name = "GCP_LOCATION", value = var.region }
      env { name = "FIRESTORE_DATABASE_ID", value = var.firestore_database_id }
      env { name = "GCS_BUCKET_NAME", value = google_storage_bucket.data.name }
      env { name = "KMS_KEY_RESOURCE", value = google_kms_crypto_key.oauth_tokens.id }
      env { name = "CLOUD_TASKS_QUEUE_PATH", value = google_cloud_tasks_queue.tasks.id }
      env { name = "DISPATCHER_URL", value = google_cloud_run_v2_service.dispatcher.uri }
      env { name = "DISPATCHER_SERVICE_ACCOUNT", value = google_service_account.dispatcher.email }
      env { name = "GOOGLE_OAUTH_CLIENT_ID", value = var.google_oauth_client_id }
      env { name = "PUBLIC_BASE_URL", value = var.public_base_url }
      env {
        name = "GOOGLE_OAUTH_CLIENT_SECRET"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.secrets["google-oauth-client-secret"].secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "GEMINI_API_KEY"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.secrets["gemini-api-key"].secret_id
            version = "latest"
          }
        }
      }
      dynamic "env" {
        for_each = var.enable_optional_secrets ? {
          OPENROUTER_API_KEY   = "openrouter-api-key"
          META_APP_SECRET      = "meta-app-secret"
          TIKTOK_CLIENT_SECRET = "tiktok-client-secret"
        } : {}
        content {
          name = env.key
          value_source {
            secret_key_ref {
              secret  = google_secret_manager_secret.secrets[env.value].secret_id
              version = "latest"
            }
          }
        }
      }
    }
  }
  depends_on = [google_project_service.enabled]
}

resource "google_cloud_run_v2_service_iam_member" "api_public" {
  name     = google_cloud_run_v2_service.api.name
  location = var.region
  role     = "roles/run.invoker"
  member   = "allUsers"
}

resource "google_cloud_run_v2_service_iam_member" "dispatcher_invoker" {
  name     = google_cloud_run_v2_service.dispatcher.name
  location = var.region
  role     = "roles/run.invoker"
  member   = "serviceAccount:${google_service_account.dispatcher.email}"
}

resource "google_cloud_run_v2_service_iam_member" "worker_invoker" {
  name     = google_cloud_run_v2_service.browser_worker.name
  location = var.region
  role     = "roles/run.invoker"
  member   = "serviceAccount:${google_service_account.dispatcher.email}"
}

# GitHub Actions Workload Identity Federation (restricted by repo + environment; NO JSON keys!)
resource "google_iam_workload_identity_pool" "github" {
  workload_identity_pool_id = "${local.prefix}-gh-pool"
  display_name              = "AIRA GitHub Actions (${var.environment})"
  depends_on                = [google_project_service.enabled]
}

resource "google_iam_workload_identity_pool_provider" "github" {
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-oidc"
  attribute_mapping = {
    "google.subject"        = "assertion.sub"
    "attribute.repository"  = "assertion.repository"
    "attribute.environment" = "assertion.environment"
  }
  attribute_condition = "assertion.repository == '${var.github_repository}' && assertion.environment == '${var.environment}'"
  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

resource "google_service_account_iam_member" "gh_wif_binding" {
  service_account_id = google_service_account.deployer.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.repository/${var.github_repository}"
}
