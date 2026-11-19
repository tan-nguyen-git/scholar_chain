# Observability (spec module 12): one small dashboard and a few alarms.
# Log groups live with their producers (compute and workflow modules), each
# encrypted with the environment key and with an explicit retention.
#
# Alarms (each standard alarm about USD 0.10 per metric-month, UNVERIFIED):
#   ecs-cpu, ecs-memory      AWS/ECS service averages
#   run-events-dlq-depth     AWS/SQS, any message in the dead-letter queue
#   dynamodb-read-throttles  AWS/DynamoDB, sum over every table (metric math)
#   dynamodb-write-throttles AWS/DynamoDB, sum over every table (metric math)
#   pipeline-not-succeeded   AWS/States, failed + timed-out + aborted (metric math)
#   emr-<runtime>-apps-failed  AWS/ElasticMapReduce, only for an enabled cluster
#   emr-<runtime>-busy-too-long AWS/ElasticMapReduce IsIdle, only for an enabled cluster
#   neptune-capacity-at-max  AWS/Neptune, only when Neptune is enabled
# Missing data is "not breaching": with desired_count 0, no cluster and no
# traffic, the alarms stay OK instead of flapping to INSUFFICIENT_DATA.
#
# Custom metrics (API latency, LLM usage, S3 Vectors client calls, errors):
# the a1 roles may publish only to var.metrics_namespace. No code publishes
# there yet: the services expose Prometheus text at /metrics
# (docs/services.md section 13) and no CloudWatch publisher exists. The
# dashboard shows a text widget that says so instead of empty graphs; a
# metric contract is Phase 13 work (service-engineer, rag-engineer).

locals {
  table_keys = sort(keys(var.table_names))

  period = 300 # 5-minute periods: the cheapest standard resolution

  throttle_alarms = {
    read  = "ReadThrottleEvents"
    write = "WriteThrottleEvents"
  }
}

# --------------------------------------------------------------- alarms

resource "aws_cloudwatch_metric_alarm" "ecs_cpu" {
  alarm_name          = "${var.name_prefix}-ecs-cpu"
  alarm_description   = "Services task CPU above ${var.ecs_cpu_alarm_percent}% for 15 minutes."
  namespace           = "AWS/ECS"
  metric_name         = "CPUUtilization"
  dimensions          = { ClusterName = var.ecs_cluster_name, ServiceName = var.ecs_service_name }
  statistic           = "Average"
  period              = local.period
  evaluation_periods  = 3
  threshold           = var.ecs_cpu_alarm_percent
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns
}

resource "aws_cloudwatch_metric_alarm" "ecs_memory" {
  alarm_name          = "${var.name_prefix}-ecs-memory"
  alarm_description   = "Services task memory above ${var.ecs_memory_alarm_percent}% for 15 minutes."
  namespace           = "AWS/ECS"
  metric_name         = "MemoryUtilization"
  dimensions          = { ClusterName = var.ecs_cluster_name, ServiceName = var.ecs_service_name }
  statistic           = "Average"
  period              = local.period
  evaluation_periods  = 3
  threshold           = var.ecs_memory_alarm_percent
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns
}

resource "aws_cloudwatch_metric_alarm" "dlq_depth" {
  alarm_name          = "${var.name_prefix}-run-events-dlq-depth"
  alarm_description   = "A run-events record could not be processed and is in the dead-letter queue."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = var.run_events_dlq_name }
  statistic           = "Maximum"
  period              = local.period
  evaluation_periods  = 1
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns
}

# One alarm per direction: the sum of the throttle events of every table.
# Nine metrics plus the expression is the 10-query limit of one alarm, so
# all tables are watched for the price of 2 alarms x 9 metrics.
resource "aws_cloudwatch_metric_alarm" "dynamodb_throttles" {
  for_each = local.throttle_alarms

  alarm_name          = "${var.name_prefix}-dynamodb-${each.key}-throttles"
  alarm_description   = "DynamoDB ${each.value} summed over every table of the environment is above 0 (the on-demand ceiling of step a2 or a hot key)."
  evaluation_periods  = 1
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns

  metric_query {
    id          = "total"
    expression  = "SUM([${join(",", [for i, k in local.table_keys : "m${i}"])}])"
    label       = "${each.value} (all tables)"
    return_data = true
  }

  dynamic "metric_query" {
    for_each = local.table_keys
    content {
      id = "m${metric_query.key}"
      metric {
        namespace   = "AWS/DynamoDB"
        metric_name = each.value
        dimensions  = { TableName = var.table_names[metric_query.value] }
        stat        = "Sum"
        period      = local.period
      }
    }
  }
}

