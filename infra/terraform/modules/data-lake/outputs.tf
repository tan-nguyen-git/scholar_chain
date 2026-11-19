# Names and ARNs only; nothing here is a secret.

output "bucket_names" {
  description = "Bucket names by role (core config storage.*Bucket)."
  value       = { for k, b in aws_s3_bucket.this : k => b.bucket }
}

output "bucket_arns" {
  description = "Bucket ARNs by role."
  value       = { for k, b in aws_s3_bucket.this : k => b.arn }
}

output "emr_log_bucket_name" {
  description = "Name of the separate EMR log bucket."
  value       = aws_s3_bucket.emr_logs.bucket
}

output "emr_log_bucket_arn" {
  description = "ARN of the separate EMR log bucket."
  value       = aws_s3_bucket.emr_logs.arn
}

output "prefixes" {
  description = "Key prefixes that stand in for separate artifact, log, report and scratch buckets (all in the curated bucket)."
  value = {
    bucket    = aws_s3_bucket.this["curated"].bucket
    artifacts = "artifacts/"
    logs      = "logs/"
    reports   = "reports/"
    scratch   = var.scratch_prefixes
  }
}
