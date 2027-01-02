# AIRA Terraform Infrastructure

Declarative Google Cloud IaC for the optional AIRA Cloud Backend (`aira-api`, private `aira-dispatcher`, internal-only `aira-browser-worker`, Firestore Native, private Cloud Storage, Cloud KMS, Secret Manager containers, Cloud Tasks, and GitHub Actions Workload Identity Federation).

- Do **not** put secret values in `terraform.tfvars` or Terraform state.
- Full deployment guide: [`../../docs/AIRA_CLOUD_DEPLOYMENT.md`](../../docs/AIRA_CLOUD_DEPLOYMENT.md)
- Urdu phone setup guide: [`../../docs/AIRA_CLOUD_SETUP_URDU.md`](../../docs/AIRA_CLOUD_SETUP_URDU.md)
- Validation note: run `terraform init && terraform validate && terraform plan` in Google Cloud Shell or a workstation with Terraform installed (`terraform` CLI is not present in the build sandbox).
