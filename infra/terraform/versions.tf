terraform {
  required_version = ">= 1.6.0"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.0"
    }
  }

  # Recommended: isolate Terraform state per environment in separate GCS buckets.
  # Uncomment after creating a state bucket in the target GCP project:
  # backend "gcs" {
  #   bucket = "YOUR_PROJECT_ID-aira-tfstate"
  #   prefix = "aira/staging"
  # }
}

provider "google" {
  project = var.project_id
  region  = var.region
}
