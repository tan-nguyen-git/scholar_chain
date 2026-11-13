# Module-level provider requirement. The exact provider version is pinned once,
# in the root module of each environment (environments/<env>/versions.tf) and in
# its committed .terraform.lock.hcl. Modules state only the lower bound they need.
terraform {
  required_version = ">= 1.10.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = ">= 6.0.0"
    }
  }
}
