# Separate EMR log bucket (human decision 2026-11-19). Observed: EMR step logs
# never reached the curated bucket logs/emr/ prefix (0 objects for every
# cluster). The curated bucket policy denies PutObject unless the request
# carries aws:kms with the full key ARN of the environment key; the header the
# EMR log pusher sends is UNOBSERVED. This bucket has NO encryption-header
# deny, so a header-less put, AES256 and aws:kms all succeed. Default
# encryption is SSE-S3 (AES256): logs are operational output, and a customer
# key would put the log pusher back on the KMS path suspected of failing.
# Deliberate departure from the other four buckets (SSE-KMS with the
# environment key); the tfsec customer-key rule is ignored here.
#
# Lifecycle and cleanup follow the other buckets: force_destroy is
# var.force_destroy (the environment passes cleanup_mode), so a non-empty bucket
# cannot be destroyed unless the human sets cleanup_mode. Objects are logs only
# and expire after var.emr_log_bucket_expiration_days (14 days). Versioning is
# never enabled, so no noncurrent-version rule is needed.
#
# Server access logging (human decision 2026-11-19, diagnosis): the bucket logs
# to itself under _s3-access/ so a refused or odd EMR log push is visible.
# S3 access log delivery supports only SSE-S3 target buckets, which is why the
# KMS buckets cannot be the target. Delivery is best effort and can arrive
# hours late. Self-logging adds one log object per batch of requests, including
# the log writes themselves (a slow, bounded trickle; the 14-day expiry below
# has no prefix filter and covers _s3-access/). Remove this logging once the
# push is diagnosed.

data "aws_caller_identity" "emr_logs" {}

#tfsec:ignore:aws-s3-encryption-customer-key
resource "aws_s3_bucket" "emr_logs" {
  bucket        = var.emr_log_bucket_name
  force_destroy = var.force_destroy

  tags = { Name = var.emr_log_bucket_name, DataRole = "emr-logs" }
}

resource "aws_s3_bucket_ownership_controls" "emr_logs" {
  bucket = aws_s3_bucket.emr_logs.id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "emr_logs" {
  bucket                  = aws_s3_bucket.emr_logs.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# tfsec ignore reason: human decision 2026-11-19, EMR log push and S3 server
# access log delivery need SSE-S3 on this bucket. The data is operational logs
# only, and public access is blocked.
#tfsec:ignore:aws-s3-encryption-customer-key
resource "aws_s3_bucket_server_side_encryption_configuration" "emr_logs" {
  bucket = aws_s3_bucket.emr_logs.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

data "aws_iam_policy_document" "emr_logs" {
  statement {
    sid    = "DenyInsecureTransport"
    effect = "Deny"
    # Wildcard reason: a Deny for every principal and action removes access
    # over plain HTTP; it widens nothing.
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    actions   = ["s3:*"]
    resources = [aws_s3_bucket.emr_logs.arn, "${aws_s3_bucket.emr_logs.arn}/*"]
    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }

  statement {
    sid    = "AllowS3ServerAccessLogDelivery"
    effect = "Allow"
    principals {
      type        = "Service"
      identifiers = ["logging.s3.amazonaws.com"]
    }
    actions   = ["s3:PutObject"]
    resources = ["${aws_s3_bucket.emr_logs.arn}/_s3-access/*"]
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.emr_logs.account_id]
    }
    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = [aws_s3_bucket.emr_logs.arn]
    }
  }
}

resource "aws_s3_bucket_logging" "emr_logs" {
  bucket        = aws_s3_bucket.emr_logs.id
  target_bucket = aws_s3_bucket.emr_logs.id
  target_prefix = "_s3-access/"

  depends_on = [aws_s3_bucket_policy.emr_logs]
}

resource "aws_s3_bucket_policy" "emr_logs" {
  bucket = aws_s3_bucket.emr_logs.id
  policy = data.aws_iam_policy_document.emr_logs.json

  depends_on = [aws_s3_bucket_public_access_block.emr_logs]
}

resource "aws_s3_bucket_lifecycle_configuration" "emr_logs" {
  bucket = aws_s3_bucket.emr_logs.id

  rule {
    id     = "expire-logs-and-abort-multipart"
    status = "Enabled"
    filter {}

    expiration {
      days = var.emr_log_bucket_expiration_days
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = var.abort_incomplete_multipart_days
    }
  }
}
