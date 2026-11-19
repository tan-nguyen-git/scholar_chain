# Workflow and messaging (spec module 11).
#
# Step Functions: ONE standard state machine for the bounded pipeline, using
# the a1 states role. Steps are proportionate to what is packaged today:
# `sbt packageJobs` builds exactly two jars, the hadoop job jar and the spark
# job jar (build.sbt line 574). Entity resolution (ResolveMain) has no
# packaged jar and no documented cluster launch (docs/entity-resolution.md
# line 290), so it is NOT a state; the Spark step reads its assignment file
# from S3 by argument. Nothing here starts an execution.
#
# Execution input (built by the bounded-pipeline script of step a4):
#   {
#     "runId": "run-...",
#     "clusterIds": { "mapreduce": "j-...", "spark": "j-..." },  (each optional)
#     "artifacts": { "hadoopJar": "s3://<curated>/artifacts/<sha>/scholarchain-hadoop-jobs.jar" },
#     "hadoopStages": [ { "name": "dblp-extract", "args": ["job=dblp-extract", ...] }, ... ],  (optional)
#     "spark": { "args": ["spark-submit", "--deploy-mode", "cluster", "--class", "scholarchain.spark.AnalyticsMain", "s3://.../scholarchain-spark-jobs.jar", ...] }  (optional)
#   }
# The two runtimes live on two clusters (modules/emr), so the usual order is
# two executions: Hadoop stages on the mapreduce cluster, then the Spark
# step on the spark cluster. Each cluster then only idles between its own
# steps, under its auto-termination timeout.
#
# Every step is bounded by step_timeout_seconds and the execution by
# execution_timeout_seconds. Success, a caught step failure (including a step
# timeout) and a refused input are sent to the run-events queue as one small
# record (run ID, status, execution ARN, error name only; no arguments, no
# cause text). NOT recorded in the queue (repair 1, P8-04): an execution that
# hits execution_timeout_seconds (status TIMED_OUT; the execution-level
# timeout is not caught by the Catch blocks, UNVERIFIED AWS semantics), an
# execution stopped by hand (ABORTED), and a failed SendMessage. Those show
# only in the execution history and in the pipeline-not-succeeded alarm
# (observability module: failed + timed out + aborted). Whether a Task or
# execution timeout CANCELS the running EMR step is UNVERIFIED offline; if it
# does not, the step keeps the cluster busy after the timeout (see the EMR
# module, "Lifetime").
#
# SQS: one run-events queue plus its dead-letter queue. Justification: the
# state machine is a real producer, and the run script (step a4) or the human
# reads the outcome from it. A query-job queue is NOT created:
# docs/services.md section 9 runs jobs in-process with their state in the
# query-job DynamoDB table, and no code consumes a queue.
#
# EventBridge: no rule is created. The only rules involved are the managed
# rules Step Functions creates for its .sync EMR integration (a1
# roles_workflow.tf, sfn_managed_rules); nothing else is scheduled or
# event-driven.

data "aws_partition" "current" {}

# ------------------------------------------------------------------- SQS

resource "aws_sqs_queue" "run_events_dlq" {
  name                      = var.run_events_dlq_name
  message_retention_seconds = var.message_retention_seconds

  # SSE-SQS (SQS-owned key): encryption at rest without a KMS key-policy
  # change or per-message KMS charges. The records hold run IDs and status
  # names only.
  sqs_managed_sse_enabled = true

  tags = { Name = var.run_events_dlq_name }
}

resource "aws_sqs_queue" "run_events" {
  name                       = var.run_events_queue_name
  message_retention_seconds  = var.message_retention_seconds
  visibility_timeout_seconds = 60 # a reader handles one small JSON record
  receive_wait_time_seconds  = 20 # long polling: fewer empty receives
  sqs_managed_sse_enabled    = true

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.run_events_dlq.arn
    maxReceiveCount     = var.max_receive_count
  })

  tags = { Name = var.run_events_queue_name }

  # Lifecycle decision: both queues are destroyed with the environment.
  # The run record of an execution is also in the Step Functions execution
  # history (90 days) and in the run ledger written by the jobs.
}

resource "aws_sqs_queue_redrive_allow_policy" "run_events_dlq" {
  queue_url = aws_sqs_queue.run_events_dlq.id

  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue"
    sourceQueueArns   = [aws_sqs_queue.run_events.arn]
  })
}

# ------------------------------------------------------------ Logs

resource "aws_cloudwatch_log_group" "states" {
  name              = var.log_group_name
  retention_in_days = var.log_retention_days
  kms_key_id        = var.kms_key_arn

  tags = { Name = var.log_group_name }

  # Lifecycle decision: destroyed with the environment (see the compute
  # module's log group).
}

# ------------------------------------------------------ State machine

