variable "name_prefix" {
  description = "Resource name prefix, for example scholarchain-course."
  type        = string
}

variable "region" {
  description = "AWS Region of the dashboard widgets."
  type        = string
}

variable "metrics_namespace" {
  description = "Custom metric namespace. Must equal the cloudwatch:namespace condition of the a1 runtime, loader and EMR roles."
  type        = string
}

variable "ecs_cluster_name" {
  description = "ECS cluster name."
  type        = string
}

variable "ecs_service_name" {
  description = "ECS service name."
  type        = string
}

variable "table_names" {
  description = "DynamoDB table names by role (at most 9: one alarm holds at most 10 metric queries, 9 metrics plus the sum)."
  type        = map(string)

  validation {
    condition     = length(var.table_names) <= 9
    error_message = "At most 9 tables fit in one metric-math throttle alarm (9 metrics plus the expression)."
  }
}

variable "run_events_dlq_name" {
  description = "Dead-letter queue whose depth is alarmed."
  type        = string
}

variable "state_machine_arn" {
  description = "Bounded-pipeline state machine ARN."
  type        = string
}

variable "emr_clusters" {
  description = "EMR clusters to alarm on: runtime name to cluster ID. Only enabled clusters are passed (the IDs are null otherwise)."
  type        = map(string)
  default     = {}
}

variable "neptune" {
  description = "Neptune alarm input: enabled flag, cluster identifier and the maximum NCU."
  type = object({
    enabled            = bool
    cluster_identifier = string
    max_capacity_ncu   = number
  })
}

variable "alarm_action_arns" {
  description = "Actions (for example an SNS topic ARN) for every alarm. Empty means the alarms only change state on the dashboard and in the console."
  type        = list(string)
  # Default [] (0 actions): an SNS topic encrypted with the environment key
  # would need a CloudWatch statement in the key policy (a security change);
  # the AWS Budgets e-mails of step a1 are the paging path for cost. Supply a
  # topic ARN here to page on alarms.
  default = []
}

variable "ecs_cpu_alarm_percent" {
  description = "ECS service average CPU alarm threshold, percent."
  type        = number
  # Default 85: sustained above this the 0.5 vCPU task is saturated and
  # route timeouts follow (docs/services.md section 4).
  default = 85
}

variable "ecs_memory_alarm_percent" {
  description = "ECS service average memory alarm threshold, percent."
  type        = number
  # Default 90: the heap is 75% of the task (packaging/Dockerfile); above 90%
  # the JVM is close to -XX:+ExitOnOutOfMemoryError.
  default = 90
}

variable "step_functions_failed_threshold" {
  description = "Failed, timed-out or aborted pipeline executions in 5 minutes that raise the alarm."
  type        = number
  # Default 1: every bounded run that did not succeed must be looked at.
  default = 1
}

variable "emr_max_busy_hours" {
  description = "Hours an enabled EMR cluster may stay busy (never idle) before the busy-too-long alarm fires."
  type        = number
  # Default 5: the 4-hour execution timeout plus one hour for provisioning
  # and the idle wait. A cluster that is still busy then is most likely a
  # hung step that no timeout ended (UNVERIFIED Step Functions behaviour).
  # At about USD 0.75 per cluster-hour (UNVERIFIED) the alarm fires after
  # about USD 3.7 of cluster time.
  default = 5

  validation {
    condition     = var.emr_max_busy_hours >= 1 && var.emr_max_busy_hours <= 24 && floor(var.emr_max_busy_hours) == var.emr_max_busy_hours
    error_message = "emr_max_busy_hours must be a whole number of hours from 1 to 24."
  }
}

variable "emr_busy_alarm_action_arns" {
  description = "Extra actions (for example an SNS topic ARN the human reads) for the EMR busy-too-long alarm, in addition to alarm_action_arns."
  type        = list(string)
  # Default [] (0): no SNS topic exists in this configuration (an encrypted
  # topic would need a key-policy change). Without an action the alarm only
  # changes state in the console; the AWS Budgets e-mails stay the paging path.
  default = []
}
