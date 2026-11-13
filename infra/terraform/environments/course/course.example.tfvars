# Example variable file for the course environment (spec module 13).
#
# PLACEHOLDERS ONLY. No secret, no account ID, no endpoint, no credential.
# Copy to a file outside the repository (or keep values in TF_VAR_* variables)
# and replace every placeholder. Secret VALUES never go in any variable file:
# the three Secrets Manager records (Anthropic key, Voyage key, services
# query token) are filled by the human after apply, outside Terraform.
#
# Use: terraform plan -var-file=<your copy>   (the human runs plan and apply)
# This file is not auto-loaded (it is not named *.auto.tfvars).

# ---- required at plan time (no default in variables.tf) -----------------

# 4-10 lowercase letters or digits; makes bucket names globally unique.
# FIXED for the life of the environment (plan.sh refuses a changed value).
name_suffix = "REPLACE-ME" # fails the validation on purpose until replaced

# Budget alert recipients (an address the human reads).
budget_alert_emails = ["REPLACE-WITH-YOUR-EMAIL"] # fails the validation on purpose until replaced

# Full 40-character lowercase Git SHA of the image pushed to ECR. Never
# "latest". Placeholder below fails the validation on purpose until replaced.
services_image_tag = "REPLACE-WITH-THE-40-CHARACTER-GIT-SHA"

# At least one explicit IAM user or role ARN that may assume the deployment
# role (MFA required; the account root is refused). Placeholder below fails
# the validation on purpose until replaced.
deployment_trusted_principal_arns = ["REPLACE-WITH-arn:aws:iam::<account id>:role/<your admin role>"]

# ---- recommended -----------------------------------------------------------

# allowed_account_ids = ["<your account id>"]   # set via TF_VAR_allowed_account_ids, not committed
#                                               # (the mutating scripts require it)

# ---- bounded defaults, shown explicitly (each matches variables.tf) -------

region      = "us-east-2"
environment = "course" # FIXED for the life of the environment

# Explicit cleanup mode (step a2): false keeps the bucket, table, Neptune and
# ECR safeguards. Cleanup = one apply with true, then the destroy, both run
# by the human (README, "Cleanup mode").
cleanup_mode = false

# Expensive resources stay off until a bounded run window.
enable_neptune       = false
enable_emr_mapreduce = false
enable_emr_spark     = false

# Neptune off procedure switches (README, "Neptune off procedure").
neptune_deletion_protection = true
neptune_skip_final_snapshot = false
# neptune_snapshot_window_id = "20261115a"   # required when enable_neptune = true

emr_instance_type               = "m5.xlarge"
emr_core_instance_count         = 2
emr_idle_timeout_seconds        = 1800
emr_interface_endpoint_services = ["elasticmapreduce"]
emr_max_busy_hours              = 5

services_desired_count    = 0
services_task_cpu         = 512
services_task_memory_mib  = 1024
services_cpu_architecture = "ARM64"

neptune_min_capacity_ncu      = 1
neptune_max_capacity_ncu      = 2.5
neptune_backup_retention_days = 1

dynamodb_max_read_request_units  = 100
dynamodb_max_write_request_units = 100
dynamodb_pitr_tables             = ["run_ledger", "evidence_bundle", "artifact_registry"]

vector_dimension       = 256
vector_distance_metric = "cosine"
vector_sse_type        = "aws:kms"
# UNVERIFIED principal: the human confirms it before the first apply.
vector_kms_indexing_principal = "indexing.s3vectors.amazonaws.com"

log_retention_days = 30

pipeline_step_timeout_seconds      = 7200
pipeline_execution_timeout_seconds = 14400

budget_limit_usd            = 25
budget_alert_thresholds_usd = [10, 15, 20]

kms_deletion_window_days    = 7
secret_recovery_window_days = 7

manage_ebs_encryption_by_default = false

bucket_versioning = {
  raw     = "Enabled"
  curated = "Enabled"
  graph   = "Enabled"
  rag     = "Enabled"
}

interface_endpoint_services  = []
aws_owned_s3_read_arns_extra = []
alarm_action_arns            = []
emr_busy_alarm_action_arns   = []
enable_bedrock               = false
