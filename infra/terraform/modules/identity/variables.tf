variable "name_prefix" {
  description = "Resource name prefix, for example scholarchain-course."
  type        = string
}

variable "environment" {
  description = "Environment name, for example course. Used in tag conditions."
  type        = string
}

variable "region" {
  description = "AWS Region. Used to build resource ARNs and kms:ViaService values."
  type        = string
}

# ------------------------------------------------------------------ names
# Every name below is decided once in the environment root (naming.tf) and is
# reused by the data, compute and workflow modules of steps a2 and a3, so IAM
# grants point at exactly the resources those modules will create.

variable "bucket_names" {
  description = "S3 bucket names keyed by logical role: raw, curated, graph, rag (core config storage.*Bucket)."
  type        = map(string)

  validation {
    condition     = alltrue([for k in ["raw", "curated", "graph", "rag"] : contains(keys(var.bucket_names), k)])
    error_message = "bucket_names must contain raw, curated, graph and rag."
  }
}

variable "emr_log_bucket_name" {
  description = "Name of the separate EMR log bucket (naming.tf). The EMR instance role may write only to it for cluster logs."
  type        = string
}

variable "table_names" {
  description = "DynamoDB table names keyed by logical role (the eight core operational tables plus analytics)."
  type        = map(string)
}

variable "runtime_write_table_keys" {
  description = "Keys of table_names the runtime may write (PutItem, UpdateItem). All tables are readable by the runtime."
  type        = list(string)
}

variable "loader_write_table_keys" {
  description = "Keys of table_names the loader tasks may write."
  type        = list(string)
}

variable "emr_write_table_keys" {
  description = "Keys of table_names the EMR jobs may write (provenance and match-cache records)."
  type        = list(string)
}

variable "vector_bucket_name" {
  description = "S3 Vectors vector bucket name (core config s3Vectors.vectorBucket)."
  type        = string
}

variable "vector_index_names" {
  description = "S3 Vectors index names the runtime queries and the loader populates."
  type        = list(string)
}

variable "ecr_repository_name" {
  description = "ECR repository name of the services image."
  type        = string
}

variable "ecs_cluster_name" {
  description = "ECS cluster name."
  type        = string
}

variable "log_group_prefix" {
  description = "CloudWatch log group name prefix, for example /scholarchain/course. No trailing slash."
  type        = string

  validation {
    condition     = can(regex("^/[A-Za-z0-9/_.-]*[A-Za-z0-9_.-]$", var.log_group_prefix))
    error_message = "log_group_prefix must start with / and must not end with /."
  }
}

variable "run_events_queue_name" {
  description = "SQS queue the Step Functions role may send run-outcome records to (step a3 workflow module)."
  type        = string
}

variable "metrics_namespace" {
  description = "CloudWatch custom metrics namespace the workloads may publish to."
  type        = string
  # Default "ScholarChain": one namespace for every custom metric, so the
  # PutMetricData grant (which cannot be resource-scoped) is limited by a
  # namespace condition instead.
  default = "ScholarChain"
}

variable "emr_aws_owned_s3_read_arns" {
  description = "AWS-owned S3 object ARNs (arn:<partition>:s3:::<bucket>/*) the EMR instance role may read with s3:GetObject at bootstrap. The environment root passes the same merged list the S3 gateway endpoint policy admits."
  type        = list(string)
  # No default (repair 2, A-R3): the root passes one merged list (naming.tf
  # defaults plus var.aws_owned_s3_read_arns_extra) to both the network
  # module's endpoint policy and this role, so a bucket the human adds is
  # admitted by both. Read-only GetObject on named bucket object paths only.

  validation {
    condition     = length(var.emr_aws_owned_s3_read_arns) > 0 && alltrue([for a in var.emr_aws_owned_s3_read_arns : can(regex("^arn:aws[a-z-]*:s3:::[a-z0-9][a-z0-9.-]+[a-z0-9]/\\*$", a))])
    error_message = "emr_aws_owned_s3_read_arns must be non-empty, and each entry must be arn:<partition>:s3:::<bucket>/* (no wildcard in the bucket name)."
  }
}

