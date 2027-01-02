variable "project_id" {
  type        = string
  description = "Google Cloud Project ID (explicitly supplied by owner; use SEPARATE projects for staging and production)."
}

variable "region" {
  type        = string
  default     = "asia-south1"
  description = "Google Cloud region for Artifact Registry, Cloud Run, Cloud Tasks, GCS, and KMS."
}

variable "environment" {
  type        = string
  default     = "staging"
  description = "Environment name: staging or production."
  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment must be either 'staging' or 'production'."
  }
}

variable "firestore_database_id" {
  type        = string
  default     = "(default)"
  description = "Firestore Native database ID (use separate GCP projects for staging vs production)."
}

variable "github_repository" {
  type        = string
  default     = "usmanmaherak47-ship-it/ULTRON-Assistant-App-2"
  description = "GitHub repository allowed to deploy via Workload Identity Federation."
}

variable "artifact_registry_repo" {
  type        = string
  default     = "aira"
  description = "Canonical Artifact Registry Docker repository ID (must match deploy-cloud-backend.yml)."
}

variable "api_image" {
  type        = string
  description = "Artifact Registry image URI for aira-api."
}

variable "dispatcher_image" {
  type        = string
  description = "Artifact Registry image URI for aira-dispatcher."
}

variable "browser_worker_image" {
  type        = string
  description = "Artifact Registry image URI for aira-browser-worker."
}

variable "google_oauth_client_id" {
  type        = string
  default     = ""
  description = "Stage B: Public Web Application OAuth Client ID (NOT the secret)."
}

variable "public_base_url" {
  type        = string
  default     = ""
  description = "Stage B: Exact HTTPS base URL of the deployed aira-api Cloud Run service."
}

variable "dispatcher_public_url" {
  type        = string
  default     = ""
  description = "Stage B: Exact HTTPS URL of aira-dispatcher used as strict OIDC audience."
}

variable "enable_optional_secrets" {
  type        = bool
  default     = false
  description = "Mount optional OpenRouter, Meta, and TikTok secrets into aira-api once secret versions exist."
}

variable "enable_private_worker_vpc" {
  type        = bool
  default     = false
  description = "Enable Direct VPC Egress from aira-dispatcher to reach INGRESS_TRAFFIC_INTERNAL_ONLY browser worker."
}

variable "vpc_network" {
  type        = string
  default     = "default"
  description = "VPC network for Direct VPC Egress when enable_private_worker_vpc is true."
}

variable "vpc_subnetwork" {
  type        = string
  default     = "default"
  description = "VPC subnetwork (must have Private Google Access enabled) when enable_private_worker_vpc is true."
}

variable "budget_amount_usd" {
  type        = number
  default     = 10
  description = "Monthly budget alert threshold reference in USD (alert notification only, NOT a hard spending cap)."
}
