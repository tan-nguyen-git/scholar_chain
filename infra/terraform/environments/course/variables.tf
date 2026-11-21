variable "region" {
  description = "The one AWS Region of the environment."
  type        = string
  # Default us-east-2: the human's decision of 2026-11-12 (carried-constraints.md
  # section 5), replacing the earlier us-east-1. Every regional resource and ARN
  # derives from this one variable.
  default = "us-east-2"

  validation {
    condition     = can(regex("^[a-z]{2}(-gov)?-[a-z]+-[0-9]$", var.region))
    error_message = "region must look like us-east-2."
  }

  # The AWS-owned EMR bucket names in naming.tf (aws157-instance-data-*,
  # aws157-logs-prod-*) were checked against the AWS page (read in a browser by
  # the orchestrator on 2026-11-18) for us-east-2 only and
  # differ in other regions. Widen this list only after re-verifying them.
  validation {
    condition     = contains(["us-east-2"], var.region)
    error_message = "region must be us-east-2: the AWS-owned EMR bucket names in naming.tf were checked against the AWS page (read in a browser by the orchestrator on 2026-11-18) for that Region only."
  }
}

variable "environment" {
  description = "Environment name. course is the one bounded, ephemeral environment."
  type        = string
  # Default "course": human decision 3 (one bounded ephemeral environment).
  default = "course"

  validation {
    condition     = can(regex("^[a-z][a-z0-9]{1,11}$", var.environment))
    error_message = "environment must be 2-12 lowercase letters or digits, starting with a letter."
  }
}

variable "name_suffix" {
  description = "Short suffix that makes the S3 bucket names globally unique without using the account ID. Chosen by the human at plan time (TF_VAR_name_suffix). FIXED for the life of the environment: plan.sh and cleanup.sh refuse a value that differs from the applied one."
  type        = string
  # No default: S3 bucket names are global, and a committed suffix could
  # already be taken. 4-10 lowercase letters or digits, so it can never be a
  # 12-digit token (Phase 11 human decision 16). A changed value would
  # replace every bucket: the bucket sub-resources (public-access block,
  # policy, encryption, versioning, lifecycle) are destroyed first and the
  # non-empty bucket delete then fails, leaving the live buckets unprotected
  # (repair 1, S3-3). Hence the sticky check in the scripts.

  validation {
    condition     = can(regex("^[a-z0-9]{4,10}$", var.name_suffix))
    error_message = "name_suffix must be 4-10 lowercase letters or digits."
  }
}

variable "owner" {
  description = "Owner tag value (a role name, not a personal email)."
  type        = string
  # Default "human-architect": the role that applies and pays; avoids putting
  # personal data in tags.
  default = "human-architect"
}

variable "cost_center" {
  description = "CostCenter tag value."
  type        = string
  # Default "course-project": the single cost bucket the USD 25 ceiling covers.
  default = "course-project"
}

variable "allowed_account_ids" {
  description = "If set, the provider refuses to run against any other account. Supplied at plan time, never committed."
  type        = list(string)
  # Default null (guard off): the account ID must not be committed. The human
  # is expected to set it through TF_VAR_allowed_account_ids before planning.
  default = null
}

# ------------------------------------------------------------ foundation

variable "budget_alert_emails" {
  description = "Budget alert recipients. Supplied at plan time (TF_VAR_budget_alert_emails); not committed."
  type        = list(string)
  # Sensitive (round 4, A3-4): the plan shows "(sensitive value)", so a saved
  # plan log copied into the repository does not carry a personal address.
  sensitive = true
  # No default: see modules/foundation/variables.tf.
}

variable "budget_limit_usd" {
  description = "AWS Budgets limit in USD (notification only)."
  type        = number
  # Default 25: the project ceiling (carried-constraints.md section 1).
  default = 25
}

variable "budget_alert_thresholds_usd" {
  description = "ACTUAL-spend alert thresholds in USD."
  type        = list(number)
  # Default 10, 15, 20: the instructor's alert points.
  default = [10, 15, 20]
}