variable "neptune_enabled" {
  description = "Whether the Neptune cluster exists. Decides at plan time whether the runtime read-only and loader neptune-db statements are added."
  type        = bool
  # Default false (0 grants). A separate boolean is used because the cluster
  # resource ID is only known after apply; a plan-time decision cannot depend
  # on an unknown value. Step a2 passes var.enable_neptune here.
  default = false

  validation {
    condition     = !var.neptune_enabled || var.neptune_cluster_resource_id != null
    error_message = "neptune_enabled = true needs neptune_cluster_resource_id (the Neptune module output)."
  }
}

variable "neptune_cluster_resource_id" {
  description = "Neptune cluster resource ID (cluster-XXXX), the Neptune module output. null while Neptune is disabled; then no Neptune data-plane permission is granted to anyone."
  type        = string
  # Default null (0 grants). Granting neptune-db on a wildcard cluster
  # instead would violate the no-wildcard rule.
  default = null
}

variable "vector_kms_indexing_principal" {
  description = "Service principal of S3 Vectors background indexing that needs kms:Decrypt on the environment key when the vector bucket uses SSE-KMS. null removes the key-policy statement."
  type        = string
  # No default (repair 1, IAM-5 and human decision D11): the single source of
  # the value is the environment root variable vector_kms_indexing_principal,
  # so a correction is made in one place. UNVERIFIED offline; the human
  # confirms it against AWS documentation before the first apply.
  nullable = true
}

# ------------------------------------------------------------ encryption

variable "kms_deletion_window_days" {
  description = "Waiting period before the environment KMS key is deleted after a destroy."
  type        = number
  # Default 7: the AWS minimum. The course environment is ephemeral and
  # cleanup should finish quickly; during the 7 days the key can still be
  # cancelled from deletion. The persistent variant uses 30 (the maximum).
  default = 7

  validation {
    condition     = var.kms_deletion_window_days >= 7 && var.kms_deletion_window_days <= 30
    error_message = "kms_deletion_window_days must be between 7 and 30."
  }
}

variable "secret_recovery_window_days" {
  description = "Recovery window for the API key secrets after a destroy."
  type        = number
  # Default 7: the AWS minimum non-zero window. 0 (force delete) is refused so
  # a mistaken cleanup can be undone; persistent variant uses 30.
  default = 7

  validation {
    condition     = var.secret_recovery_window_days >= 7 && var.secret_recovery_window_days <= 30
    error_message = "secret_recovery_window_days must be between 7 and 30 (0 is not allowed)."
  }
}

# ------------------------------------------------------------- providers

variable "enable_bedrock" {
  description = "Grant bedrock:InvokeModel on bedrock_model_arns to the runtime and loader roles."
  type        = bool
  # Default false: Bedrock quotas on the course account are 0 and the
  # instructor approved Anthropic and Voyage instead (carried-constraints.md
  # section 3). The switch stays so Bedrock can be used if quotas arrive.
  default = false
}

variable "bedrock_model_arns" {
  description = "Exact foundation-model or inference-profile ARNs to allow when enable_bedrock is true. Must be explicit; no wildcard."
  type        = list(string)
  # Default [] (0 models): model ids are chosen by rag-engineer and confirmed
  # against the Bedrock console by the human before enabling.
  default = []

  validation {
    condition     = alltrue([for a in var.bedrock_model_arns : can(regex("^arn:[a-z-]+:bedrock:", a)) && !can(regex("\\*", a))])
    error_message = "bedrock_model_arns must be explicit Bedrock ARNs without '*'."
  }
}

# ------------------------------------------------------------ deployment

variable "deployment_trusted_principal_arns" {
  description = "IAM user or role ARNs allowed to assume the deployment role (MFA always required). At least one; the account root is refused."
  type        = list(string)
  # No default (repair 1, IAM-4 and human decision D2): the human architect
  # names their own IAM user or role at plan time. An account-root principal
  # would let any account principal with a broad sts:AssumeRole assume it.

  validation {
    condition = length(var.deployment_trusted_principal_arns) >= 1 && alltrue([
      for a in var.deployment_trusted_principal_arns :
      can(regex("^arn:aws[a-z-]*:iam::[0-9]{12}:(user|role)/[A-Za-z0-9+=,.@_/-]+$", a))
    ])
    error_message = "deployment_trusted_principal_arns needs at least one explicit IAM user or role ARN; the account root is refused."
  }
}