# Repair 1 (P8-04, C5-9): failed, timed-out AND aborted executions. An
# execution that hits its own timeout ends TIMED_OUT, is not caught by the
# state machine and writes no run-events record, so this alarm is the only
# signal for the costliest case. Three alarm metrics instead of one.
resource "aws_cloudwatch_metric_alarm" "pipeline_failed" {
  alarm_name          = "${var.name_prefix}-pipeline-not-succeeded"
  alarm_description   = "A bounded-pipeline execution failed, timed out or was aborted (sum of ExecutionsFailed, ExecutionsTimedOut, ExecutionsAborted)."
  evaluation_periods  = 1
  threshold           = var.step_functions_failed_threshold
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns

  metric_query {
    id          = "notsucceeded"
    expression  = "SUM([failed, timedout, aborted])"
    label       = "Executions not succeeded"
    return_data = true
  }

  dynamic "metric_query" {
    for_each = {
      failed   = "ExecutionsFailed"
      timedout = "ExecutionsTimedOut"
      aborted  = "ExecutionsAborted"
    }
    content {
      id = metric_query.key
      metric {
        namespace   = "AWS/States"
        metric_name = metric_query.value
        dimensions  = { StateMachineArn = var.state_machine_arn }
        stat        = "Sum"
        period      = local.period
      }
    }
  }
}

# Repair 1 (C5-3): an independent bound on a HUNG cluster. EMR auto-
# termination fires only when the cluster is idle; a hung step keeps it busy.
# This alarm fires when IsIdle stayed 0 (never idle) in every hour of
# emr_max_busy_hours consecutive hours. It NOTIFIES only (CloudWatch cannot
# terminate an EMR cluster); its actions are alarm_action_arns plus
# emr_busy_alarm_action_arns. With no action ARN it only changes state in the
# console. One alarm metric per ENABLED cluster.
resource "aws_cloudwatch_metric_alarm" "emr_busy_too_long" {
  for_each = var.emr_clusters

  alarm_name          = "${var.name_prefix}-emr-${each.key}-busy-too-long"
  alarm_description   = "The ${each.key} EMR cluster has not been idle for ${var.emr_max_busy_hours} hours (hung step?). It bills until a human sets enable_emr_${each.key} = false and applies."
  namespace           = "AWS/ElasticMapReduce"
  metric_name         = "IsIdle"
  dimensions          = { JobFlowId = each.value }
  statistic           = "Maximum"
  period              = 3600
  evaluation_periods  = var.emr_max_busy_hours
  threshold           = 1
  comparison_operator = "LessThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = distinct(concat(var.alarm_action_arns, var.emr_busy_alarm_action_arns))
  ok_actions          = distinct(concat(var.alarm_action_arns, var.emr_busy_alarm_action_arns))
}

resource "aws_cloudwatch_metric_alarm" "emr_apps_failed" {
  for_each = var.emr_clusters

  alarm_name          = "${var.name_prefix}-emr-${each.key}-apps-failed"
  alarm_description   = "A YARN application (MapReduce or Spark) failed on the ${each.key} cluster."
  namespace           = "AWS/ElasticMapReduce"
  metric_name         = "AppsFailed"
  dimensions          = { JobFlowId = each.value }
  statistic           = "Maximum"
  period              = local.period
  evaluation_periods  = 1
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns
}

resource "aws_cloudwatch_metric_alarm" "neptune_capacity" {
  count = var.neptune.enabled ? 1 : 0

  alarm_name          = "${var.name_prefix}-neptune-capacity-at-max"
  alarm_description   = "Neptune Serverless has run at its maximum of ${var.neptune.max_capacity_ncu} NCU for 15 minutes (cost ceiling reached; queries may slow)."
  namespace           = "AWS/Neptune"
  metric_name         = "ServerlessDatabaseCapacity"
  dimensions          = { DBClusterIdentifier = var.neptune.cluster_identifier }
  statistic           = "Average"
  period              = local.period
  evaluation_periods  = 3
  threshold           = var.neptune.max_capacity_ncu
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
  ok_actions          = var.alarm_action_arns
}

# ------------------------------------------------------------- dashboard