variable "activate_cost_allocation_tags" {
  description = "Activate cost-allocation tag keys in Billing."
  type        = bool
  # Default false: tag keys must exist on billed resources first (see module).
  default = false
}

# --------------------------------------------------------------- network

variable "vpc_cidr" {
  description = "VPC IPv4 CIDR."
  type        = string
  # Default 10.40.0.0/16: see modules/network/variables.tf.
  default = "10.40.0.0/16"
}

variable "az_count" {
  description = "Number of AZs."
  type        = number
  # Default 2: spec minimum; extra AZs add no cost without interface endpoints.
  default = 2
}

variable "interface_endpoint_services" {
  description = "Interface VPC endpoints to create (standing hourly cost)."
  type        = list(string)
  # Default [] (0): about USD 7 per endpoint per AZ per month (UNVERIFIED
  # price), unaffordable as a standing cost under the USD 25 ceiling.
  default = []
}

# -------------------------------------------------------------- identity

variable "enable_bedrock" {
  description = "Grant Bedrock InvokeModel on bedrock_model_arns."
  type        = bool
  # Default false: Bedrock quotas are 0; Anthropic and Voyage are used instead.
  default = false
}

variable "bedrock_model_arns" {
  description = "Explicit Bedrock model or inference-profile ARNs (no wildcard)."
  type        = list(string)
  # Default [] (0 models).
  default = []
}

variable "deployment_trusted_principal_arns" {
  description = "IAM user or role ARNs that may assume the deployment role (MFA always required). At least one; supplied at plan time (TF_VAR_deployment_trusted_principal_arns), never committed."
  type        = list(string)
  # No default (repair 1, IAM-4, human decision D2): no account-root
  # fallback. The module validates the ARN form and refuses the root.
}

variable "vector_kms_indexing_principal" {
  description = "Service principal of S3 Vectors background indexing, allowed kms:Decrypt on the environment key for this vector bucket only (when vector_sse_type is aws:kms)."
  type        = string
  # Default "indexing.s3vectors.amazonaws.com": recalled from the S3 Vectors
  # encryption guide, UNVERIFIED offline. Single source (repair 1, IAM-5,
  # human decision D11): the human confirms the principal, whether kms:Decrypt
  # alone is enough, and whether the vector bucket's PrincipalAccount deny
  # affects it, against AWS documentation BEFORE the first apply. If it is
  # wrong, correct it here or set vector_sse_type = "AES256" (which drops
  # the statement).
  default = "indexing.s3vectors.amazonaws.com"

  validation {
    condition     = can(regex("^[a-z0-9.-]+\\.amazonaws\\.com$", var.vector_kms_indexing_principal))
    error_message = "vector_kms_indexing_principal must be an AWS service principal (<name>.amazonaws.com)."
  }
}

variable "kms_deletion_window_days" {
  description = "KMS key deletion waiting period."
  type        = number
  # Default 7: AWS minimum, ephemeral environment. Persistent variant: 30.
  default = 7
}

variable "secret_recovery_window_days" {
  description = "Secrets Manager recovery window."
  type        = number
  # Default 7: AWS minimum non-zero window. Persistent variant: 30.
  default = 7
}

# ------------------------------------------------------- cleanup (step a2)

variable "cleanup_mode" {
  description = "Explicit cleanup mode of the ephemeral course environment. true removes the Terraform deletion safeguards (bucket and vector-bucket force_destroy, DynamoDB and Neptune deletion protection, the Neptune final snapshot, ECR force_delete) so a later destroy can remove them. Set only by the human, only for cleanup."
  type        = bool
  # Default false: buckets, tables, Neptune and the ECR repository keep
  # their safeguards. NOT every store is protected by Terraform (repair 1,
  # S3-2): the five S3 Vectors indexes are deleted by any destroy or
  # replacement of the vector bucket regardless of force_destroy; their guard
  # is the plan.sh refusal (human decision D4). Cleanup is two steps, both
  # run by the human outside agent sessions: an apply with
  # TF_VAR_cleanup_mode=true (cleanup.sh step 1 allows only safeguard
  # updates), then the destroy. The persistent variant has no such variable.
  default = false
}

