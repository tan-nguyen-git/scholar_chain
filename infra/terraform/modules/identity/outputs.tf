# No output carries a secret value: the secrets have no value in Terraform,
# and only their ARNs are exported.

output "kms_key_arn" {
  description = "ARN of the environment customer-managed KMS key."
  value       = aws_kms_key.env.arn
}

output "kms_key_alias" {
  description = "Alias of the environment KMS key."
  value       = aws_kms_alias.env.name
}

output "api_key_secret_arns" {
  description = "ARNs of the secret records (Anthropic and Voyage API keys, services query token); no values."
  value       = { for k, s in aws_secretsmanager_secret.api_key : k => s.arn }
}

output "role_arns" {
  description = "IAM role ARNs by purpose."
  value = {
    ecs_execution     = aws_iam_role.ecs_execution.arn
    runtime           = aws_iam_role.runtime.arn
    loader            = aws_iam_role.loader.arn
    emr_service       = aws_iam_role.emr_service.arn
    emr_instance      = aws_iam_role.emr_instance.arn
    states            = aws_iam_role.states.arn
    neptune_s3_loader = aws_iam_role.neptune_s3_loader.arn
    deployment        = aws_iam_role.deployment.arn
  }
}

output "emr_instance_profile_name" {
  description = "Instance profile for EMR EC2 nodes."
  value       = aws_iam_instance_profile.emr_instance.name
}

output "emr_instance_profile_arn" {
  description = "Instance profile ARN for EMR EC2 nodes (step a3 EMR module)."
  value       = aws_iam_instance_profile.emr_instance.arn
}
