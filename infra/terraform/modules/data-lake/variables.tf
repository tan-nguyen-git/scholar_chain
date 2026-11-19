variable "bucket_names" {
  description = "S3 bucket names keyed by logical role: raw, curated, graph, rag (core config storage.rawBucket, curatedBucket, graphBucket, ragBucket). Decided once in environments/<env>/naming.tf."
  type        = map(string)

  validation {
    condition     = toset(keys(var.bucket_names)) == toset(["raw", "curated", "graph", "rag"])
    error_message = "bucket_names must have exactly the keys raw, curated, graph and rag."
  }
}

variable "emr_log_bucket_name" {
  description = "Name of the separate EMR log bucket (naming.tf). EMR cluster logs only; SSE-S3, no encryption-header deny."
  type        = string
}

variable "emr_log_bucket_expiration_days" {
  description = "Days after which objects in the EMR log bucket expire."
  type        = number
  # Default 14: logs are read during or just after a run; evidence is copied
  # into the repository (docs/agent-runs) rather than kept only in S3.
  default = 14

  validation {
    condition     = var.emr_log_bucket_expiration_days >= 1 && var.emr_log_bucket_expiration_days <= 365
    error_message = "emr_log_bucket_expiration_days must be 1 to 365."
  }
}

variable "kms_key_arn" {
  description = "ARN of the environment customer-managed KMS key (identity module). Every object is encrypted with it (SSE-KMS)."
  type        = string
}

variable "versioning_status" {
  description = "Versioning status per bucket role (Enabled or Suspended). Reasons are in main.tf next to the default map in the environment root."
  type        = map(string)

  validation {
    condition     = alltrue([for k, v in var.versioning_status : contains(["raw", "curated", "graph", "rag"], k) && contains(["Enabled", "Suspended"], v)])
    error_message = "versioning_status keys must be bucket roles and values Enabled or Suspended."
  }
}

variable "force_destroy" {
  description = "Allow Terraform to delete non-empty buckets (every object and version). Only the ephemeral course environment may pass true, and only through its explicit cleanup_mode variable."
  type        = bool
  # Default false: a destroy of a non-empty bucket fails, so data is never
  # removed by accident. Deleting data is a human decision (docs/agents.md
  # section 7, data destruction).
  default = false
}

variable "noncurrent_version_expiration_days" {
  description = "Days after which a noncurrent (overwritten or deleted) object version is removed."
  type        = number
  # Default 7: long enough to undo a mistaken overwrite during a bounded run
  # week, short enough that committer temporary files and reruns do not
  # accumulate storage cost against the USD 25 ceiling. Persistent variant: 90.
  default = 7

  validation {
    condition     = var.noncurrent_version_expiration_days >= 1 && var.noncurrent_version_expiration_days <= 365
    error_message = "noncurrent_version_expiration_days must be 1 to 365."
  }
}

variable "abort_incomplete_multipart_days" {
  description = "Days after which an unfinished multipart upload is aborted and its parts removed."
  type        = number
  # Default 1: EMR and Spark write large objects in multipart uploads; a
  # failed job leaves invisible billed parts. One day is the lifecycle minimum.
  default = 1

  validation {
    condition     = var.abort_incomplete_multipart_days >= 1 && var.abort_incomplete_multipart_days <= 30
    error_message = "abort_incomplete_multipart_days must be 1 to 30."
  }
}

variable "scratch_expiration_days" {
  description = "Days after which objects under the Spark checkpoint and scratch prefixes of the curated bucket expire (finding B7)."
  type        = number
  # Default 3: checkpoints are run scratch (docs/spark-jobs.md section 2.6) and
  # are never read after the run ends; three days leaves time to inspect a
  # failed run. Without this rule every iteration's state stays forever
  # (Phase 11 finding B7).
  default = 3

  validation {
    condition     = var.scratch_expiration_days >= 1 && var.scratch_expiration_days <= 30
    error_message = "scratch_expiration_days must be 1 to 30."
  }
}

variable "scratch_prefixes" {
  description = "Curated-bucket key prefixes that hold run scratch only (Spark checkpoints). Objects under them expire after scratch_expiration_days."
  type        = list(string)
  # Default: "scratch/" is the recommended explicit checkpoint location
  # (pass checkpoint=s3://<curated bucket>/scratch/spark-checkpoint/run=<id>
  # to AnalyticsMain); "analytics/v1/_state/" is the default checkpoint
  # location when the Spark output root is the bucket root
  # (<out>/analytics/v1/_state/graph=<g>/run=<run>/checkpoint,
  # docs/spark-jobs.md line 138). S3 lifecycle filters match a literal prefix
  # only, so an output root below the bucket root needs its own entry here:
  # "runs/analytics/v1/_state/" covers the output root s3://<curated>/runs
  # used by the example in scripts/run-bounded-pipeline.sh (repair 1, C5-7).
  default = ["scratch/", "analytics/v1/_state/", "runs/analytics/v1/_state/"]

  validation {
    condition     = alltrue([for p in var.scratch_prefixes : can(regex("^[A-Za-z0-9._=/-]+/$", p))])
    error_message = "Each scratch prefix must be a literal key prefix ending in '/'."
  }
}

variable "log_expiration_days" {
  description = "Days after which EMR cluster logs (curated-bucket logs/emr/ prefix) expire. Application logs and rejected-record files under logs/v1/ never expire."
  type        = number
  # Default 30: covers the course timeline (due 2026-11-24/25) plus grading
  # questions; EMR logs that are phase evidence are copied into the
  # repository under target/ or docs/agent-runs, not kept only in S3.
  default = 30

  validation {
    condition     = var.log_expiration_days >= 1 && var.log_expiration_days <= 3650
    error_message = "log_expiration_days must be 1 to 3650."
  }
}