# ---------------------------------------------------- data lake (step a2)

variable "bucket_versioning" {
  description = "Versioning status per data-lake bucket role."
  type        = map(string)
  # Defaults, one decision per bucket (all Enabled):
  #   raw     Enabled: raw snapshots are the source of truth; an accidental
  #           overwrite stays recoverable only for noncurrent_version_expiration_days
  #           (default 7, the same rule as every bucket; round 4, C-6). Copy a
  #           snapshot elsewhere or raise the window for longer protection.
  #   curated Enabled: protects curated outputs, reports and logs from a
  #           committer or rerun overwrite; EMR committers delete temporary
  #           files, so noncurrent versions expire after 7 days (data-lake
  #           module) to bound the cost.
  #   graph   Enabled: bulk-load exports and vector index specifications are
  #           written if-absent; a version history shows any overwrite.
  #   rag     Enabled: semantic-context text and runtime audit objects are
  #           evidence; versions keep an overwritten audit object.
  default = {
    raw     = "Enabled"
    curated = "Enabled"
    graph   = "Enabled"
    rag     = "Enabled"
  }
}

# ----------------------------------------------------- DynamoDB (step a2)

variable "analytics_table_name" {
  description = "Override of the analytics serving table name. null uses <name_prefix>-analytics, i.e. scholarchain-course-analytics (human decision D8)."
  type        = string
  # Default null: the environment-scoped name scholarchain-course-analytics
  # (human decision D8). The Spark LoadNames placeholder is
  # "scholarchain-analytics"; spark-engineer must make the name settable
  # (open cross-owner item). Setting this override to the placeholder is the
  # stop-gap without a code change.
  default = null

  # Repair 1 (F9): the name rules are enforced HERE (the check block in
  # naming.tf only warns): the core table grammar, no standalone 12-digit
  # token, no "amazonaws".
  validation {
    condition = var.analytics_table_name == null || (
      can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{2,254}$", var.analytics_table_name)) &&
      !can(regex("(^|[^0-9])[0-9]{12}([^0-9]|$)", var.analytics_table_name)) &&
      !can(regex("amazonaws", var.analytics_table_name))
    )
    error_message = "analytics_table_name must follow [A-Za-z0-9][A-Za-z0-9._-]{2,254} and contain no standalone 12-digit token and no 'amazonaws' (Phase 11 human decision 16)."
  }
}

variable "dynamodb_pitr_tables" {
  description = "Table roles with point-in-time recovery."
  type        = list(string)
  # Default: the three audit tables (reason in modules/dynamodb/variables.tf).
  default = ["run_ledger", "evidence_bundle", "artifact_registry"]
}

variable "dynamodb_max_read_request_units" {
  description = "On-demand maximum read request units per second, per table."
  type        = number
  # Default 100 (repair 1, C5-4; was 1000): reason and runaway cost in
  # modules/dynamodb/variables.tf.
  default = 100
}

variable "dynamodb_max_write_request_units" {
  description = "On-demand maximum write request units per second, per table."
  type        = number
  # Default 100 (repair 1, C5-4; was 1000): about 17 minutes for 10^5 items
  # of at most 1 KB per table; runaway ceiling about USD 0.27 per hour per
  # table with reads, about USD 2.43 per hour for all nine (UNVERIFIED).
  default = 100
}

# ------------------------------------------------------ Neptune (step a2)

variable "enable_neptune" {
  description = "Create the Neptune Serverless cluster (and grant the runtime and loader roles access to it)."
  type        = bool
  # Default false: human decision 6. Turn on only for a short load-and-query
  # window; the minimum capacity bills every hour the cluster exists.
  default = false
}

