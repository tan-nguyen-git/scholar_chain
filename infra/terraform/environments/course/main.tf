# Course environment (bounded, ephemeral). Step a1: spec modules 1 to 3.
# Step a2: spec modules 4, 6, 7 and 8 (below identity). Step a3: spec
# modules 5 (EMR), 10 (runtime compute), 11 (workflow and messaging), 12
# (observability) and 13 (cost and safety), at the end of this file, using
# the names in naming.tf.

locals {
  # Step a3: the EMR interface endpoint exists while an EMR ENABLE VARIABLE is
  # true, NOT only while a cluster is alive (repair 1, C5-1): after a cluster
  # idles out and terminates itself, the endpoint keeps billing (about USD
  # 0.02 per hour, about USD 0.48 per day, UNVERIFIED) until the human sets
  # both enable variables to false and applies.
  emr_any_enabled         = var.enable_emr_mapreduce || var.enable_emr_spark
  emr_interface_endpoints = local.emr_any_enabled ? var.emr_interface_endpoint_services : []

  # One merged AWS-owned S3 read list (naming.tf defaults plus the human's
  # verified extras), passed to BOTH the S3 gateway endpoint policy and the
  # EMR instance role (repair 2, A-R3).
  aws_owned_s3_read_arns_merged = distinct(concat(local.aws_owned_s3_read_arns, var.aws_owned_s3_read_arns_extra))
}

module "foundation" {
  source = "../../modules/foundation"

  name_prefix                   = local.name_prefix
  required_tags                 = local.required_tags
  budget_limit_usd              = var.budget_limit_usd
  budget_alert_thresholds_usd   = var.budget_alert_thresholds_usd
  budget_alert_emails           = var.budget_alert_emails
  activate_cost_allocation_tags = var.activate_cost_allocation_tags
}

module "network" {
  source = "../../modules/network"

  name_prefix                 = local.name_prefix
  region                      = var.region
  vpc_cidr                    = var.vpc_cidr
  az_count                    = var.az_count
  interface_endpoint_services = distinct(concat(var.interface_endpoint_services, local.emr_interface_endpoints))
  aws_owned_s3_read_arns      = local.aws_owned_s3_read_arns_merged
  aws_owned_s3_write_arns     = local.aws_owned_s3_write_arns

  # Phase 15 route (a): empty by default, so the runtime group stays closed.
  runtime_ingress_cidrs = var.services_ingress_cidrs
  runtime_ingress_port  = 8080
}

module "identity" {
  source = "../../modules/identity"

  name_prefix = local.name_prefix
  environment = var.environment
  region      = var.region

  bucket_names             = local.bucket_names
  emr_log_bucket_name      = local.emr_log_bucket_name
  table_names              = local.table_names
  runtime_write_table_keys = local.runtime_write_table_keys
  loader_write_table_keys  = local.loader_write_table_keys
  emr_write_table_keys     = local.emr_write_table_keys
  vector_bucket_name       = local.vector_bucket_name
  vector_index_names       = local.vector_index_names
  ecr_repository_name      = local.ecr_repository_name
  ecs_cluster_name         = local.ecs_cluster_name
  log_group_prefix         = local.log_group_prefix
  run_events_queue_name    = local.run_events_queue_name
  metrics_namespace        = local.metrics_namespace

  emr_aws_owned_s3_read_arns = local.aws_owned_s3_read_arns_merged

  # Step a2: the Neptune module output. While enable_neptune is false the ID
  # is null and no role gets neptune-db; when true, the runtime read-only and
  # loader statements are scoped to this one cluster.
  neptune_enabled             = var.enable_neptune
  neptune_cluster_resource_id = module.neptune.cluster_resource_id

  # Key-policy statement for S3 Vectors background indexing, only when the
  # vector bucket uses the environment key. One source of the principal: the
  # root variable (repair 1, IAM-5, human decision D11). UNVERIFIED offline;
  # the human confirms it before the first apply.
  vector_kms_indexing_principal = var.vector_sse_type == "aws:kms" ? var.vector_kms_indexing_principal : null

