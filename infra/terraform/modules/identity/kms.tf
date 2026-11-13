# One customer-managed key for the environment (S3, DynamoDB, S3 Vectors,
# Secrets Manager, CloudWatch Logs, ECR, Neptune storage).
# Cost: USD 1 per key-month, prorated hourly, plus USD 0.03 per 10,000 requests
# (UNVERIFIED list prices). One key instead of one per service keeps the fixed
# cost at USD 1 per month; the encryption context and kms:ViaService
# conditions in the role policies keep each role to its own service path.

data "aws_iam_policy_document" "kms" {
  statement {
    sid    = "AccountAdministrationThroughIam"
    effect = "Allow"
    principals {
      type        = "AWS"
      identifiers = ["arn:${local.partition}:iam::${local.account_id}:root"]
    }
    # Wildcard reason: this is the AWS default key policy statement. In a key
    # policy, resource "*" means "this key". kms:* for the account root
    # delegates control to IAM policies; without it the key can become
    # unmanageable. Consequence: ANY principal in this account whose own
    # identity policy grants kms actions on this key (for example the human's
    # administrator) can use it. The workload roles of this module are each
    # scoped by kms:ViaService; other account principals are not limited by
    # this key policy.
    actions   = ["kms:*"]
    resources = ["*"]
  }

  statement {
    sid    = "CloudWatchLogsForEnvironmentLogGroups"
    effect = "Allow"
    principals {
      type        = "Service"
      identifiers = ["logs.${var.region}.amazonaws.com"]
    }
    actions = [
      "kms:Encrypt",
      "kms:Decrypt",
      "kms:ReEncryptFrom",
      "kms:ReEncryptTo",
      "kms:GenerateDataKey",
      "kms:GenerateDataKeyWithoutPlaintext",
      "kms:DescribeKey",
    ]
    resources = ["*"] # "this key", as above
    condition {
      test     = "ArnLike"
      variable = "kms:EncryptionContext:aws:logs:arn"
      values   = ["${local.log_group_arn_base}/*"]
    }
  }

  # Step a2: S3 Vectors indexes vectors in the background as its own service
  # principal, which needs to decrypt with the bucket's key. Scoped to this
  # account and to this environment's vector bucket and its indexes.
  # UNVERIFIED offline: the principal name and the SourceArn form (see
  # variables.tf). Security change: human review required.
  dynamic "statement" {
    for_each = var.vector_kms_indexing_principal == null ? [] : [var.vector_kms_indexing_principal]
    content {
      sid    = "S3VectorsIndexingForEnvironmentVectorBucket"
      effect = "Allow"
      principals {
        type        = "Service"
        identifiers = [statement.value]
      }
      actions   = ["kms:Decrypt"]
      resources = ["*"] # "this key", as above
      condition {
        test     = "StringEquals"
        variable = "aws:SourceAccount"
        values   = [local.account_id]
      }
      condition {
        test     = "ArnLike"
        variable = "aws:SourceArn"
        values   = [local.vector_bucket_arn, "${local.vector_bucket_arn}/index/*"]
      }
    }
  }
}

resource "aws_kms_key" "env" {
  description             = "${var.name_prefix} data, logs and secrets"
  enable_key_rotation     = true
  rotation_period_in_days = 365 # yearly: the AWS default and the minimum cost option
  deletion_window_in_days = var.kms_deletion_window_days
  policy                  = data.aws_iam_policy_document.kms.json

  # Lifecycle decision (stateful): the key protects every data store. In the
  # ephemeral course environment no prevent_destroy is set, so cleanup can
  # schedule deletion; the 7-day window still allows cancellation. Destroying
  # the key makes any remaining ciphertext unreadable, so cleanup must delete
  # data stores first. The persistent variant sets prevent_destroy = true and
  # a 30-day window (infra/terraform/README.md).
}

resource "aws_kms_alias" "env" {
  name          = "alias/${var.name_prefix}"
  target_key_id = aws_kms_key.env.key_id
}
