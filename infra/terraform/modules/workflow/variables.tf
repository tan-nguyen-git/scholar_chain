variable "state_machine_name" {
  description = "Step Functions state machine name (naming.tf)."
  type        = string
}

variable "states_role_arn" {
  description = "Step Functions role (a1 identity module, plus the run-events SendMessage grant)."
  type        = string
}

variable "log_group_name" {
  description = "State machine log group, under the environment log prefix (a1 KMS key policy condition)."
  type        = string
}

variable "log_retention_days" {
  description = "Log retention in days."
  type        = number
}

variable "kms_key_arn" {
  description = "Environment KMS key (log group encryption)."
  type        = string
}

variable "run_events_queue_name" {
  description = "SQS queue that receives one outcome record per pipeline execution."
  type        = string
}

variable "run_events_dlq_name" {
  description = "Dead-letter queue of the run-events queue."
  type        = string
}

variable "hadoop_main_class" {
  description = "Main class of the hadoop job jar."
  type        = string
  # Default: the JobMain CLI (docs/hadoop-jobs.md line 294). As built it is a
  # LOCAL-runner CLI (repair 1, F4): no cluster entry point exists yet
  # (open for hadoop-engineer); change this value when one does.
  default = "scholarchain.hadoop.runtime.JobMain"
}

variable "step_timeout_seconds" {
  description = "Timeout of one EMR step, seconds."
  type        = number
  # Default 7200 (2 hours): far above a bounded 100,000-work stage
  # (ASSUMPTION; no EMR run has been measured). IF the timeout cancels the EMR
  # step (UNVERIFIED, see main.tf and the README), a hung step is bounded to
  # 2 cluster-hours, about USD 1.49 at the default size (2 x 0.745 including
  # EBS, UNVERIFIED prices); if it does not, this timeout bounds
  # nothing on the cluster (round 4, C-4).
  default = 7200

  validation {
    condition     = var.step_timeout_seconds >= 300 && var.step_timeout_seconds <= 14400
    error_message = "step_timeout_seconds must be 300 to 14400."
  }
}

variable "execution_timeout_seconds" {
  description = "Timeout of one whole execution, seconds."
  type        = number
  # Default 14400 (4 hours): the execution bound used in the README
  # worst-case table. A longer execution ends as TIMED_OUT (not FAILED, and
  # with no run-events record); the pipeline-not-succeeded alarm counts it.
  # Whether the running EMR step is cancelled then is UNVERIFIED.
  default = 14400

  validation {
    condition     = var.execution_timeout_seconds >= 600 && var.execution_timeout_seconds <= 28800
    error_message = "execution_timeout_seconds must be 600 to 28800."
  }
}

variable "max_hadoop_stages" {
  description = "Upper bound on hadoopStages items one execution may run (checked by the state machine)."
  type        = number
  # Default 12: the hadoop JobMain has 10 jobs (docs/hadoop-jobs.md line 297)
  # plus room for a rerun of two; a longer list is refused before any step.
  default = 12
}

variable "message_retention_seconds" {
  description = "Run-events queue retention, seconds."
  type        = number
  # Default 1209600 (14 days, the SQS maximum): the run record must survive
  # until the run script or the human reads it; covers the course timeline.
  default = 1209600
}

variable "max_receive_count" {
  description = "Receives before a run-events message moves to the dead-letter queue."
  type        = number
  # Default 3: a record that a reader fails to process three times is kept
  # aside for the human instead of being retried forever.
  default = 3
}