  kms_deletion_window_days          = var.kms_deletion_window_days
  secret_recovery_window_days       = var.secret_recovery_window_days
  enable_bedrock                    = var.enable_bedrock
  bedrock_model_arns                = var.bedrock_model_arns
  deployment_trusted_principal_arns = var.deployment_trusted_principal_arns
}

# ------------------------------------------------------------ step a2: data
# Spec modules 4 (data lake), 6 (DynamoDB), 7 (Neptune), 8 (S3 Vectors).
# OpenSearch (module 9) is not deployed (human decision 7). Every data store
# uses the identity module's KMS key and the names in naming.tf, so the IAM
# grants of step a1 point at exactly these resources. cleanup_mode (default
# false) removes every deletion safeguard. Neptune also has its own switches
# (neptune_deletion_protection, neptune_skip_final_snapshot; human decision
# D3), so a finished Neptune window can be removed without cleanup_mode.
# The S3 Vectors indexes have no effective Terraform safeguard; plan.sh
# refuses their deletion without an explicit rebuild approval (D4).

module "data_lake" {
  source = "../../modules/data-lake"

  bucket_names        = local.bucket_names
  emr_log_bucket_name = local.emr_log_bucket_name
  kms_key_arn         = module.identity.kms_key_arn
  versioning_status   = var.bucket_versioning
  force_destroy       = var.cleanup_mode
}

module "dynamodb" {
  source = "../../modules/dynamodb"

  table_names                       = local.table_names
  kms_key_arn                       = module.identity.kms_key_arn
  point_in_time_recovery_tables     = var.dynamodb_pitr_tables
  deletion_protection               = !var.cleanup_mode
  on_demand_max_read_request_units  = var.dynamodb_max_read_request_units
  on_demand_max_write_request_units = var.dynamodb_max_write_request_units
}

module "neptune" {
  source = "../../modules/neptune"

  enabled                = var.enable_neptune
  cluster_identifier     = local.neptune_cluster_identifier
  subnet_ids             = module.network.data_subnet_ids
  security_group_id      = module.network.security_group_ids["neptune"]
  kms_key_arn            = module.identity.kms_key_arn
  bulk_loader_role_arn   = module.identity.role_arns["neptune_s3_loader"]
  engine_version         = var.neptune_engine_version
  parameter_group_family = var.neptune_parameter_group_family
  min_capacity_ncu       = var.neptune_min_capacity_ncu
  max_capacity_ncu       = var.neptune_max_capacity_ncu
  backup_retention_days  = var.neptune_backup_retention_days

  # Own switches, independent of cleanup_mode (repair 1, S3-1, C5-2, P8-02,
  # human decision D3); cleanup_mode still lifts both for a full cleanup
  # (the graph is rebuilt from the S3 export, and a snapshot would outlive
  # the KMS key it is encrypted with).
  deletion_protection      = var.neptune_deletion_protection && !var.cleanup_mode
  skip_final_snapshot      = var.neptune_skip_final_snapshot || var.cleanup_mode
  final_snapshot_window_id = var.neptune_snapshot_window_id
}

module "vectors" {
  source = "../../modules/vectors"

  vector_bucket_name = local.vector_bucket_name
  index_names        = local.vector_index_names
  dimension          = var.vector_dimension
  distance_metric    = var.vector_distance_metric
  sse_type           = var.vector_sse_type
  kms_key_arn        = module.identity.kms_key_arn
  force_destroy      = var.cleanup_mode
}

# ------------------------------------------------------------ step a3: EMR
# Spec module 5. Two ephemeral clusters, one per job runtime, both off by
# default. Private application subnet, the a1 EMR roles, the a1 batch group as
# an extra group on every node, logs to the separate EMR log bucket (emr/<runtime>/ prefix).