locals {
  dashboard_widgets = concat(
    [
      {
        type   = "text"
        x      = 0
        y      = 0
        width  = 24
        height = 3
        properties = {
          markdown = join("\n", [
            "## ${var.name_prefix}",
            "Custom metrics (API latency, LLM usage, S3 Vectors client, errors) belong in namespace `${var.metrics_namespace}`. **No code publishes them yet** (services expose Prometheus text at /metrics). The services task is reachable only from the operator /32 addresses in services_ingress_cidrs, and only while its desired count is above 0 (no load balancer, plain HTTP; docs/services.md 4.4 and 17.1).",
          ])
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 3
        width  = 12
        height = 6
        properties = {
          title  = "ECS services CPU and memory (%)"
          region = var.region
          stat   = "Average"
          period = local.period
          metrics = [
            ["AWS/ECS", "CPUUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", var.ecs_service_name],
            ["AWS/ECS", "MemoryUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", var.ecs_service_name],
          ]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 3
        width  = 12
        height = 6
        properties = {
          title  = "Pipeline executions"
          region = var.region
          stat   = "Sum"
          period = local.period
          metrics = [
            ["AWS/States", "ExecutionsSucceeded", "StateMachineArn", var.state_machine_arn],
            ["AWS/States", "ExecutionsFailed", "StateMachineArn", var.state_machine_arn],
            ["AWS/States", "ExecutionsTimedOut", "StateMachineArn", var.state_machine_arn],
            ["AWS/States", "ExecutionsAborted", "StateMachineArn", var.state_machine_arn],
          ]
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 9
        width  = 12
        height = 6
        properties = {
          title   = "DynamoDB write throttle events, per table"
          region  = var.region
          stat    = "Sum"
          period  = local.period
          metrics = [for i, k in local.table_keys : ["AWS/DynamoDB", "WriteThrottleEvents", "TableName", var.table_names[k]]]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 9
        width  = 12
        height = 6
        properties = {
          title   = "Run-events dead-letter queue depth"
          region  = var.region
          stat    = "Maximum"
          period  = local.period
          metrics = [["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", var.run_events_dlq_name]]
        }
      },
    ],
    [for i, r in sort(keys(var.emr_clusters)) : {
      type   = "metric"
      x      = 12 * (i % 2)
      y      = 15
      width  = 12
      height = 6
      properties = {
        title  = "EMR ${r}: running and failed apps, idle"
        region = var.region
        stat   = "Maximum"
        period = local.period
        metrics = [
          ["AWS/ElasticMapReduce", "AppsRunning", "JobFlowId", var.emr_clusters[r]],
          ["AWS/ElasticMapReduce", "AppsFailed", "JobFlowId", var.emr_clusters[r]],
          ["AWS/ElasticMapReduce", "IsIdle", "JobFlowId", var.emr_clusters[r]],
        ]
      }
    }],
    # Phase 15 (experiment B): requested versus running capacity over time.
    # Metric names are from memory of the EMR managed scaling metric list and
    # are UNVERIFIED; check them in the console metric picker on the first run.
    [for i, r in sort(keys(var.emr_clusters)) : {
      type   = "metric"
      x      = 12 * (i % 2)
      y      = 27
      width  = 12
      height = 6
      properties = {
        title  = "EMR ${r}: requested and running capacity"
        region = var.region
        stat   = "Maximum"
        period = local.period
        metrics = [
          ["AWS/ElasticMapReduce", "TotalNodesRequested", "JobFlowId", var.emr_clusters[r]],
          ["AWS/ElasticMapReduce", "TotalNodesRunning", "JobFlowId", var.emr_clusters[r]],
          ["AWS/ElasticMapReduce", "CoreNodesRunning", "JobFlowId", var.emr_clusters[r]],
          ["AWS/ElasticMapReduce", "YARNMemoryAvailablePercentage", "JobFlowId", var.emr_clusters[r]],
          ["AWS/ElasticMapReduce", "ContainerPending", "JobFlowId", var.emr_clusters[r]],
        ]
      }
    }],
    var.neptune.enabled ? [{
      type   = "metric"
      x      = 0
      y      = 21
      width  = 12
      height = 6
      properties = {
        title   = "Neptune Serverless capacity (NCU)"
        region  = var.region
        stat    = "Average"
        period  = local.period
        metrics = [["AWS/Neptune", "ServerlessDatabaseCapacity", "DBClusterIdentifier", var.neptune.cluster_identifier]]
      }
    }] : [],
  )
}

resource "aws_cloudwatch_dashboard" "this" {
  dashboard_name = var.name_prefix
  dashboard_body = jsonencode({ widgets = local.dashboard_widgets })
}