variable "neptune_deletion_protection" {
  description = "Neptune deletion protection, independent of cleanup_mode (which also lifts it)."
  type        = bool
  # Default true (repair 1, human decision D3). Neptune off procedure, both
  # applies by the human: (1) plan and apply with
  # TF_VAR_neptune_deletion_protection=false (an in-place update only);
  # (2) plan with TF_VAR_enable_neptune=false and plan.sh
  # --approve-neptune-teardown <cluster identifier>, then apply. README,
  # "Neptune off procedure".
  default = true
}

variable "neptune_skip_final_snapshot" {
  description = "Skip the Neptune final snapshot when the cluster is deleted (cleanup_mode also skips it)."
  type        = bool
  # Default false (repair 1, S3-5): turning Neptune off keeps a final
  # snapshot named <cluster>-final-<neptune_snapshot_window_id> (billed
  # storage; deleting it later is a human data-destruction decision). Set
  # true to skip it when the graph will be rebuilt from the S3 bulk export,
  # in step 1 of the off procedure together with neptune_deletion_protection
  # = false: the delete uses the value stored in state (repair 2, N-C5).
  default = false
}

variable "neptune_snapshot_window_id" {
  description = "Identifier of this Neptune load-and-query window (1-16 lowercase letters or digits, for example 20261115a), used in the final snapshot name so each window's snapshot is unique. Required when enable_neptune is true and the final snapshot is not skipped."
  type        = string
  # Default null: a fixed default would collide with an earlier window's
  # snapshot (repair 1, S3-5). Set it with TF_VAR_neptune_snapshot_window_id
  # when enabling Neptune; keep the same value until the cluster is gone.
  default = null

  validation {
    condition     = !var.enable_neptune || var.neptune_skip_final_snapshot || var.cleanup_mode || var.neptune_snapshot_window_id != null
    error_message = "enable_neptune = true needs neptune_snapshot_window_id (unique per window) unless neptune_skip_final_snapshot or cleanup_mode is true."
  }
}

variable "neptune_min_capacity_ncu" {
  description = "Neptune Serverless minimum NCU."
  type        = number
  # Default 1: about USD 0.16 per hour while the cluster exists (UNVERIFIED
  # price); reason in modules/neptune/variables.tf.
  default = 1
}

variable "neptune_max_capacity_ncu" {
  description = "Neptune Serverless maximum NCU."
  type        = number
  # Default 2.5: worst case about USD 0.40 per hour (UNVERIFIED price);
  # reason in modules/neptune/variables.tf. Raising it needs the human's
  # approval with a cost estimate.
  default = 2.5
}

variable "neptune_backup_retention_days" {
  description = "Neptune automated backup retention in days."
  type        = number
  # Default 1: the minimum; the graph is rebuilt from the S3 bulk export.
  default = 1
}

variable "neptune_engine_version" {
  description = "Neptune engine version (UNVERIFIED default, check before apply)."
  type        = string
  # Default 1.4.5.0: see modules/neptune/variables.tf.
  default = "1.4.5.0"
}

variable "neptune_parameter_group_family" {
  description = "Neptune parameter group family matching the engine version."
  type        = string
  # Default neptune1.4: see modules/neptune/variables.tf.
  default = "neptune1.4"
}

# --------------------------------------------------- S3 Vectors (step a2)

variable "vector_dimension" {
  description = "Embedding dimension of the five S3 Vectors indexes."
  type        = number
  # Default 256: Voyage voyage-4-lite, the approved cloud embedding model
  # (carried-constraints.md section 3). 1024 is the local-hash and Phase 7
  # manifest value. Changing it replaces the indexes and deletes their
  # vectors. Reason in modules/vectors/variables.tf.
  default = 256
}

variable "vector_distance_metric" {
  description = "Distance metric of the S3 Vectors indexes."
  type        = string
  # Default cosine: Phase 7 manifest and local embedder.
  default = "cosine"
}

variable "vector_sse_type" {
  description = "Vector bucket encryption: aws:kms or AES256."
  type        = string
  # Default aws:kms with the environment key; AES256 is the fallback.
  default = "aws:kms"
}

# ------------------------------------------------------------ EMR (step a3)