# EMR node volumes are encrypted at rest through the account's EBS default
# encryption (AWS-managed key) only if the account setting is on (not managed
# by default; round 3, R2-5). Account- and Region-wide setting: a destroy
# turns it OFF again. Repair 1 (P4-F3, human decision D10): NOT managed by
# default; the human checks the setting with the read-only
# `aws ec2 get-ebs-encryption-by-default` (plan.sh prints the hint) and turns
# it on outside this environment if it is off.
resource "aws_ebs_encryption_by_default" "this" {
  count   = var.manage_ebs_encryption_by_default ? 1 : 0
  enabled = true
}

locals {
  emr_runtimes = {
    mapreduce = {
      enabled       = var.enable_emr_mapreduce
      release_label = var.emr_mapreduce_release_label
      applications  = ["Hadoop"]
      # No scaling: JobMain runs the MapReduce LOCAL runner (phase 12 F4), so
      # the core nodes would receive no YARN work and never scale.
      managed_scaling = null
    }
    spark = {
      enabled       = var.enable_emr_spark
      release_label = var.emr_spark_release_label
      applications  = var.emr_spark_applications # see variables.tf: Hadoop was rejected for emr-spark-8.1.0 (2026-11-19)
      managed_scaling = {
        min_units = var.emr_managed_scaling_min
        max_units = var.emr_managed_scaling_max
      }
    }
  }
}

module "emr" {
  source   = "../../modules/emr"
  for_each = local.emr_runtimes

  enabled       = each.value.enabled
  runtime       = each.key
  cluster_name  = local.emr_cluster_names[each.key]
  release_label = each.value.release_label
  applications  = each.value.applications

  vpc_id                        = module.network.vpc_id
  vpc_cidr_block                = var.vpc_cidr
  subnet_id                     = module.network.app_subnet_ids[0]
  additional_security_group_ids = [module.network.security_group_ids["batch"]]
  service_role_arn              = module.identity.role_arns["emr_service"]
  instance_profile_arn          = module.identity.emr_instance_profile_arn
  log_uri                       = "s3://${module.data_lake.emr_log_bucket_name}/emr/${each.key}/"

  primary_instance_type = var.emr_instance_type
  core_instance_type    = var.emr_instance_type
  core_instance_count   = var.emr_core_instance_count
  idle_timeout_seconds  = var.emr_idle_timeout_seconds
  managed_scaling       = each.value.managed_scaling

  step_concurrency_level = var.emr_step_concurrency_level

  # The cluster starts only after the EMR control-plane endpoint exists, and
  # after the EBS default-encryption resource when it is managed here. It is
  # NOT managed by default (D10, count 0, so this dependency is empty); node
  # volumes are encrypted only if the account setting is on (see the
  # pre-check).
  depends_on = [module.network, aws_ebs_encryption_by_default.this]
}

# -------------------------------------------------------- step a3: compute
# Spec module 10. ONE Fargate service for the services image (human
# decisions 8-9), public subnet, public IP, the a1 runtime_egress group (no
# inbound, outbound 443 and Neptune). Reachable only by opt-in
# (Phase 15 route a): no load balancer; an inbound rule exists only for the
# /32 addresses in services_ingress_cidrs (default none); the image carries the
# export and configuration, and the command needs
# TF_VAR_services_uri_prefix_from (services_command below). Loader and
# embedding tasks (none defined yet) use the same placement with the
# loader_egress group and the loader role (repair 1, N4).

