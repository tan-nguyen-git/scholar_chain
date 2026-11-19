# Single source of resource names for this environment. Steps a2 (data lake,
# DynamoDB, Neptune, S3 Vectors) and a3 (EMR, ECS, workflow, observability)
# create resources with exactly these names, so the IAM grants of step a1 point
# at the right ARNs. The values also feed the core configuration keys
# (ScholarChainConfig.scala, config version 3) through the environment
# variable file of step a3.
#
# Name rules (Phase 11 human decision 16, docs/storage.md section 7.4): no
# standalone 12-digit token and no 'amazonaws'. Bucket names follow
# [a-z0-9][a-z0-9.-]{1,61}[a-z0-9]; table names follow
# [A-Za-z0-9][A-Za-z0-9._-]{2,254}. Enforcement (repair 1, F9): the
# variable validations of environment, name_suffix and analytics_table_name
# (variables.tf) FAIL a plan that breaks the rules; the check block below is
# a second, warning-only report (Terraform check assertions warn, they do not
# fail plan or apply).

locals {
  project     = "scholarchain"
  name_prefix = "${local.project}-${var.environment}"

  required_tags = {
    Project     = local.project
    Environment = var.environment
    Owner       = var.owner
    ManagedBy   = "terraform"
    CostCenter  = var.cost_center
    Lifecycle   = "ephemeral" # course is ephemeral; the persistent variant uses "persistent"
  }

  # Core config storage.rawBucket, curatedBucket, graphBucket, ragBucket.
  bucket_names = {
    for role in ["raw", "curated", "graph", "rag"] :
    role => "${local.name_prefix}-${role}-${var.name_suffix}"
  }

  # Separate EMR log bucket (2026-11-19 human decision): cluster logs only,
  # not a core config key.
  emr_log_bucket_name = "${local.name_prefix}-emrlogs-${var.name_suffix}"

  # Core config dynamodb.* (eight operational tables) plus the analytics
  # serving table of docs/storage.md section 4.
  #
  # Analytics table name, decided in step a2 (flagged for storage-engineer
  # and spark-engineer): "<name_prefix>-analytics", i.e.
  # scholarchain-course-analytics. Evidence read on 2026-11-12:
  #   - The core configuration has NO key for the serving table (the eight
  #     dynamodb.* keys only, ScholarChainConfig.scala lines 47-54, 189-196).
  #   - "scholarchain-analytics" is the default of LoadNames.dynamoTable in
  #     modules/spark/.../AnalyticsConfig.scala line 138, whose scaladoc says
  #     "The defaults are PLACEHOLDERS: the real names ... come from the
  #     storage and embedding stages". docs/storage.md section 4 quotes it.
  #   - The loader refuses a manifest whose tableName differs from the
  #     adapter's (modules/storage/.../load/Loaders.scala lines 59-64), and
  #     AnalyticsMain (lines 41-67) has no argument that sets LoadNames.
  # So as built, a Spark manifest names "scholarchain-analytics" and the
  # loader for this table would refuse it until spark-engineer makes the
  # name settable (or storage-engineer adds a core key). The environment
  # prefix is kept so a second environment in the same account and Region
  # cannot collide. analytics_table_name overrides it, for example with the
  # literal "scholarchain-analytics" to match the placeholder without a code
  # change.
  analytics_table_name = coalesce(var.analytics_table_name, "${local.name_prefix}-analytics")

  table_names = {
    run_ledger        = "${local.name_prefix}-run-ledger"
    entity_link_cache = "${local.name_prefix}-entity-link-cache"
    query_session     = "${local.name_prefix}-query-session"
    evidence_bundle   = "${local.name_prefix}-evidence-bundle"
    artifact_registry = "${local.name_prefix}-artifact-registry"
    query_job         = "${local.name_prefix}-query-job"
    idempotency       = "${local.name_prefix}-idempotency"
    evidence_index    = "${local.name_prefix}-evidence-index"
    analytics         = local.analytics_table_name
  }

  # Neptune cluster identifier (step a2). The logical graph name of the core
  # configuration (neptune.graphName) is a separate value that load manifests
  # carry; it is not an AWS resource name.
  neptune_cluster_identifier = "${local.name_prefix}-graph"

  # Which tables each workload writes. ASSUMPTION, to be confirmed against
  # the Phase 13 cloud composition: the runtime writes the query, job,
  # idempotency and evidence tables; loaders write serving and provenance
  # tables; EMR jobs write provenance and the entity-link cache.
  runtime_write_table_keys = ["query_session", "query_job", "idempotency", "evidence_bundle", "evidence_index"]
  loader_write_table_keys  = ["run_ledger", "artifact_registry", "analytics", "entity_link_cache"]
  emr_write_table_keys     = ["run_ledger", "artifact_registry", "entity_link_cache"]

  # Core config s3Vectors.vectorBucket and the five index names of
  # docs/storage.md section 5.
  vector_bucket_name = "${local.name_prefix}-vectors-${var.name_suffix}"
  vector_index_names = [
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1",
  ]

  ecr_repository_name = "${local.name_prefix}-services"
  ecs_cluster_name    = local.name_prefix
  log_group_prefix    = "/${local.project}/${var.environment}"

  # Step a3. The service and task-definition family start with name_prefix,
  # because the a1 deployment role (service/<cluster>/<prefix>-*) is scoped by
  # it. (The Step Functions role has no ECS grant since repair 1, IAM-2.)
  ecs_service_name = "${local.name_prefix}-services"

  # Log groups sit under log_group_prefix: the a1 KMS key policy lets
  # CloudWatch Logs use the key only for <prefix>/*, and the a1 execution role
  # may write only to <prefix>/ecs/*.
  services_log_group_name = "${local.log_group_prefix}/ecs/services"
  states_log_group_name   = "${local.log_group_prefix}/states/bounded-pipeline"

  # One cluster per job runtime (build.sbt lines 12-17).
  emr_cluster_names = {
    mapreduce = "${local.name_prefix}-mapreduce"
    spark     = "${local.name_prefix}-spark"
  }

  state_machine_name    = "${local.name_prefix}-bounded-pipeline"
  run_events_queue_name = "${local.name_prefix}-run-events"
  run_events_dlq_name   = "${local.name_prefix}-run-events-dlq"

  # Must equal the cloudwatch:namespace condition of the a1 roles; passed to
  # both the identity and the observability modules from this one value.
  metrics_namespace = "ScholarChain"

  # AWS-owned S3 objects that must stay reachable through the S3 gateway
  # endpoint policy: ECR image layers (ECR stores layers in this AWS bucket)
  # and the EMR and Amazon Linux package repositories EMR nodes read at boot.
  # Bucket names from AWS documentation as remembered; UNVERIFIED offline and
  # possibly INCOMPLETE (repair 1, N3: an EMR 7.x package repository bucket
  # may be missing). The human verifies the list before the first EMR enable
  # and adds missing buckets through var.aws_owned_s3_read_arns_extra. The
  # merged list feeds the endpoint policy AND the EMR instance role (main.tf,
  # local.aws_owned_s3_read_arns_merged; repair 2, A-R3).
  #
  # 2026-11-18: the last three entries were added after the orchestrator read
  # https://docs.aws.amazon.com/emr/latest/ManagementGuide/private-subnet-iampolicy.html
  # ("Sample policies for private subnets that access Amazon S3") in a browser,
  # for EMR 8.x in a private subnet in us-east-2 with logging. They are GetObject
  # buckets: the EMR repository, and the EMR 8.0.0+ / EMR Spark 8.0.0+ instance
  # data buckets. The instance-data names are REGION-SPECIFIC and differ by
  # region (for example ap-southeast-2 uses aws157-instance-data-bucket-0-prod-
  # ap-southeast-2 and -1), and the logs bucket in us-east-1 has no region
  # suffix. This project uses us-east-2 only; variables.tf restricts var.region
  # to us-east-2 so another region cannot silently use these names. The first
  # two entries (ECR layers, <region>.elasticmapreduce) are NOT on that page and
  # are kept (ECR layers for the services image, EMR artifacts for the step
  # runner); that they are needed or sufficient is UNVERIFIED.
  aws_owned_s3_read_arns = [
    "arn:aws:s3:::prod-${var.region}-starport-layer-bucket/*",
    "arn:aws:s3:::${var.region}.elasticmapreduce/*",
    "arn:aws:s3:::al2023-repos-${var.region}-de612dc2/*",
    "arn:aws:s3:::repo.${var.region}.emr.amazonaws.com/*",
    "arn:aws:s3:::aws157-instance-data-0-prod-${var.region}/*",
    "arn:aws:s3:::aws157-instance-data-1-prod-${var.region}/*",
  ]

  # EMR system logs bucket, write only (same AWS page, 2026-11-18: s3:Put* when
  # cluster logging is enabled). Kept apart from the read list on purpose; it
  # feeds the S3 gateway endpoint policy only (main.tf, network module). The
  # persistent application UI bucket (prod.<region>.appinfo.src) is not added:
  # that feature is not used.
  aws_owned_s3_write_arns = [
    "arn:aws:s3:::aws157-logs-prod-${var.region}/*",
  ]

  all_names = concat(
    values(local.bucket_names),
    [local.emr_log_bucket_name],
    values(local.table_names),
    [local.vector_bucket_name, local.ecr_repository_name, local.ecs_cluster_name, local.neptune_cluster_identifier],
    [local.ecs_service_name, local.services_log_group_name, local.states_log_group_name],
    values(local.emr_cluster_names),
    [local.state_machine_name, local.run_events_queue_name, local.run_events_dlq_name],
  )
}

check "resource_names_follow_contract" {
  assert {
    condition     = alltrue([for n in local.all_names : !can(regex("(^|[^0-9])[0-9]{12}([^0-9]|$)", n)) && !can(regex("amazonaws", n))])
    error_message = "A resource name contains a standalone 12-digit token or 'amazonaws' (Phase 11 human decision 16)."
  }

  assert {
    condition     = alltrue([for n in concat(values(local.bucket_names), [local.emr_log_bucket_name, local.vector_bucket_name]) : can(regex("^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$", n))])
    error_message = "A bucket name breaks the core grammar [a-z0-9][a-z0-9.-]{1,61}[a-z0-9]."
  }

  assert {
    condition     = alltrue([for n in values(local.table_names) : can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{2,254}$", n))])
    error_message = "A table name breaks the core grammar [A-Za-z0-9][A-Za-z0-9._-]{2,254}."
  }
}
