output "dashboard_name" {
  description = "CloudWatch dashboard name."
  value       = aws_cloudwatch_dashboard.this.dashboard_name
}

output "alarm_names" {
  description = "Every alarm of the environment."
  value = concat(
    [
      aws_cloudwatch_metric_alarm.ecs_cpu.alarm_name,
      aws_cloudwatch_metric_alarm.ecs_memory.alarm_name,
      aws_cloudwatch_metric_alarm.dlq_depth.alarm_name,
      aws_cloudwatch_metric_alarm.pipeline_failed.alarm_name,
    ],
    [for a in aws_cloudwatch_metric_alarm.dynamodb_throttles : a.alarm_name],
    [for a in aws_cloudwatch_metric_alarm.emr_apps_failed : a.alarm_name],
    [for a in aws_cloudwatch_metric_alarm.emr_busy_too_long : a.alarm_name],
    aws_cloudwatch_metric_alarm.neptune_capacity[*].alarm_name,
  )
}

output "metrics_namespace" {
  description = "Custom metric namespace (equals the a1 PutMetricData condition)."
  value       = var.metrics_namespace
}