locals {
  # Core configuration keys derived from Terraform names, as the environment
  # variables the core loader reads (ScholarChainConfig.envName:
  # SCHOLARCHAIN_ + UPPER_SNAKE segments). The other keys (thresholds,
  # retrieval, models, operations, graph) are not infrastructure values and
  # come from the configuration file (SCHOLARCHAIN_CONFIG_FILE), which the
  # Phase 13 composition provides.
  services_environment = merge(
    {
      SCHOLARCHAIN_APPLICATION_ENVIRONMENT               = var.environment
      SCHOLARCHAIN_APPLICATION_REGION                    = var.region
      SCHOLARCHAIN_STORAGE_RAW_BUCKET                    = local.bucket_names["raw"]
      SCHOLARCHAIN_STORAGE_CURATED_BUCKET                = local.bucket_names["curated"]
      SCHOLARCHAIN_STORAGE_GRAPH_BUCKET                  = local.bucket_names["graph"]
      SCHOLARCHAIN_STORAGE_RAG_BUCKET                    = local.bucket_names["rag"]
      SCHOLARCHAIN_DYNAMODB_RUN_LEDGER_TABLE             = local.table_names["run_ledger"]
      SCHOLARCHAIN_DYNAMODB_ENTITY_LINK_CACHE_TABLE      = local.table_names["entity_link_cache"]
      SCHOLARCHAIN_DYNAMODB_QUERY_SESSION_TABLE          = local.table_names["query_session"]
      SCHOLARCHAIN_DYNAMODB_EVIDENCE_BUNDLE_TABLE        = local.table_names["evidence_bundle"]
      SCHOLARCHAIN_DYNAMODB_ARTIFACT_REGISTRY_TABLE      = local.table_names["artifact_registry"]
      SCHOLARCHAIN_DYNAMODB_QUERY_JOB_TABLE              = local.table_names["query_job"]
      SCHOLARCHAIN_DYNAMODB_IDEMPOTENCY_TABLE            = local.table_names["idempotency"]
      SCHOLARCHAIN_DYNAMODB_EVIDENCE_INDEX_TABLE         = local.table_names["evidence_index"]
      SCHOLARCHAIN_S3_VECTORS_VECTOR_BUCKET              = local.vector_bucket_name
      SCHOLARCHAIN_S3_VECTORS_INDEXES_RESEARCHERS        = local.vector_index_names[0]
      SCHOLARCHAIN_S3_VECTORS_INDEXES_COMMUNITIES        = local.vector_index_names[1]
      SCHOLARCHAIN_S3_VECTORS_INDEXES_ABSTRACTS          = local.vector_index_names[2]
      SCHOLARCHAIN_S3_VECTORS_INDEXES_PATHS              = local.vector_index_names[3]
      SCHOLARCHAIN_S3_VECTORS_INDEXES_TOPIC_INSTITUTIONS = local.vector_index_names[4]
    },
    var.enable_neptune ? {
      SCHOLARCHAIN_NEPTUNE_ENDPOINT = module.neptune.endpoint
      SCHOLARCHAIN_NEPTUNE_PORT     = tostring(module.neptune.port)
    } : {},
    # Phase 15 route (a): bind opt-in (Main.scala BIND ENVIRONMENT), hosted
    # providers, and the SC_LOAD_* names, which must EQUAL the configured
    # region and buckets (SemanticWiring.build refuses a difference).
    {
      SC_BIND_HOST               = "0.0.0.0"
      SC_ALLOW_NON_LOOPBACK_BIND = "true"
      SC_PORT                    = "8080"
      SC_PROVIDERS               = var.services_providers
      SC_ANTHROPIC_MODEL         = var.services_anthropic_model
      SC_LOAD_REGION             = var.region
      SC_LOAD_RAG_BUCKET         = local.bucket_names["rag"]
      SC_LOAD_VECTOR_BUCKET      = local.vector_bucket_name
    },
    var.services_config_file != "" ? { SCHOLARCHAIN_CONFIG_FILE = var.services_config_file } : {},
  )

  # Command: Main's required flags, built only when the human has supplied the
  # uri-prefix FROM side (TF_VAR_services_uri_prefix_from, never committed).
  # Otherwise the raw override list (default []; the container exits 2).
  services_command = (
    var.services_uri_prefix_from != ""
    ? concat(
      [
        "--export-dir", var.services_export_dir,
        "--spark-run", var.services_spark_run_id,
        "--uri-prefix-map", "${var.services_uri_prefix_from}=/app/export",
      ],
      var.services_container_command
    )
    : var.services_container_command
  )

  # Secret injection by ARN. SC_API_QUERY_TOKEN is the services bearer token
  # name (docs/services.md section 7). ANTHROPIC_API_KEY and VOYAGE_API_KEY
  # equal the services constants ServiceSettings.AnthropicKeyEnv and
  # VoyageKeyEnv (modules/services ServiceSettings.scala lines 202-203, Phase
  # 13 step a1). With SC_PROVIDERS=hosted (Phase 15) Main reads
  # the Anthropic and Voyage keys; with local providers nothing reads them.
  services_secrets = {
    ANTHROPIC_API_KEY  = module.identity.api_key_secret_arns["anthropic"]
    VOYAGE_API_KEY     = module.identity.api_key_secret_arns["voyage"]
    SC_API_QUERY_TOKEN = module.identity.api_key_secret_arns["services_query_token"]
  }
}

