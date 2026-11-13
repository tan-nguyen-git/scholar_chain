# Remote state: DESIGN ONLY, not created in Phase 12 (human decision 4,
# STATE.md). Until the human creates the bootstrap below, this root uses the
# default local backend; the state file is git-ignored (.gitignore lines for
# Terraform state) and agents are denied reading it.
#
# Design (see infra/terraform/README.md, "Remote state"):
#   - A separate bootstrap root (not this one) creates ONE S3 bucket for state,
#     with versioning, SSE-KMS, public-access block, TLS-only bucket policy,
#     and prevent_destroy. Its name follows the same rules as every other name
#     (no 12-digit token, no 'amazonaws').
#   - Locking uses the S3 backend's native lock file (use_lockfile = true,
#     available since Terraform 1.10), so no DynamoDB lock table is needed.
#   - One state key per environment: scholarchain/<environment>/terraform.state
#   - The backend block is then added here, with bucket, key and region given
#     at init time through -backend-config so no account-specific value is
#     committed:
#
#     terraform {
#       backend "s3" {
#         use_lockfile = true
#         encrypt      = true
#       }
#     }
#
#     terraform init -backend-config=bucket=<state bucket> \
#                    -backend-config=key=scholarchain/course/terraform.state \
#                    -backend-config=region=us-east-2 \
#                    -backend-config=kms_key_id=<alias>