variable "enable_emr_mapreduce" {
  description = "Create the ephemeral EMR cluster for the hadoop job jar (and the EMR interface endpoint while either EMR enable variable is true)."
  type        = bool
  # Default false: about USD 0.75 per hour at the default size including EBS
  # (UNVERIFIED); created only for a bounded run window, then set back to
  # false. Set it to false in the SAME apply that enables the spark cluster,
  # or that apply recreates an idled-out mapreduce cluster (repair 1, C5-6).
  default = false
}

variable "enable_emr_spark" {
  description = "Create the ephemeral EMR cluster for the spark job jar (and the EMR interface endpoint while either EMR enable variable is true)."
  type        = bool
  # Default false: same reason and price as enable_emr_mapreduce. Enable it
  # when the Hadoop stages have finished, so it does not idle into its
  # auto-termination while waiting.
  default = false
}

variable "emr_mapreduce_release_label" {
  description = "EMR release of the mapreduce cluster."
  type        = string
  # Default emr-7.13.0: the runtime the hadoop job jar is built for
  # (project/dependency-ledger.properties line 24, Hadoop 3.4.2; build.sbt
  # line 13). Changing it needs a ledger change by dependency-updater first.
  default = "emr-7.13.0"
}

variable "emr_spark_release_label" {
  description = "EMR release of the spark cluster."
  type        = string
  # Default emr-spark-8.1.0: the runtime the spark job jar is built for
  # (project/dependency-ledger.properties lines 25-26: Spark 4.1.1, Scala
  # 2.13.17, Java 17; build.sbt line 15). UNVERIFIED that AWS accepts this
  # label for an EMR on EC2 cluster (docs/spark-jobs.md section 12.2: "the
  # label is not verified against AWS"). Check with the read-only
  # `aws emr list-release-labels` before enabling.
  default = "emr-spark-8.1.0"
}

variable "emr_spark_applications" {
  description = "EMR applications of the spark cluster (names as the release label accepts them)."
  type        = list(string)
  # Default ["Spark"]. Observed 2026-11-19 (first RunJobFlow, human's apply):
  # "ValidationException: Specified application: Hadoop is invalid." for release
  # emr-spark-8.1.0 with applications [Hadoop, Spark]. Observed 2026-11-19 (human,
  # read-only `aws emr describe-release-label --release-label emr-spark-8.1.0
  # --region us-east-2 --query 'Applications[].Name' --output text`): the release
  # lists AmazonCloudWatchAgent, JupyterEnterpriseGateway, Livy, Spark (Hadoop is
  # not in the list). The validation below still allows only Hadoop and Spark; it
  # does not allow AmazonCloudWatchAgent, JupyterEnterpriseGateway or Livy, which
  # we do not use.
  default = ["Spark"]

  validation {
    condition     = length(var.emr_spark_applications) >= 1 && alltrue([for a in var.emr_spark_applications : contains(["Hadoop", "Spark"], a)])
    error_message = "emr_spark_applications may contain only Hadoop and Spark."
  }
}

variable "emr_instance_type" {
  description = "Instance type of every EMR node (primary and core)."
  type        = string
  # Default m5.xlarge (4 vCPU, 16 GiB): small general-purpose type; about
  # USD 0.192 EC2 + USD 0.048 EMR = USD 0.24 per node-hour in us-east-2
  # (UNVERIFIED prices). Reason in modules/emr/variables.tf.
  default = "m5.xlarge"
}

variable "emr_core_instance_count" {
  description = "Initial core nodes per EMR cluster (hard maximum 4). Fixed on the mapreduce cluster; the spark cluster may be resized by managed scaling. A change on a live cluster is ignored (recreate it)."
  type        = number
  # Default 1 (human decision, Phase 15): 1 primary + 1 core = 2 nodes, about
  # USD 0.48 per cluster-hour (UNVERIFIED), a minimum-capacity baseline for
  # experiment A. For the spark cluster it must lie between
  # emr_managed_scaling_min and emr_managed_scaling_max (checked by a
  # precondition in modules/emr). A visible scale-out in experiment B also
  # needs the Spark job (cluster deploy mode, enough executors and partitions)
  # to request more than one core node's capacity. Raising it needs the
  # human's approval with a cost estimate.
  default = 1

  validation {
    condition     = var.emr_core_instance_count >= 1 && var.emr_core_instance_count <= 4
    error_message = "emr_core_instance_count must be 1 to 4."
  }
}