locals {
  emr_add_step_sync = "arn:${data.aws_partition.current.partition}:states:::elasticmapreduce:addStep.sync"
  sqs_send          = "arn:${data.aws_partition.current.partition}:states:::sqs:sendMessage"

  catch_all = [{
    ErrorEquals = ["States.ALL"]
    ResultPath  = "$.error"
    Next        = "RecordFailure"
  }]

  definition = {
    Comment        = "ScholarChain bounded pipeline: Hadoop stages on the mapreduce cluster, then the Spark analytics step on the spark cluster. Success, caught failures and refused input are recorded in the run-events queue; TIMED_OUT and ABORTED executions write no record."
    StartAt        = "CheckInput"
    TimeoutSeconds = var.execution_timeout_seconds
    States = {
      CheckInput = {
        Type = "Choice"
        Choices = [{
          And = [
            { Variable = "$.runId", IsPresent = true },
            {
              Or = [
                { Variable = "$.hadoopStages", IsPresent = true },
                { Variable = "$.spark", IsPresent = true },
              ]
            },
          ]
          Next = "HasHadoopStages"
        }]
        Default = "RejectInput"
      }

      RejectInput = {
        Type = "Fail"
        # No runId means no record can be attributed; nothing ran.
        Error = "InvalidInput"
        Cause = "Input needs runId and at least one of hadoopStages or spark."
      }

      HasHadoopStages = {
        Type    = "Choice"
        Choices = [{ Variable = "$.hadoopStages", IsPresent = true, Next = "CountHadoopStages" }]
        Default = "HasSparkStep"
      }

      CountHadoopStages = {
        Type       = "Pass"
        Parameters = { "count.$" = "States.ArrayLength($.hadoopStages)" }
        ResultPath = "$.hadoopStageCount"
        Next       = "WithinStageBound"
      }

      WithinStageBound = {
        Type = "Choice"
        Choices = [{
          Variable           = "$.hadoopStageCount.count"
          NumericGreaterThan = var.max_hadoop_stages
          Next               = "TooManyStages"
        }]
        Default = "HadoopStages"
      }

      TooManyStages = {
        Type       = "Pass"
        Result     = { Error = "TooManyHadoopStages" }
        ResultPath = "$.error"
        Next       = "RecordFailure"
      }

      HadoopStages = {
        Type           = "Map"
        ItemsPath      = "$.hadoopStages"
        MaxConcurrency = 1 # stages depend on each other; one at a time
        ItemSelector = {
          "clusterId.$" = "$.clusterIds.mapreduce"
          "jar.$"       = "$.artifacts.hadoopJar"
          "stage.$"     = "$$.Map.Item.Value"
        }
        ItemProcessor = {
          ProcessorConfig = { Mode = "INLINE" }
          StartAt         = "HadoopStage"
          States = {
            HadoopStage = {
              Type           = "Task"
              Resource       = local.emr_add_step_sync
              TimeoutSeconds = var.step_timeout_seconds
              Parameters = {
                "ClusterId.$" = "$.clusterId"
                Step = {
                  "Name.$"        = "$.stage.name"
                  ActionOnFailure = "CONTINUE" # the cluster survives; the execution records the failure
                  HadoopJarStep = {
                    "Jar.$"   = "$.jar"
                    MainClass = var.hadoop_main_class
                    "Args.$"  = "$.stage.args"
                  }
                }
              }
              End = true
            }
          }
        }
        ResultPath = null # step descriptions are not carried forward
        Catch      = local.catch_all
        Next       = "HasSparkStep"
      }

      HasSparkStep = {
        Type    = "Choice"
        Choices = [{ Variable = "$.spark", IsPresent = true, Next = "SparkAnalytics" }]
        Default = "RecordSuccess"
      }

      SparkAnalytics = {
        Type           = "Task"
        Resource       = local.emr_add_step_sync
        TimeoutSeconds = var.step_timeout_seconds
        Parameters = {
          "ClusterId.$" = "$.clusterIds.spark"
          Step = {
            Name            = "spark-analytics"
            ActionOnFailure = "CONTINUE"
            HadoopJarStep = {
              Jar      = "command-runner.jar"
              "Args.$" = "$.spark.args"
            }
          }
        }
        ResultPath = null
        Catch      = local.catch_all
        Next       = "RecordSuccess"
      }

      RecordSuccess = {
        Type     = "Task"
        Resource = local.sqs_send
        Parameters = {
          QueueUrl = aws_sqs_queue.run_events.id
          MessageBody = {
            "runId.$"     = "$.runId"
            status        = "SUCCEEDED"
            "execution.$" = "$$.Execution.Id"
          }
        }
        ResultPath = null
        End        = true
      }

      RecordFailure = {
        Type     = "Task"
        Resource = local.sqs_send
        Parameters = {
          QueueUrl = aws_sqs_queue.run_events.id
          MessageBody = {
            "runId.$"     = "$.runId"
            status        = "FAILED"
            "execution.$" = "$$.Execution.Id"
            "error.$"     = "$.error.Error" # error name only; the cause text may quote arguments
          }
        }
        ResultPath = null
        Next       = "PipelineFailed"
      }

      PipelineFailed = {
        Type  = "Fail"
        Error = "PipelineFailed"
        Cause = "A stage failed or the input was refused; see the run-events record and the EMR step logs in the EMR log bucket under emr/."
      }
    }
  }
}

resource "aws_sfn_state_machine" "pipeline" {
  name       = var.state_machine_name
  role_arn   = var.states_role_arn
  type       = "STANDARD" # .sync EMR integrations need STANDARD; executions are few
  definition = jsonencode(local.definition)

  logging_configuration {
    log_destination = "${aws_cloudwatch_log_group.states.arn}:*"
    # ERROR only and no execution data: inputs carry S3 paths and run IDs,
    # not secrets, but there is no reason to copy them into logs.
    level                  = "ERROR"
    include_execution_data = false
  }

  tracing_configuration {
    enabled = false # X-Ray traces cost per trace; failures are in the logs
  }

  tags = { Name = var.state_machine_name }

  # Lifecycle decision: stateless definition; executions history is kept by
  # the service for 90 days and is lost on destroy (the run-events records
  # and the run ledger hold the outcome).
}
