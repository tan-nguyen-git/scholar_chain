provider "aws" {
  region = var.region

  # Optional guard against applying to the wrong account. Supplied by the
  # human at plan time (TF_VAR_allowed_account_ids); never committed, so no
  # 12-digit literal is in the repository. null disables the guard.
  allowed_account_ids = var.allowed_account_ids

  # Required tags on every taggable resource (spec line 1768).
  default_tags {
    tags = local.required_tags
  }
}
