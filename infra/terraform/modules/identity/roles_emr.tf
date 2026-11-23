# EMR: service role (EMR control plane) and EC2 instance role (job code).

data "aws_iam_policy_document" "emr_service_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["elasticmapreduce.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }
  }
}

resource "aws_iam_role" "emr_service" {
  name               = "${var.name_prefix}-emr-service"
  description        = "EMR service role; AWS managed v2 policy scoped by the for-use-with-amazon-emr-managed-policies tag"
  assume_role_policy = data.aws_iam_policy_document.emr_service_trust.json
}

# AmazonEMRServicePolicy_v2 is AWS's least-privilege EMR service policy: its
# EC2 mutations are limited to resources tagged
# for-use-with-amazon-emr-managed-policies=true (the network module tags the
# private app subnets and the batch security group). Writing an equivalent
# inline policy by hand would be longer and drift from AWS's updates.
resource "aws_iam_role_policy_attachment" "emr_service_managed" {
  role       = aws_iam_role.emr_service.name
  policy_arn = "arn:${local.partition}:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2"
}

data "aws_iam_policy_document" "emr_service_passrole" {
  statement {
    sid       = "PassInstanceRole"
    actions   = ["iam:PassRole"]
    resources = [aws_iam_role.emr_instance.arn]
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role_policy" "emr_service_passrole" {
  name   = "pass-instance-role"
  role   = aws_iam_role.emr_service.id
  policy = data.aws_iam_policy_document.emr_service_passrole.json
}

# Observed 2026-11-19 (third EMR creation attempt): the cluster ended
# TERMINATED_WITH_ERRORS with "Service role ... has insufficient EC2
# permissions". CloudTrail (ElasticMapReduceSession) recorded
# ec2:DescribePrefixLists denied for this role: "no identity-based policy
# allows the ec2:DescribePrefixLists action". The AWS managed policy
# AmazonEMRServicePolicy_v2 (v6) does not include that action. This is the one
# read-only action added. EC2 Describe actions do not support resource-level
# permissions, so Resource "*" is the only form that works. That this denial is
# the cause of the error is inferred, not proven. The Route 53 Profiles denial
# (ListProfileAssociations) seen in the same trail is deliberately NOT granted:
# it is not shown to be fatal. (Superseded by the later comment below, which
# records that the action was added.)
data "aws_iam_policy_document" "emr_service_describe_prefix_lists" {
  statement {
    sid       = "DescribePrefixLists"
    actions   = ["ec2:DescribePrefixLists"]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "emr_service_describe_prefix_lists" {
  name   = "describe-prefix-lists"
  role   = aws_iam_role.emr_service.id
  policy = data.aws_iam_policy_document.emr_service_describe_prefix_lists.json
}

# Observed 2026-11-19 by the human (CloudTrail lookup-events, Username
# ElasticMapReduceSession, failures only, UTC): in the first attempt,
# 15:16:35 ListProfileAssociations AccessDenied (empty message); in the second
# attempt (after the VPC tag fix), 15:22:09 ListProfileAssociations AccessDenied
# and NO DescribePrefixLists or CreateVpcEndpoint denial, yet that cluster still
# ended TERMINATED_WITH_ERRORS with "Service role ... has insufficient EC2
# permissions". It was the only denied call in that attempt. The managed policy
# AmazonEMRServicePolicy_v2 (v6) lists no Route 53 action (observed in a browser
# by the orchestrator). This supersedes the "deliberately NOT granted" sentence
# in the DescribePrefixLists comment above. One read-only action is added. The
# action name route53profiles:ListProfileAssociations (Route 53 Profiles API)
# and whether it supports resource-level permissions are UNVERIFIED offline
# (documentation server unavailable); the documented form on Resource "*" is
# used. That this denial is the cause of the error is inferred, not proven. The
# next CloudTrail lookup decides whether more is needed.
data "aws_iam_policy_document" "emr_service_list_profile_associations" {
  statement {
    sid     = "ListProfileAssociations"
    actions = ["route53profiles:ListProfileAssociations"]
    # tfsec ignore reason: read-only List action, added after the 2026-11-19
    # CloudTrail denial. The causal link to the EMR failure is not proven;
    # revisit after the next CloudTrail lookup.
    #tfsec:ignore:aws-iam-no-policy-wildcards
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "emr_service_list_profile_associations" {
  name   = "list-profile-associations"
  role   = aws_iam_role.emr_service.id
  policy = data.aws_iam_policy_document.emr_service_list_profile_associations.json
}

# ------------------------------------------------------------- instance role

data "aws_iam_policy_document" "ec2_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

data "aws_iam_policy_document" "emr_instance" {
  statement {
    sid       = "ListPipelineBuckets"
    actions   = ["s3:ListBucket", "s3:GetBucketLocation"]
    resources = [local.bucket_arns["raw"], local.bucket_arns["curated"], local.bucket_arns["graph"]]
  }

  statement {
    sid       = "ReadRawSnapshots"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arns["raw"]}/*"]
  }

  statement {
    sid = "ReadWriteCuratedAndGraph"
    # DeleteObject and AbortMultipartUpload are required by the Hadoop and
    # Spark output committers, which write temporary files and remove them on
    # commit. They are limited to the curated and graph buckets; raw snapshots
    # are read-only to EMR. Versioning (step a2) keeps deleted versions.
    actions = [
      "s3:GetObject",
      "s3:PutObject",
      "s3:DeleteObject",
      "s3:AbortMultipartUpload",
      "s3:ListMultipartUploadParts",
    ]
    resources = [
      "${local.bucket_arns["curated"]}/*",
      "${local.bucket_arns["graph"]}/*",
    ]
  }

  statement {
    sid       = "ListEmrLogBucket"
    actions   = ["s3:ListBucket", "s3:GetBucketLocation"]
    resources = [local.emr_log_bucket_arn]
  }

  statement {
    sid = "WriteEmrLogs"
    # The EMR log pusher runs on the cluster nodes under the instance profile
    # (the service role does not push logs; UNVERIFIED, inferred from EMR
    # behaviour, so only this role is granted). Write only, on the separate
    # log bucket: no read, no delete. AbortMultipartUpload lets the pusher
    # clean up a failed multipart upload.
    actions   = ["s3:PutObject", "s3:AbortMultipartUpload"]
    resources = ["${local.emr_log_bucket_arn}/*"]
  }

  statement {
    sid = "DenyWriteToJarsAndEvidence"
    # Round 4 (A3-1, security change): the instance role runs arbitrary job
    # and step code, so it must not rewrite the job jars it runs (artifacts/,
    # trusted by scripts/run-bounded-pipeline.sh through object metadata) or the
    # retained run evidence (logs/v1/, which nothing in production writes:
    # roles_ecs.tf). EMR cluster logs under logs/emr/ and outputs elsewhere in
    # the curated bucket stay writable. Reads are not denied.
    effect = "Deny"
    actions = [
      "s3:PutObject",
      "s3:DeleteObject",
      "s3:DeleteObjectVersion",
      "s3:AbortMultipartUpload",
    ]
    resources = [
      "${local.bucket_arns["curated"]}/artifacts/*",
      "${local.bucket_arns["curated"]}/logs/v1/*",
    ]
  }

  statement {
    sid = "ReadEmrRegionalArtifacts"
    # AWS-owned buckets that EMR nodes read at bootstrap (repair 2, A-R3):
    # the same merged list the S3 gateway endpoint policy admits (naming.tf
    # defaults plus aws_owned_s3_read_arns_extra), so a bucket the human adds
    # is allowed by IAM as well as by the endpoint. Read-only, named bucket
    # object paths only (validated in variables.tf). The list also holds the
    # ECR layer bucket, which EMR does not need; it is kept so one list feeds
    # both policies (an identity allow cannot grant more than the AWS bucket
    # owner's policy permits; what that policy permits is UNVERIFIED).
    actions   = ["s3:GetObject"]
    resources = var.emr_aws_owned_s3_read_arns
  }

  statement {
    sid = "WriteProvenanceTables"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:Query",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:BatchWriteItem",
      "dynamodb:ConditionCheckItem",
      "dynamodb:DescribeTable",
    ]
    resources = local.emr_write_table_arns
  }

  statement {
    sid       = "DataKeyUse"
    actions   = ["kms:Decrypt", "kms:GenerateDataKey"]
    resources = [aws_kms_key.env.arn]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = [local.via_s3, local.via_dynamodb]
    }
  }

  statement {
    sid       = "PublishMetrics"
    actions   = ["cloudwatch:PutMetricData"]
    resources = ["*"] # no resource-level support; namespace condition below
    condition {
      test     = "StringEquals"
      variable = "cloudwatch:namespace"
      values   = [var.metrics_namespace]
    }
  }
}

resource "aws_iam_role" "emr_instance" {
  name               = "${var.name_prefix}-emr-instance"
  description        = "EMR EC2 instance role: Hadoop and Spark job data access"
  assume_role_policy = data.aws_iam_policy_document.ec2_trust.json
}

resource "aws_iam_role_policy" "emr_instance" {
  name   = "emr-jobs"
  role   = aws_iam_role.emr_instance.id
  policy = data.aws_iam_policy_document.emr_instance.json
}

resource "aws_iam_instance_profile" "emr_instance" {
  name = "${var.name_prefix}-emr-instance"
  role = aws_iam_role.emr_instance.name
}
