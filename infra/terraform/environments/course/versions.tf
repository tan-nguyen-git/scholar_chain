# Pinned versions for the course environment.
# Terraform: 1.17.x (v1.17.2 observed installed on 2026-11-12, STATE.md).
# AWS provider: pinned to one exact version; the committed
# .terraform.lock.hcl pins the checksums of that version.
terraform {
  required_version = "~> 1.17.0"

  required_providers {
    aws = {
      source = "hashicorp/aws"
      # 6.73.0: the newest 6.x release resolved by `terraform init` on
      # 2026-11-12. Exact pin; upgrades are a reviewed change of this line and
      # of the lock file.
      version = "= 6.73.0"
    }
  }
}