# Refuse a plan that would run a task without a valid command.
resource "terraform_data" "services_command_guard" {
  lifecycle {
    precondition {
      condition     = var.services_desired_count == 0 || length(var.services_ingress_cidrs) > 0 || var.services_ack_unreachable
      error_message = "services_desired_count > 0 with no services_ingress_cidrs makes an unreachable task; set TF_VAR_services_ingress_cidrs or services_ack_unreachable=true."
    }
    precondition {
      condition     = var.services_desired_count == 0 || var.services_uri_prefix_from != ""
      error_message = "services_desired_count > 0 needs TF_VAR_services_uri_prefix_from (the host analytics/v1 directory of the baked manifests); the container command is refused when it is empty."
    }
  }
}

module "compute" {
  source = "../../modules/compute"

  region                  = var.region
  ecr_repository_name     = local.ecr_repository_name
  ecs_cluster_name        = local.ecs_cluster_name
  service_name            = local.ecs_service_name
  log_group_name          = local.services_log_group_name
  log_retention_days      = var.log_retention_days
  kms_key_arn             = module.identity.kms_key_arn
  force_delete_repository = var.cleanup_mode

  image_tag         = var.services_image_tag
  cpu_architecture  = var.services_cpu_architecture
  task_cpu          = var.services_task_cpu
  task_memory_mib   = var.services_task_memory_mib
  desired_count     = var.services_desired_count
  container_command = local.services_command

  environment_variables = local.services_environment
  secret_environment    = local.services_secrets

  execution_role_arn = module.identity.role_arns["ecs_execution"]
  task_role_arn      = module.identity.role_arns["runtime"]
  subnet_ids         = module.network.public_subnet_ids
  security_group_ids = [module.network.security_group_ids["runtime_egress"]]
}

# ------------------------------------------------------- step a3: workflow
# Spec module 11. One state machine (no execution is started), one run-events
# queue with a dead-letter queue, no EventBridge rule.

module "workflow" {
  source = "../../modules/workflow"

  state_machine_name        = local.state_machine_name
  states_role_arn           = module.identity.role_arns["states"]
  log_group_name            = local.states_log_group_name
  log_retention_days        = var.log_retention_days
  kms_key_arn               = module.identity.kms_key_arn
  run_events_queue_name     = local.run_events_queue_name
  run_events_dlq_name       = local.run_events_dlq_name
  step_timeout_seconds      = var.pipeline_step_timeout_seconds
  execution_timeout_seconds = var.pipeline_execution_timeout_seconds
}

# -------------------------------------------------- step a3: observability
# Spec module 12. Dashboard and alarms; log groups are in compute and workflow.

module "observability" {
  source = "../../modules/observability"

  name_prefix         = local.name_prefix
  region              = var.region
  metrics_namespace   = local.metrics_namespace
  ecs_cluster_name    = module.compute.ecs_cluster_name
  ecs_service_name    = module.compute.service_name
  table_names         = module.dynamodb.table_names
  run_events_dlq_name = module.workflow.run_events_dlq_name
  state_machine_arn   = module.workflow.state_machine_arn
  emr_clusters        = { for k, m in module.emr : k => m.cluster_id if local.emr_runtimes[k].enabled }
  emr_max_busy_hours  = var.emr_max_busy_hours

  emr_busy_alarm_action_arns = var.emr_busy_alarm_action_arns

  neptune = {
    enabled            = var.enable_neptune
    cluster_identifier = local.neptune_cluster_identifier
    max_capacity_ncu   = var.neptune_max_capacity_ncu
  }

  alarm_action_arns = var.alarm_action_arns
}
