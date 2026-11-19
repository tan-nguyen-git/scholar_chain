# No output carries a secret value. Secret records are exported by ARN only;
# budget alert emails are not exported.

output "region" {
  description = "Region of the environment."
  value       = var.region
}

output "names" {
  description = "Resource names decided for this environment (feed the core configuration). name_suffix and environment are read by scripts/plan.sh and scripts/cleanup.sh to refuse a plan whose values differ from the applied ones (repair 1, S3-3)."
  value = {
    environment    = var.environment
    name_suffix    = var.name_suffix
    buckets        = local.bucket_names
    tables         = local.table_names
    vector_bucket  = local.vector_bucket_name
    vector_indexes = local.vector_index_names
    ecr_repository = local.ecr_repository_name
    ecs_cluster    = local.ecs_cluster_name
    log_prefix     = local.log_group_prefix
  }
}

output "budget" {
  description = "Budget name, limit and alert thresholds (notification only; not an enforced cap)."
  value = {
    name       = module.foundation.budget_name
    limit_usd  = module.foundation.budget_limit_usd
    thresholds = module.foundation.budget_alert_thresholds_usd
  }
}

output "network" {
  description = "VPC, subnets, security groups and endpoints."
  value = {
    vpc_id              = module.network.vpc_id
    availability_zones  = module.network.availability_zones
    public_subnet_ids   = module.network.public_subnet_ids
    app_subnet_ids      = module.network.app_subnet_ids
    data_subnet_ids     = module.network.data_subnet_ids
    security_group_ids  = module.network.security_group_ids
    gateway_endpoints   = module.network.gateway_endpoint_ids
    interface_endpoints = module.network.interface_endpoint_ids
  }
}

output "data" {
  description = "Data stores of step a2: names, ARNs and shapes only (no secret; the Neptune endpoint is a host name that needs IAM authentication and the workload security groups)."
  value = {
    cleanup_mode    = var.cleanup_mode
    buckets         = module.data_lake.bucket_names
    bucket_prefixes = module.data_lake.prefixes
    tables          = module.dynamodb.table_names
    ttl_tables      = module.dynamodb.ttl_tables
    pitr_tables     = module.dynamodb.point_in_time_recovery_tables
    neptune = {
      enabled             = module.neptune.enabled
      deletion_protection = var.neptune_deletion_protection && !var.cleanup_mode
      cluster             = module.neptune.cluster_identifier
      endpoint            = module.neptune.endpoint
      port                = module.neptune.port
      capacity_ncu        = module.neptune.capacity_ncu
    }
    vectors = {
      bucket  = module.vectors.vector_bucket_name
      indexes = module.vectors.index_names
      shape   = module.vectors.index_shape
    }
  }
}

output "emr" {
  description = "EMR clusters by runtime: enabled flag, cluster ID (null when disabled), release label, capacity. No secret."
  value = {
    for k, m in module.emr : k => {
      enabled       = m.enabled
      cluster_id    = m.cluster_id
      cluster_name  = m.cluster_name
      release_label = m.release_label
      capacity      = m.capacity
    }
  }
}

output "compute" {
  description = "ECR repository URL, ECS cluster, service, task family, the Terraform-managed task definition revision ARN (no content; it holds secret ARNs, never values), log group and size."
  value = {
    ecr_repository_url     = module.compute.ecr_repository_url
    ecs_cluster            = module.compute.ecs_cluster_name
    service                = module.compute.service_name
    task_definition_family = module.compute.task_definition_family
    task_definition_arn    = module.compute.task_definition_arn # repair 1, S6-01: what deploy.sh releases
    log_group              = module.compute.log_group_name
    sizing                 = module.compute.sizing
    # Phase 15 (2026-11-18): derived from configuration, not a literal. True only
    # when at least one operator /32 is in services_ingress_cidrs AND at least one
    # task is wanted. It states what the configuration allows, not that a task is
    # healthy: it does not check the container command, the baked export or the
    # secret records. There is no load balancer; HTTP is plain; every route but
    # /healthz and /readyz needs the bearer token. Observed 2026-11-18: the service
    # answered from one operator /32 with services_ingress_cidrs set and count 1.
    reachable = length(var.services_ingress_cidrs) > 0 && var.services_desired_count > 0
  }
}

output "workflow" {
  description = "Bounded-pipeline state machine and run-events queues."
  value = {
    state_machine_arn = module.workflow.state_machine_arn
    run_events_queue  = module.workflow.run_events_queue_url
    run_events_dlq    = module.workflow.run_events_dlq_name
    log_group         = module.workflow.log_group_name
    eventbridge_rules = [] # none created
  }
}

output "observability" {
  description = "Dashboard, alarms and the custom metric namespace."
  value = {
    dashboard         = module.observability.dashboard_name
    alarms            = module.observability.alarm_names
    metrics_namespace = module.observability.metrics_namespace
  }
}

output "identity" {
  description = "KMS key, secret record ARNs (no values) and role ARNs."
  value = {
    kms_key_arn               = module.identity.kms_key_arn
    kms_key_alias             = module.identity.kms_key_alias
    api_key_secret_arns       = module.identity.api_key_secret_arns
    role_arns                 = module.identity.role_arns
    emr_instance_profile_name = module.identity.emr_instance_profile_name
  }
}
