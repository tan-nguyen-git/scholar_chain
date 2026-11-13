# Module-level provider requirement. The exact provider version is pinned once,
# in the root module of each environment (environments/<env>/versions.tf) and in
# its committed .terraform.lock.hcl. Modules state only the lower bound they need.
# The S3 Vectors resources are checked against the pinned provider (= 6.73.0)
# by `terraform validate` in environments/course.
terraform {
  required_version = ">= 1.10.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = ">= 6.0.0"
    }
  }
}
