variable "region" {
  description = "AWS Region (awslogs driver)."
  type        = string
}

variable "ecr_repository_name" {
  description = "ECR repository name (naming.tf; the a1 execution and deployment roles are scoped to it)."
  type        = string
}

variable "ecs_cluster_name" {
  description = "ECS cluster name (naming.tf)."
  type        = string
}

variable "service_name" {
  description = "ECS service and task-definition family name. Must start with the environment name prefix (a1 deployment and Step Functions grants)."
  type        = string
}

variable "log_group_name" {
  description = "CloudWatch log group of the services container. Must be under <log_group_prefix>/ecs/ (a1 execution role grant)."
  type        = string
}

variable "log_retention_days" {
  description = "Log retention in days."
  type        = number
}

variable "kms_key_arn" {
  description = "Environment KMS key (ECR images and the log group)."
  type        = string
}

variable "force_delete_repository" {
  description = "Allow destroying a repository that still holds images (cleanup_mode)."
  type        = bool
  # Default false: a non-empty repository cannot be destroyed.
  default = false
}

variable "ecr_keep_images" {
  description = "How many images the ECR lifecycle policy keeps."
  type        = number
  # Default 10: every Git-SHA image of the course timeline fits (a few deploys
  # a day), and the images that rollback may need stay available; about
  # 10 x 0.3 GB x USD 0.10 per GB-month = USD 0.30 per month (UNVERIFIED).
  default = 10

  validation {
    condition     = var.ecr_keep_images >= 2 && var.ecr_keep_images <= 30
    error_message = "ecr_keep_images must be 2 to 30 (at least the current and the previous release)."
  }
}

variable "image_tag" {
  description = "Full 40-character Git commit SHA of the services image. Never 'latest'."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-f]{40}$", var.image_tag))
    error_message = "image_tag must be a full 40-character lowercase Git SHA (immutable tags; never latest)."
  }
}

variable "cpu_architecture" {
  description = "Fargate CPU architecture of the image: ARM64 or X86_64."
  type        = string
  # Default ARM64: `sbt dockerLocal` on the human's Apple-silicon machine
  # builds a linux/arm64 image, and Graviton Fargate is about 20% cheaper
  # (UNVERIFIED price ratio). Set X86_64 if the image is built for amd64.
  default = "ARM64"

  validation {
    condition     = contains(["ARM64", "X86_64"], var.cpu_architecture)
    error_message = "cpu_architecture must be ARM64 or X86_64."
  }
}

variable "task_cpu" {
  description = "Fargate task CPU units."
  type        = number
  # Default 512 (0.5 vCPU). This is NOT the smallest size that pairs with
  # 1024 MiB: Fargate also accepts 256 CPU with 1024 MiB (UNVERIFIED offline),
  # about USD 0.008 per hour cheaper per task (UNVERIFIED). 512 is chosen for
  # JVM startup and request handling headroom; that is an assumption, not a
  # measurement (round 4, C-1). 256 stays selectable.
  default = 512

  validation {
    condition     = contains([256, 512, 1024], var.task_cpu)
    error_message = "task_cpu must be 256, 512 or 1024 (bounded)."
  }
}

variable "task_memory_mib" {
  description = "Fargate task memory, MiB."
  type        = number
  # Default 1024: the image sets -XX:MaxRAMPercentage=75 (packaging/Dockerfile
  # ENTRYPOINT), so the JVM heap is about 768 MiB; 512 MiB would leave about
  # 384 MiB for Pekko HTTP, the runtime and its in-memory job state.
  default = 1024

  validation {
    condition     = var.task_memory_mib >= 512 && var.task_memory_mib <= 2048
    error_message = "task_memory_mib must be 512 to 2048 (bounded)."
  }

  # Round 4 (C-2): Fargate accepts only listed CPU and memory pairs
  # (UNVERIFIED offline, documented AWS sizing). Within the bounds above:
  # 256 CPU with 512, 1024 or 2048 MiB; 512 CPU with 1024 or 2048 MiB;
  # 1024 CPU with 2048 MiB. Anything else would fail at task-definition
  # registration, during the human's apply.
  validation {
    condition = contains(
      lookup({ "256" = [512, 1024, 2048], "512" = [1024, 2048], "1024" = [2048] }, tostring(var.task_cpu), []),
      var.task_memory_mib
    )
    error_message = "task_cpu and task_memory_mib are not a valid Fargate pair: 256 with 512, 1024 or 2048; 512 with 1024 or 2048; 1024 with 2048."
  }
}

variable "desired_count" {
  description = "Desired task count of the services service."
  type        = number
  # Default 0: as built the service cannot be reached (no load balancer or
  # ingress rule; the container command is empty by default; the image carries
  # no export or configuration) and Main needs a local export directory and
  # the token variables, so a running task only costs money. The bind is
  # configurable since Phase 13 step a1 (--bind-host with
  # --allow-non-loopback-bind; docs/services.md 4.4 and 17.1). Set 1 for a
  # bounded smoke window once an ingress, a command and an export exist.
  default = 0

  validation {
    condition     = var.desired_count >= 0 && var.desired_count <= 2
    error_message = "desired_count must be 0 to 2 (above 1 needs the human's approval with a cost estimate)."
  }
}

variable "container_port" {
  description = "Port the services process listens on inside the container."
  type        = number
  # Default 8080: Main's --port default (docs/services.md section 14). No
  # security group admits it; it is declared for the task definition only.
  default = 8080
}

variable "container_command" {
  description = "Arguments after the image entrypoint (Main's --export-dir, --spark-run, --port). Empty uses none."
  type        = list(string)
  # Default [] : no valid value exists yet. Main requires --export-dir (a
  # local directory) and --spark-run; the image carries no export. Phase 13
  # composition decides these. With [] the container exits 2 at start.
  default = []
}

variable "environment_variables" {
  description = "Plain (non-secret) environment variables for the container: SCHOLARCHAIN_* configuration names and values derived from Terraform names."
  type        = map(string)
  default     = {}
}

variable "secret_environment" {
  description = "Container environment variable name to Secrets Manager secret ARN. Values are injected by ECS through the execution role; Terraform never sees them."
  type        = map(string)
  default     = {}
}

variable "execution_role_arn" {
  description = "ECS task execution role (a1)."
  type        = string
}

variable "task_role_arn" {
  description = "Runtime task role (a1)."
  type        = string
}

variable "subnet_ids" {
  description = "Public subnets of the runtime task (human decision: public IP, no NAT)."
  type        = list(string)
}

variable "security_group_ids" {
  description = "Security groups of the runtime task (a1 runtime_egress: no inbound, outbound 443 and Neptune)."
  type        = list(string)
}
