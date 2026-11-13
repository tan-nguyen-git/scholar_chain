variable "enabled" {
  description = "Create the Neptune cluster. Every resource in this module has count = enabled ? 1 : 0."
  type        = bool
  # Default false (human decision 6, STATE.md): Neptune Serverless bills its
  # minimum capacity every hour it exists, so it is created only for a short
  # load-and-query window and removed afterwards through the two-apply off
  # procedure (infra/terraform/README.md, "Neptune off procedure").
  default = false
}

variable "cluster_identifier" {
  description = "Neptune cluster identifier (from naming.tf). Lowercase letters, digits and hyphens."
  type        = string

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{0,62}$", var.cluster_identifier)) && !can(regex("--|-$", var.cluster_identifier))
    error_message = "cluster_identifier must start with a letter, use lowercase letters, digits and single hyphens, and be at most 63 characters."
  }
}

variable "subnet_ids" {
  description = "Private DATA subnet IDs (network module data_subnet_ids). At least two AZs."
  type        = list(string)

  validation {
    condition     = length(var.subnet_ids) >= 2
    error_message = "Neptune needs subnets in at least two AZs."
  }
}

variable "security_group_id" {
  description = "The neptune role security group (network module): ingress 8182 only from the runtime, app and batch groups."
  type        = string
}

variable "kms_key_arn" {
  description = "ARN of the environment customer-managed KMS key (storage encryption)."
  type        = string
}

variable "bulk_loader_role_arn" {
  description = "ARN of the identity module's neptune-s3-loader role, associated with the cluster so the bulk loader can read graph exports."
  type        = string
}

variable "engine_version" {
  description = "Neptune engine version. Serverless needs 1.2.0.1 or later."
  type        = string
  # Default 1.4.5.0: a 1.4 release, recalled from memory as current; NOT
  # verified offline (no AWS access in Phase 12). The human checks it with
  # the read-only call `aws neptune describe-db-engine-versions --engine
  # neptune` before the first apply and changes this value if needed.
  default = "1.4.5.0"
}

variable "parameter_group_family" {
  description = "Parameter group family matching engine_version."
  type        = string
  # Default neptune1.4: the family of the 1.4 engine line (UNVERIFIED offline,
  # checked together with engine_version).
  default = "neptune1.4"
}

variable "min_capacity_ncu" {
  description = "Neptune Serverless minimum capacity in Neptune Capacity Units (NCU)."
  type        = number
  # Default 1.0: the smallest value accepted as remembered (UNVERIFIED). The
  # minimum is billed every hour the cluster exists: about USD 0.16 per
  # NCU-hour (UNVERIFIED list price), so about USD 0.16 per hour, about USD
  # 3.9 per day idle. A 6-hour load-and-query window costs about USD 1.
  default = 1

  validation {
    condition     = var.min_capacity_ncu >= 1 && var.min_capacity_ncu <= 8 && floor(var.min_capacity_ncu * 2) == var.min_capacity_ncu * 2
    error_message = "min_capacity_ncu must be 1 to 8 in steps of 0.5."
  }
}

variable "max_capacity_ncu" {
  description = "Neptune Serverless maximum capacity in NCU."
  type        = number
  # Default 2.5: enough headroom for the bulk load of the bounded
  # 100,000-work graph and for single-user openCypher queries, while capping
  # the worst case at about USD 0.40 per hour (UNVERIFIED price). Raising it
  # is an expensive scale change (docs/agents.md section 7) and needs the
  # human's approval with a cost estimate. Validation caps it at 8.
  default = 2.5

  validation {
    condition     = var.max_capacity_ncu >= 1 && var.max_capacity_ncu <= 8 && floor(var.max_capacity_ncu * 2) == var.max_capacity_ncu * 2
    error_message = "max_capacity_ncu must be 1 to 8 in steps of 0.5 (higher needs a reviewed change of this bound)."
  }
}

variable "backup_retention_days" {
  description = "Automated backup retention in days."
  type        = number
  # Default 1: the minimum. The graph is rebuilt from the graph-bucket bulk
  # export (graph/v1/opencypher/...), so backups add little; one day keeps
  # one restore point for a mistaken load during the bounded run. Backup
  # storage up to the cluster size is free (UNVERIFIED). Persistent variant: 7.
  default = 1

  validation {
    condition     = var.backup_retention_days >= 1 && var.backup_retention_days <= 35
    error_message = "backup_retention_days must be 1 to 35."
  }
}

variable "deletion_protection" {
  description = "Neptune deletion protection. The environment root sets it from its own neptune_deletion_protection switch (independent of cleanup_mode, which also lifts it)."
  type        = bool
  # Default true: a delete fails until an apply turns it off (step 1 of the
  # Neptune off procedure).
  default = true
}

variable "skip_final_snapshot" {
  description = "Skip the final snapshot when the cluster is deleted."
  type        = bool
  # Default false: a delete keeps a final snapshot (billed storage, see the
  # README cost table) unless the environment root skips it (its own
  # neptune_skip_final_snapshot switch, or cleanup_mode).
  default = false
}

variable "final_snapshot_window_id" {
  description = "Short identifier of this load-and-query window, appended to the final snapshot name so every window's snapshot is unique. Required when the cluster is enabled and the final snapshot is not skipped."
  type        = string
  # No safe default: a fixed value would collide with the snapshot of an
  # earlier window (repair 1, S3-5). The environment root validates it.
  default = null

  validation {
    condition     = var.final_snapshot_window_id == null || can(regex("^[a-z0-9]{1,16}$", var.final_snapshot_window_id))
    error_message = "final_snapshot_window_id must be 1-16 lowercase letters or digits."
  }
}

variable "query_timeout_ms" {
  description = "Server-side query timeout (neptune_query_timeout parameter) in milliseconds."
  type        = number
  # Default 120000 (2 minutes): Neptune's documented default as remembered.
  # The client timeout neptune.queryTimeoutMs in the core configuration should
  # be lower so the client gives up first. Bounded at 10 minutes so a runaway
  # query cannot hold capacity (and cost) for long.
  default = 120000

  validation {
    condition     = var.query_timeout_ms >= 1000 && var.query_timeout_ms <= 600000
    error_message = "query_timeout_ms must be 1000 to 600000."
  }
}

variable "preferred_backup_window" {
  description = "Daily backup window (UTC)."
  type        = string
  # Default 07:00-08:00 UTC: night time in the US Central zone of the course.
  default = "07:00-08:00"
}