variable "emr_managed_scaling_min" {
  description = "Experiment B: managed scaling minimum, core instances, spark cluster only. min equal to max means a FIXED window with no scaling policy (EMR rejects max equal to min, 2026-11-19: 'The specified max capacity must be greater than min capacity')."
  type        = number
  # Default 1: baseline capacity for experiment A (1 primary + 1 core).
  default = 1

  validation {
    condition     = var.emr_managed_scaling_min >= 1 && var.emr_managed_scaling_min <= var.emr_managed_scaling_max
    error_message = "emr_managed_scaling_min must be 1 or more and at most emr_managed_scaling_max."
  }
}

variable "emr_managed_scaling_max" {
  description = "Experiment B: managed scaling maximum, core instances, spark cluster only (hard maximum 4). A policy is created only when max is greater than min; max equal to min creates none (fixed size)."
  type        = number
  # Default 3: 1 primary + 3 core = 4 nodes, about USD 0.96 per hour at the
  # peak (UNVERIFIED price, USD 0.24 per node-hour). Expected, not observed:
  # a 1 -> 3 -> 1 cycle if the Spark job asks for enough capacity. Raising it
  # needs the human's approval with a cost estimate.
  default = 3

  validation {
    condition     = var.emr_managed_scaling_max >= 1 && var.emr_managed_scaling_max <= 4
    error_message = "emr_managed_scaling_max must be 1 to 4."
  }
}

variable "emr_idle_timeout_seconds" {
  description = "EMR auto-termination idle timeout, seconds."
  type        = number
  # Default 1800 (30 minutes): an IDLE cluster terminates itself after 30
  # minutes (about USD 0.24 at the default 1-core size, 2 nodes x 0.5 h x USD 0.24
  # per node-hour, an assumption, UNVERIFIED). A busy or hung
  # cluster is not bounded by it (repair 1, C5-3; see emr_max_busy_hours).
  default = 1800
}

variable "emr_step_concurrency_level" {
  description = "EMR steps that may run at the same time on each EMR cluster (elasticity design C uses 3)."
  type        = number
  # Default 1 keeps all earlier behaviour (steps run one after another). A
  # change on a live cluster may force a cluster replacement (UNVERIFIED);
  # set it before the cluster is created. Capacity and cost relevant, no IAM
  # change. Hard maximum 3 here; raising it needs the human's approval.
  default = 1

  validation {
    condition     = var.emr_step_concurrency_level >= 1 && var.emr_step_concurrency_level <= 3
    error_message = "emr_step_concurrency_level must be 1 to 3."
  }
}

variable "emr_interface_endpoint_services" {
  description = "Interface endpoints created while either EMR enable variable is true (private-subnet nodes, no NAT)."
  type        = list(string)
  # Default ["elasticmapreduce"] (1 endpoint): private-subnet EMR nodes must
  # reach the EMR control plane; S3 and DynamoDB already have gateway
  # endpoints. About USD 0.01 per AZ-hour, 2 AZs, so USD 0.02 per hour for as
  # long as an enable variable is true, INCLUDING after the cluster has idled
  # out (repair 1, C5-1; about USD 0.48 per day, UNVERIFIED). "sts" is NOT included: nodes take
  # credentials from the instance profile through instance metadata; add it
  # only if a run shows an STS call failing (UNVERIFIED offline).
  default = ["elasticmapreduce"]
}

