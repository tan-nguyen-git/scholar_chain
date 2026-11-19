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

#tfsec:ignore:aws-s3-encryption-customer-key
#tfsec:ignore:aws-s3-enable-bucket-logging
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
