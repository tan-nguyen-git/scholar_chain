# Runtime compute (spec module 10): ECR repository, ECS cluster, ONE Fargate
# task definition and service for the services image.
#
# Consolidation justification (spec line 1823, human decisions 8-9): the
# repository has ONE deployable service module, `services` (CLAUDE.md module
# table), which composes the query, graph retrieval, vector retrieval,
# ranking, synthesis, verification and job workers in one process
# (docs/services.md sections 5 and 14). Splitting it into seven services would
# create seven task definitions of the same jar. Independent scaling is kept
# where it matters: the service's desired count is its own bounded variable,
# and the Hadoop and Spark batch work scales on EMR, not here. A separate
# query-worker service is a later option once a queue consumer exists.
#
# REACHABLE ONLY WHEN THE HUMAN OPTS IN (Phase 15 route a). The default stays
# closed: no load balancer or target group exists; an ingress rule exists only
# when services_ingress_cidrs lists the human address(es) (plain HTTP). Before
# Phase 15 route (a): the image bakes the export and the configuration, the
# environment root builds the command (var.container_command) from the export
# directory, run ID and uri-prefix values, and sets the bind variables. The
# command stays empty (the task would exit 2) until the human supplies the
# uri-prefix FROM side. The opt-in bind serves plain HTTP with /healthz and
# /readyz unauthenticated and the bearer token in the clear (docs/services.md
# 4.4, 17.1 items 1 and 4); a fronting load balancer or Pekko HTTP 1.4.x is the
# later hardening.
#
# Internal discovery: none. One service has no peers to find, and a Cloud Map
# namespace would add a private hosted zone (standing monthly charge) for
# nothing. Neptune, DynamoDB, S3 and S3 Vectors are reached by their AWS
# endpoints, not by discovery.

# ------------------------------------------------------------------- ECR

resource "aws_ecr_repository" "services" {
  name = var.ecr_repository_name

  # Immutable tags: a Git SHA tag can never be moved to another image, so
  # the deployed revision is exactly the commit (spec line 1819).
  image_tag_mutability = "IMMUTABLE"

  image_scanning_configuration {
    scan_on_push = true # basic scanning, no charge (UNVERIFIED price)
  }

  encryption_configuration {
    encryption_type = "KMS"
    kms_key         = var.kms_key_arn
  }

  # Deletion safeguard: a repository with images cannot be destroyed unless
  # cleanup_mode is set.
  force_delete = var.force_delete_repository

  tags = { Name = var.ecr_repository_name }

  # Lifecycle decision (stateful): images are rebuildable from Git, but the
  # previous release is the rollback target, so the repository is protected
  # by force_delete = false outside cleanup and by the lifecycle policy
  # below keeping the last ecr_keep_images images.
}

resource "aws_ecr_lifecycle_policy" "services" {
  repository = aws_ecr_repository.services.name

  policy = jsonencode({
    rules = [
      {
        rulePriority = 1
        description  = "Expire untagged images (failed or interrupted pushes) after 1 day"
        selection = {
          tagStatus   = "untagged"
          countType   = "sinceImagePushed"
          countUnit   = "days"
          countNumber = 1
        }
        action = { type = "expire" }
      },
      {
        rulePriority = 2
        description  = "Keep only the newest ${var.ecr_keep_images} images (current release plus rollback targets)"
        selection = {
          tagStatus   = "any"
          countType   = "imageCountMoreThan"
          countNumber = var.ecr_keep_images
        }
        action = { type = "expire" }
      },
    ]
  })
}

# ------------------------------------------------------------------- ECS

resource "aws_ecs_cluster" "this" {
  name = var.ecs_cluster_name

  # Container Insights off: it publishes per-task custom metrics, a cost that
  # the AWS/ECS service metrics used by the alarms do not have. Turn on for a
  # short diagnosis window if needed.
  setting {
    name  = "containerInsights"
    value = "disabled"
  }

  tags = { Name = var.ecs_cluster_name }
}

resource "aws_ecs_cluster_capacity_providers" "this" {
  cluster_name = aws_ecs_cluster.this.name

  # On-demand FARGATE only. FARGATE_SPOT is not used: the service holds its
  # jobs in memory (docs/services.md 17.1 item 5), so a Spot interruption
  # would lose running jobs.
  capacity_providers = ["FARGATE"]

  default_capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
  }
}

resource "aws_cloudwatch_log_group" "services" {
  name              = var.log_group_name
  retention_in_days = var.log_retention_days
  kms_key_id        = var.kms_key_arn

  tags = { Name = var.log_group_name }

  # Lifecycle decision: destroyed with the environment. Request logs carry
  # route templates, statuses and IDs only (docs/services.md section 13);
  # any log line needed as evidence is copied into docs/agent-runs before
  # cleanup.
}

locals {
  container_name = "services"

  container_definition = {
    name      = local.container_name
    image     = "${aws_ecr_repository.services.repository_url}:${var.image_tag}"
    essential = true
    command   = length(var.container_command) > 0 ? var.container_command : null

    # The image already runs as UID 10001 (packaging/Dockerfile line 15).
    user                   = "10001:10001"
    readonlyRootFilesystem = false # the JVM writes temporary files; no volume is mounted

    portMappings = [{
      containerPort = var.container_port
      protocol      = "tcp"
    }]

    environment = [for k in sort(keys(var.environment_variables)) : { name = k, value = var.environment_variables[k] }]

    # Values are fetched by ECS with the execution role at task start; the
    # task definition holds ARNs only, so no value is in Terraform state,
    # plan output or the ECS API.
    secrets = [for k in sort(keys(var.secret_environment)) : { name = k, valueFrom = var.secret_environment[k] }]

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.services.name
        awslogs-region        = var.region
        awslogs-stream-prefix = local.container_name
      }
    }
  }
}

resource "aws_ecs_task_definition" "services" {
  family                   = var.service_name
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = tostring(var.task_cpu)
  memory                   = tostring(var.task_memory_mib)
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = var.cpu_architecture
  }

  container_definitions = jsonencode([local.container_definition])

  tags = { Name = var.service_name }
}

resource "aws_ecs_service" "services" {
  name            = var.service_name
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.services.arn
  desired_count   = var.desired_count
  launch_type     = "FARGATE"

  # Never more than desired_count tasks during a deployment (at most 100%,
  # bounded cost); 0% minimum allows the single task to be replaced.
  deployment_minimum_healthy_percent = 0
  deployment_maximum_percent         = 100

  deployment_circuit_breaker {
    enable   = true
    rollback = true # a task that never becomes healthy rolls back to the previous revision
  }

  network_configuration {
    subnets          = var.subnet_ids
    security_groups  = var.security_group_ids
    assign_public_ip = true # human decision: public-subnet task, no NAT; inbound only from the optional services_ingress_cidrs rule (default none)
  }

  enable_execute_command = false # no interactive shell into the task
  propagate_tags         = "SERVICE"
  wait_for_steady_state  = false

  tags = { Name = var.service_name }

  lifecycle {
    # Repair 1 (S6-01): Terraform registers every revision of this family
    # (image tag = the planned Git SHA, environment, secrets, size, roles),
    # and scripts/deploy.sh points the service at exactly that revision
    # (output task_definition_arn) after the human's apply and the image
    # push, so Terraform-side changes do reach the service. ignore_changes
    # stays so an apply does not switch the service to an image that is not
    # pushed yet, and so a rollback (scripts/rollback.sh, which registers an
    # image-only revision) is not undone by the next apply.
    ignore_changes = [task_definition]
  }
}