variable "manage_ebs_encryption_by_default" {
  description = "Manage EBS encryption by default for this account and Region in Terraform (EMR node volumes). Destroying it turns the account setting OFF."
  type        = bool
  # Default false (repair 1, P4-F3, human decision D10): it is an account-
  # and Region-wide setting, and a destroy or cleanup would turn it OFF for
  # every later EBS volume in the account. Before enabling EMR the human runs
  # the read-only `aws ec2 get-ebs-encryption-by-default --region us-east-2`
  # (plan.sh prints this hint); if it prints false, the human turns it on
  # outside Terraform (console or `aws ec2 enable-ebs-encryption-by-default`,
  # a human action) or sets this variable to true and accepts the destroy
  # side effect (README, "EMR placement").
  default = false
}

variable "aws_owned_s3_read_arns_extra" {
  description = "Extra AWS-owned S3 object ARNs (arn:aws:s3:::<bucket>/*) the S3 gateway endpoint policy must admit for EMR node bootstrap, after the human verifies the list against AWS documentation."
  type        = list(string)
  # Default [] (repair 1, N3): naming.tf holds the remembered list (ECR
  # layers, the regional EMR bucket, the AL2023 repository), UNVERIFIED. The
  # human checks the AWS "EMR in private subnets, minimum S3 endpoint
  # policy" page for EMR 7.x and AL2023 BEFORE the first EMR enable and adds
  # any missing bucket here (for example an EMR package repository bucket),
  # recording the source.
  default = []

  validation {
    condition     = alltrue([for a in var.aws_owned_s3_read_arns_extra : can(regex("^arn:aws[a-z-]*:s3:::[a-z0-9][a-z0-9.-]+[a-z0-9]/\\*$", a))])
    error_message = "Each entry must be arn:aws:s3:::<bucket>/*."
  }
}

# ---------------------------------------------------- compute (step a3)

variable "services_image_tag" {
  description = "Full 40-character Git SHA of the services image in ECR. Never 'latest'. Supplied at plan time (TF_VAR_services_image_tag)."
  type        = string
  # No default: the tag is the commit being deployed; a committed default
  # would be stale on the next commit.
}

variable "services_desired_count" {
  description = "Desired task count of the one services service."
  type        = number
  # Default 0: policy 0 until the human sets 1 (Phase 15 route a: the
  # export is baked into the image, the bind is opened by SC_BIND_HOST, and
  # reachability needs services_ingress_cidrs and services_uri_prefix_from);
  # a running task only costs money (about USD 0.025 per hour,
  # UNVERIFIED). Set 1 for a smoke window.
  default = 0
}

variable "services_task_cpu" {
  description = "Fargate CPU units of the services task."
  type        = number
  # Default 512 (0.5 vCPU), chosen for JVM headroom (an assumption, not a
  # measurement). 256 also pairs with 1024 MiB (UNVERIFIED offline) and is
  # cheaper; the compute module validates the CPU and memory pair (round 4,
  # C-1, C-2).
  default = 512
}

variable "services_task_memory_mib" {
  description = "Fargate memory of the services task, MiB."
  type        = number
  # Default 1024: about 768 MiB heap at MaxRAMPercentage=75 (packaging/Dockerfile).
  default = 1024
}

variable "services_cpu_architecture" {
  description = "Fargate CPU architecture of the services image (ARM64 or X86_64)."
  type        = string
  # Default ARM64: the image is built on Apple silicon by sbt dockerLocal.
  default = "ARM64"
}

variable "services_container_command" {
  description = "Arguments for the services Main (--export-dir, --spark-run, --port)."
  type        = list(string)
  # Default [] : no valid value exists until Phase 13 decides how the export
  # reaches the container; the container exits 2 without them.
  default = []
}

# ---------------------------------- reachable service (Phase 15, route a)
# Route (a), human decision: ONE task, single replica, a bounded export baked
# into the image, Neptune off. The values below are non-secret. Export
# directory and run ID come from the build-engineer report; no default is
# invented.

variable "services_export_dir" {
  description = "Export directory INSIDE the image (Main --export-dir), baked at /app/export by build-engineer."
  type        = string
  # Observed by build-engineer in a local container run. Not sensitive.
  default = "/app/export/_load/graph=graph-v1-er-researcher-v1/run=run-f15a0000-0610-4000-8000-000000000610"
}

