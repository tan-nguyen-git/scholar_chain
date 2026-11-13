# Names, ARNs and URLs only. The task definition holds secret ARNs, never
# values; only its revision ARN is exported (repair 1, S6-01), never its
# content.

output "ecr_repository_url" {
  description = "Repository URL (push <url>:<git sha>)."
  value       = aws_ecr_repository.services.repository_url
}

output "ecs_cluster_name" {
  description = "ECS cluster name."
  value       = aws_ecs_cluster.this.name
}

output "service_name" {
  description = "ECS service name."
  value       = aws_ecs_service.services.name
}

output "task_definition_family" {
  description = "Task definition family."
  value       = aws_ecs_task_definition.services.family
}

output "task_definition_arn" {
  description = "ARN of the Terraform-managed task definition revision (the one scripts/deploy.sh releases). An ARN only: it contains the account ID, so scripts never print it."
  value       = aws_ecs_task_definition.services.arn
}

output "log_group_name" {
  description = "Services log group."
  value       = aws_cloudwatch_log_group.services.name
}

output "sizing" {
  description = "Fargate size and desired count."
  value = {
    cpu              = var.task_cpu
    memory_mib       = var.task_memory_mib
    desired_count    = var.desired_count
    cpu_architecture = var.cpu_architecture
  }
}
