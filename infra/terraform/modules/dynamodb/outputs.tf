# Names and ARNs only; nothing here is a secret.

output "table_names" {
  description = "Table names by role."
  value       = { for k, t in aws_dynamodb_table.this : k => t.name }
}

output "table_arns" {
  description = "Table ARNs by role."
  value       = { for k, t in aws_dynamodb_table.this : k => t.arn }
}

output "ttl_tables" {
  description = "Table roles with time-to-live enabled on expiresAt."
  value       = sort([for k, v in local.tables : k if v.ttl])
}

output "point_in_time_recovery_tables" {
  description = "Table roles with point-in-time recovery enabled."
  value       = sort(var.point_in_time_recovery_tables)
}
