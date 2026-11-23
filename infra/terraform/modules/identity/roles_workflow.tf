# Step Functions orchestration role and the Neptune bulk-loader role.

data "aws_iam_policy_document" "states_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["states.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }
  }
}

locals {
  emr_cluster_arn_pattern = "arn:${local.partition}:elasticmapreduce:${var.region}:${local.account_id}:cluster/*"

  # The one rule Step Functions creates for the only .sync integration the
  # state machine uses (elasticmapreduce:addStep.sync; fixed name chosen by
  # AWS). Repair 1 (IAM-2) removed the RunJobFlow, TerminateJobFlows and ECS
  # task rules: no state uses those integrations.
  sfn_managed_rules = [
    "arn:${local.partition}:events:${var.region}:${local.account_id}:rule/StepFunctionsGetEventForEMRAddJobFlowStepsRule",
  ]
}

# Repair 1 (IAM-2): only what the state machine (modules/workflow) uses:
# addStep.sync on existing clusters and sqs:sendMessage. Terraform creates and
# terminates the clusters, so no RunJobFlow, AddTags, TerminateJobFlows or
# PassRole on the EMR roles; no loader task exists, so no ecs:RunTask, task
# tracking or PassRole on the loader role. In particular, AddTags on "*" let
# this role re-tag ANY cluster with Environment=<env> and then pass the
# resource-tag condition below; it is gone.
data "aws_iam_policy_document" "states" {
  statement {
    sid = "OperateOwnEmrClusters"
    # Wildcard reason: cluster IDs are generated at run time. The resource tag
    # condition limits the role to clusters of this environment, and the role
    # can no longer change tags. CancelSteps: the addStep.sync integration
    # cancels the step when the execution is stopped (AWS Step Functions EMR
    # integration policy, as remembered; UNVERIFIED offline).
    actions = [
      "elasticmapreduce:DescribeCluster",
      "elasticmapreduce:AddJobFlowSteps",
      "elasticmapreduce:DescribeStep",
      "elasticmapreduce:CancelSteps",
    ]
    resources = [local.emr_cluster_arn_pattern]
    condition {
      test     = "StringEquals"
      variable = "aws:ResourceTag/Environment"
      values   = [var.environment]
    }
  }

  # Step a3: the state machine sends one outcome record per execution to the
  # run-events queue (modules/workflow). The queue uses SSE-SQS, so no KMS
  # permission is needed. Scoped to that one queue ARN.
  statement {
    sid       = "RecordRunOutcome"
    actions   = ["sqs:SendMessage"]
    resources = ["arn:${local.partition}:sqs:${var.region}:${local.account_id}:${var.run_events_queue_name}"]
  }

  statement {
    sid       = "SyncIntegrationRules"
    actions   = ["events:PutTargets", "events:PutRule", "events:DescribeRule"]
    resources = local.sfn_managed_rules
  }

  statement {
    sid = "VendedLogDelivery"
    # Wildcard reason: the CloudWatch Logs vended-delivery APIs used by Step
    # Functions logging do not support resource-level permissions (AWS
    # Step Functions developer guide, logging IAM policy). Note (IAM-8):
    # logs:PutResourcePolicy on "*" lets this role rewrite account-wide
    # CloudWatch Logs resource policies; it is now the broadest grant of the
    # role, kept because Step Functions logging needs it.
    actions = [
      "logs:CreateLogDelivery",
      "logs:GetLogDelivery",
      "logs:UpdateLogDelivery",
      "logs:DeleteLogDelivery",
      "logs:ListLogDeliveries",
      "logs:PutResourcePolicy",
      "logs:DescribeResourcePolicies",
      "logs:DescribeLogGroups",
    ]
    # tfsec ignore reason: log delivery and resource-policy actions do not
    # support resource-level scoping (AWS docs UNVERIFIED here; the comment
    # above cites the Step Functions guide). All other statements in this role
    # are scoped. logs:PutResourcePolicy is the known residual (IAM-8) for the
    # human.
    #tfsec:ignore:aws-iam-no-policy-wildcards
    resources = ["*"]
  }
}

resource "aws_iam_role" "states" {
  name               = "${var.name_prefix}-states"
  description        = "Step Functions: add and track steps on this environment's EMR clusters, send run outcomes"
  assume_role_policy = data.aws_iam_policy_document.states_trust.json
}

resource "aws_iam_role_policy" "states" {
  name   = "orchestration"
  role   = aws_iam_role.states.id
  policy = data.aws_iam_policy_document.states.json
}

# ------------------------------------------------------ Neptune bulk loader
# Neptune's bulk loader assumes this role (associated with the cluster in
# step a2) to read the graph export files from S3. Trust principal
# rds.amazonaws.com per the Neptune bulk-load guide; no aws:SourceAccount
# condition is added because support for it on this path is UNVERIFIED and a
# wrong condition would silently break loading.

data "aws_iam_policy_document" "rds_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["rds.amazonaws.com"]
    }
  }
}

data "aws_iam_policy_document" "neptune_s3_loader" {
  statement {
    sid       = "ListGraphBucket"
    actions   = ["s3:ListBucket", "s3:GetBucketLocation"]
    resources = [local.bucket_arns["graph"]]
  }

  statement {
    sid       = "ReadGraphExports"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arns["graph"]}/*"]
  }

  statement {
    sid       = "DecryptGraphExports"
    actions   = ["kms:Decrypt"]
    resources = [aws_kms_key.env.arn]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = [local.via_s3]
    }
  }
}

resource "aws_iam_role" "neptune_s3_loader" {
  name               = "${var.name_prefix}-neptune-s3-loader"
  description        = "Neptune bulk loader: read graph exports from the graph bucket"
  assume_role_policy = data.aws_iam_policy_document.rds_trust.json
}

resource "aws_iam_role_policy" "neptune_s3_loader" {
  name   = "read-graph-exports"
  role   = aws_iam_role.neptune_s3_loader.id
  policy = data.aws_iam_policy_document.neptune_s3_loader.json
}
