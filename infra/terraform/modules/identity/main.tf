# Identity and encryption: one customer-managed KMS key, three secret records
# WITHOUT values (Anthropic key, Voyage key, services query token), and the
# least-privilege roles of the environment.
#
# Separation of duties
#   Runtime roles (ECS task execution, runtime task, loader task, EMR, Step
#   Functions, Neptune loader) touch data and never touch deployment APIs.
#   The deployment role has no DIRECT data, secret or key-plaintext grant, but
#   it can reach the runtime role's data access and the injected secret values
#   INDIRECTLY by registering a task definition and updating the service
#   (roles_deploy.tf; accepted residual, human decision D1).
#   Terraform apply itself is run by the human architect under their own
#   administrator identity outside agent sessions (docs/agents.md section 7);
#   that identity is deliberately not modelled here.

data "aws_partition" "current" {}
data "aws_caller_identity" "current" {}

locals {
  partition  = data.aws_partition.current.partition
  account_id = data.aws_caller_identity.current.account_id

  emr_log_bucket_arn = "arn:${local.partition}:s3:::${var.emr_log_bucket_name}"
  bucket_arns        = { for k, n in var.bucket_names : k => "arn:${local.partition}:s3:::${n}" }
  table_arns         = { for k, n in var.table_names : k => "arn:${local.partition}:dynamodb:${var.region}:${local.account_id}:table/${n}" }

  runtime_write_table_arns = [for k in var.runtime_write_table_keys : local.table_arns[k]]
  loader_write_table_arns  = [for k in var.loader_write_table_keys : local.table_arns[k]]
  emr_write_table_arns     = [for k in var.emr_write_table_keys : local.table_arns[k]]

  # S3 Vectors ARN format bucket/<b>/index/<i>: taken from the AWS service
  # authorization reference as remembered, UNVERIFIED in this offline session.
  vector_bucket_arn  = "arn:${local.partition}:s3vectors:${var.region}:${local.account_id}:bucket/${var.vector_bucket_name}"
  vector_index_arns  = [for i in var.vector_index_names : "${local.vector_bucket_arn}/index/${i}"]
  ecr_repository_arn = "arn:${local.partition}:ecr:${var.region}:${local.account_id}:repository/${var.ecr_repository_name}"
  ecs_cluster_arn    = "arn:${local.partition}:ecs:${var.region}:${local.account_id}:cluster/${var.ecs_cluster_name}"
  log_group_arn_base = "arn:${local.partition}:logs:${var.region}:${local.account_id}:log-group:${var.log_group_prefix}"

  neptune_enabled  = var.neptune_enabled
  neptune_data_arn = local.neptune_enabled ? "arn:${local.partition}:neptune-db:${var.region}:${local.account_id}:${var.neptune_cluster_resource_id}/*" : null

  bedrock_enabled = var.enable_bedrock && length(var.bedrock_model_arns) > 0

  via_s3        = "s3.${var.region}.amazonaws.com"
  via_dynamodb  = "dynamodb.${var.region}.amazonaws.com"
  via_secrets   = "secretsmanager.${var.region}.amazonaws.com"
  via_ecr       = "ecr.${var.region}.amazonaws.com"
  via_s3vectors = "s3vectors.${var.region}.amazonaws.com" # UNVERIFIED service host for kms:ViaService
}
