# Deployment role: OPTIONAL. Meant for the human (or deploy-engineer acting
# under the human's approved session) to push an image tagged by Git SHA and
# roll the ECS service to it. The scripts do not assume it: they run under the
# AWS profile the human names (scripts/deploy.sh), so in practice a release
# runs under that profile unless the human points the profile at this role.
#
# Direct grants: no S3 object, DynamoDB item, vector, Neptune, secret value or
# KMS decrypt outside ECR's own path.
#
# INDIRECT reach (accepted residual, human decision D1, Phase 12 repair 1):
# RegisterTaskDefinition plus PassRole on the runtime and execution roles plus
# UpdateService let a holder of this role start a task that runs as the
# runtime role (its data reads and writes) and receives the three secret
# values the execution role injects. So this role can reach data and secrets
# indirectly through task definitions. The loader role is NOT passable (it was
# removed in repair 1: no loader task definition exists).

data "aws_iam_policy_document" "deployment_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type = "AWS"
      # Explicit principals only (human decision D2): no account-root
      # fallback; the variable validation requires at least one ARN.
      identifiers = var.deployment_trusted_principal_arns
    }
    condition {
      test     = "Bool"
      variable = "aws:MultiFactorAuthPresent"
      values   = ["true"]
    }
  }
}

data "aws_iam_policy_document" "deployment" {
  statement {
    sid       = "EcrAuthToken"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"] # no resource-level permission exists for this action
  }

  statement {
    sid = "PushAndInspectServicesImage"
    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:InitiateLayerUpload",
      "ecr:UploadLayerPart",
      "ecr:CompleteLayerUpload",
      "ecr:PutImage",
      "ecr:BatchGetImage",
      "ecr:DescribeImages",
      "ecr:DescribeImageScanFindings",
    ]
    resources = [local.ecr_repository_arn]
  }

  statement {
    sid       = "EcrLayerEncryption"
    actions   = ["kms:GenerateDataKey", "kms:Decrypt"]
    resources = [aws_kms_key.env.arn]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = [local.via_ecr]
    }
  }

  statement {
    sid = "RegisterTaskDefinitions"
    # Wildcard reason: ecs:RegisterTaskDefinition and
    # ecs:DescribeTaskDefinition do not support resource-level permissions.
    # What a registered definition may do is bounded by PassRole below.
    actions   = ["ecs:RegisterTaskDefinition", "ecs:DescribeTaskDefinition"]
    resources = ["*"]
  }

  statement {
    sid = "TagRegisteredTaskDefinitions"
    # Round 4 (A3-3): scripts/rollback.sh registers a revision with the tags it
    # copied from the live one; tagging on create needs ecs:TagResource
    # (UNVERIFIED offline). Limited to revisions of this environment's services
    # family, and only as part of RegisterTaskDefinition (ecs:CreateAction),
    # so it cannot retag existing resources.
    actions   = ["ecs:TagResource"]
    resources = ["arn:${local.partition}:ecs:${var.region}:${local.account_id}:task-definition/${var.name_prefix}-services:*"]
    condition {
      test     = "StringEquals"
      variable = "ecs:CreateAction"
      values   = ["RegisterTaskDefinition"]
    }
  }

  statement {
    sid = "ReadTaskDefinitionTags"
    # Phase 13 (F10): scripts/rollback.sh step 6 reads the live revision with
    # `aws ecs describe-task-definition --include TAGS`; returning the tags
    # needs ecs:ListTagsForResource (UNVERIFIED AWS behaviour offline). Read
    # only, and limited to revisions of this environment's services family.
    actions   = ["ecs:ListTagsForResource"]
    resources = ["arn:${local.partition}:ecs:${var.region}:${local.account_id}:task-definition/${var.name_prefix}-services:*"]
  }

  statement {
    sid     = "RollEnvironmentServices"
    actions = ["ecs:UpdateService", "ecs:DescribeServices"]
    # Wildcard reason: service names are fixed in step a3; the pattern is
    # limited to this cluster and the environment name prefix.
    resources = ["arn:${local.partition}:ecs:${var.region}:${local.account_id}:service/${var.ecs_cluster_name}/${var.name_prefix}-*"]
  }

  statement {
    sid       = "DescribeCluster"
    actions   = ["ecs:DescribeClusters"]
    resources = [local.ecs_cluster_arn]
  }

  statement {
    sid     = "PassTaskRoles"
    actions = ["iam:PassRole"]
    # Runtime and execution roles only. This is the indirect data and secret
    # path described at the top of this file (accepted residual D1).
    resources = [aws_iam_role.runtime.arn, aws_iam_role.ecs_execution.arn]
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["ecs-tasks.amazonaws.com"]
    }
  }

  statement {
    sid       = "ReadDeploymentLogs"
    actions   = ["logs:FilterLogEvents", "logs:GetLogEvents", "logs:DescribeLogStreams"]
    resources = ["${local.log_group_arn_base}/*"]
  }
}

resource "aws_iam_role" "deployment" {
  name                 = "${var.name_prefix}-deployment"
  description          = "Deployment (optional): push Git-SHA images and update the ECS service; no direct data access"
  assume_role_policy   = data.aws_iam_policy_document.deployment_trust.json
  max_session_duration = 3600 # 1 hour: the AWS minimum; a deploy is minutes long
}

resource "aws_iam_role_policy" "deployment" {
  name   = "deployment"
  role   = aws_iam_role.deployment.id
  policy = data.aws_iam_policy_document.deployment.json
}