variable "services_spark_run_id" {
  description = "Spark run ID of the baked export (Main --spark-run)."
  type        = string
  default     = "run-f15a0000-0610-4000-8000-000000000610"
}

variable "services_uri_prefix_from" {
  description = "FROM side of Main --uri-prefix-map: the absolute host directory (ending in analytics/v1) that the baked manifests name; the TO side is /app/export. Supplied by the human through TF_VAR_services_uri_prefix_from, never committed."
  type        = string
  # Default "": no value is committed (it contains the OS username). While it
  # is empty the container command is NOT built (stays services_container_command,
  # default []) and the plan is refused when services_desired_count > 0
  # (terraform_data.services_command_guard in main.tf).
  default = ""
}

variable "services_config_file" {
  description = "Absolute path of the non-secret configuration file inside the image (SCHOLARCHAIN_CONFIG_FILE). Empty sets no variable."
  type        = string
  default     = ""
}

variable "services_providers" {
  description = "Provider mode of the services process (SC_PROVIDERS): hosted or local."
  type        = string
  default     = "hosted"

  validation {
    condition     = contains(["hosted", "local"], var.services_providers)
    error_message = "services_providers must be hosted or local."
  }
}

variable "services_anthropic_model" {
  description = "Anthropic model ID (SC_ANTHROPIC_MODEL), a non-secret value."
  type        = string
  default     = "claude-haiku-5-5"
}

variable "services_ack_unreachable" {
  description = "Explicit acknowledgement that a running task with no ingress CIDR is unreachable (for example a log-only startup test)."
  type        = bool
  default     = false
}

variable "services_ingress_cidrs" {
  description = "Operator IPv4 /32 addresses allowed to reach the task on the container port (plain HTTP, bearer token in the clear). Default [] keeps the task closed."
  type        = list(string)
  # Default []: closed. The human sets their own address at plan time
  # (TF_VAR_services_ingress_cidrs); never 0.0.0.0/0 (the network module refuses it).
  default = []
}

# ---------------------------------------------- workflow (step a3)

variable "pipeline_step_timeout_seconds" {
  description = "Timeout of one EMR step in the bounded-pipeline state machine, seconds."
  type        = number
  # Default 7200 (2 hours): reason in modules/workflow/variables.tf.
  default = 7200
}

variable "pipeline_execution_timeout_seconds" {
  description = "Timeout of one bounded-pipeline execution, seconds."
  type        = number
  # Default 14400 (4 hours): the worst-case bounded run of the cost table.
  default = 14400
}

# ----------------------------------------- observability (step a3)

variable "log_retention_days" {
  description = "Retention of every CloudWatch log group, days."
  type        = number
  # Default 30: matches the curated-bucket logs/ expiry (step a2) and covers
  # the course timeline (due 2026-11-24/25) plus grading; storage of a few
  # MB of logs costs cents (UNVERIFIED price).
  default = 30

  validation {
    condition     = contains([1, 3, 5, 7, 14, 30, 60, 90], var.log_retention_days)
    error_message = "log_retention_days must be one of 1, 3, 5, 7, 14, 30, 60, 90."
  }
}

variable "alarm_action_arns" {
  description = "Alarm actions (for example an SNS topic ARN). Supplied at plan time if wanted."
  type        = list(string)
  # Default [] (0): see modules/observability/variables.tf.
  default = []
}

variable "emr_max_busy_hours" {
  description = "Hours an enabled EMR cluster may stay busy (never idle) before the busy-too-long alarm fires."
  type        = number
  # Default 5 (repair 1, C5-3): reason in modules/observability/variables.tf.
  default = 5
}

variable "emr_busy_alarm_action_arns" {
  description = "Extra actions for the EMR busy-too-long alarm (for example an SNS topic ARN). Supplied at plan time if wanted."
  type        = list(string)
  # Default [] (0): see modules/observability/variables.tf.
  default = []
}
