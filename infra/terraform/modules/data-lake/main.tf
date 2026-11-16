# Data lake (spec module 4): the four buckets of the core configuration
# (storage.rawBucket, curatedBucket, graphBucket, ragBucket).
#
# Artifact, log and report storage are PREFIXES, not separate buckets:
#   reports/  curated bucket  docs/storage.md section 3.1 maps reports to
#                             storage.curatedBucket (reports/v1/load/...)
#   logs/     curated bucket  docs/storage.md section 3.1 maps logs to
#                             storage.curatedBucket (logs/v1/run=<id>/...);
#                             EMR cluster logs (step a3) go under logs/emr/
#   artifacts/ curated bucket job jars and bootstrap scripts for EMR (step a3)
# Why prefixes: the core configuration has exactly four bucket keys and the
# storage adapters already place reports and logs in the curated bucket, so a
# separate bucket would be a name no component reads. Fewer buckets also mean
# fewer policies, lifecycle sets and KMS request paths to review. The EMR
# instance role of step a1 already reads and writes curated/*.
#
# Glue Data Catalog: NOT used. No job reads a Glue table; Hadoop and Spark read
# and write files under contracts defined in core (CLAUDE.md), so no Glue
# database or crawler is created.

locals {
  roles = toset(["raw", "curated", "graph", "rag"])
}

# tfsec cannot follow the for_each links from this bucket to its separate
# public-access-block, encryption (customer key) resources below, so it reports
# them as missing. They exist in this file; see infra/terraform/TFSEC-TRIAGE.md.
#tfsec:ignore:aws-s3-block-public-acls
#tfsec:ignore:aws-s3-block-public-policy
#tfsec:ignore:aws-s3-ignore-public-acls
#tfsec:ignore:aws-s3-no-public-buckets
#tfsec:ignore:aws-s3-specify-public-access-block
#tfsec:ignore:aws-s3-enable-bucket-encryption
#tfsec:ignore:aws-s3-encryption-customer-key
resource "aws_s3_bucket" "this" {
  for_each = local.roles

  bucket = var.bucket_names[each.key]

  # Deletion safeguard: false unless the ephemeral course environment is put
  # into cleanup_mode by the human. With false, destroying a non-empty bucket
  # fails. The persistent variant never sets it and adds prevent_destroy.
  force_destroy = var.force_destroy

  tags = { Name = var.bucket_names[each.key], DataRole = each.key }

  # Lifecycle decision (stateful): no prevent_destroy here, because Terraform
  # does not accept a variable in a lifecycle block and the course environment
  # must be removable by an explicit cleanup. Protection comes from
  # force_destroy = false (a non-empty bucket cannot be destroyed) and from
  # versioning. The persistent variant sets prevent_destroy = true
  # (infra/terraform/README.md, "Persistent variant").
}

# ACLs disabled; the bucket owner owns every object.
resource "aws_s3_bucket_ownership_controls" "this" {
  for_each = aws_s3_bucket.this

  bucket = each.value.id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "this" {
  for_each = aws_s3_bucket.this

  bucket                  = each.value.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "this" {
  for_each = aws_s3_bucket.this

  bucket = each.value.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = "aws:kms"
      kms_master_key_id = var.kms_key_arn
    }
    # S3 Bucket Keys cut KMS request charges (one data key per bucket for a
    # time window instead of one KMS call per object).
    bucket_key_enabled = true
  }
}

resource "aws_s3_bucket_versioning" "this" {
  for_each = aws_s3_bucket.this

  bucket = each.value.id
  versioning_configuration {
    status = var.versioning_status[each.key]
  }
}

data "aws_iam_policy_document" "bucket" {
  for_each = aws_s3_bucket.this

  statement {
    sid    = "DenyInsecureTransport"
    effect = "Deny"
    # Wildcard reason: a Deny must apply to every principal and every S3
    # action; "*" here widens nothing, it removes access over plain HTTP.
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    actions   = ["s3:*"]
    resources = [each.value.arn, "${each.value.arn}/*"]
    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }

  statement {
    sid    = "DenyUploadsNotUsingKms"
    effect = "Deny"
    # Wildcard principal reason: as above, a Deny for everyone. A request
    # that names no encryption header gets the bucket default (SSE-KMS with
    # the environment key); this denies only a request that explicitly asks
    # for another algorithm.
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    actions   = ["s3:PutObject"]
    resources = ["${each.value.arn}/*"]
    condition {
      test     = "Null"
      variable = "s3:x-amz-server-side-encryption"
      values   = ["false"]
    }
    condition {
      test     = "StringNotEquals"
      variable = "s3:x-amz-server-side-encryption"
      values   = ["aws:kms"]
    }
  }

  statement {
    sid    = "DenyUploadsWithAnotherKey"
    effect = "Deny"
    # Wildcard principal reason: as above. Denies a request that explicitly
    # names a KMS key other than the environment key (by ARN).
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    actions   = ["s3:PutObject"]
    resources = ["${each.value.arn}/*"]
    condition {
      test     = "Null"
      variable = "s3:x-amz-server-side-encryption-aws-kms-key-id"
      values   = ["false"]
    }
    condition {
      test     = "StringNotEquals"
      variable = "s3:x-amz-server-side-encryption-aws-kms-key-id"
      values   = [var.kms_key_arn]
    }
  }

  # Repair 1 (P4-F2): a request that asks for aws:kms but names NO key id
  # passes both statements above. If S3 then used the AWS-managed aws/s3 key
  # instead of the bucket default (UNVERIFIED offline), the object would leave
  # the environment key. Denied here; it fails closed. A client must either
  # send no encryption header (bucket default applies) or name the
  # environment key by its full ARN (an alias or bare key id is also denied).
  statement {
    sid    = "DenyKmsUploadsWithoutKeyId"
    effect = "Deny"
    # Wildcard principal reason: as above, a Deny for everyone.
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    actions   = ["s3:PutObject"]
    resources = ["${each.value.arn}/*"]
    condition {
      test     = "StringEquals"
      variable = "s3:x-amz-server-side-encryption"
      values   = ["aws:kms"]
    }
    condition {
      test     = "Null"
      variable = "s3:x-amz-server-side-encryption-aws-kms-key-id"
      values   = ["true"]
    }
  }
}

resource "aws_s3_bucket_policy" "this" {
  for_each = aws_s3_bucket.this

  bucket = each.value.id
  policy = data.aws_iam_policy_document.bucket[each.key].json

  # The public-access block must exist first, so this policy can never be
  # evaluated against a bucket that still allows public policies.
  depends_on = [aws_s3_bucket_public_access_block.this]
}

# ---------------------------------------------------------------- lifecycle
# Every bucket: abort incomplete multipart uploads, expire noncurrent versions
# and remove expired delete markers. The curated bucket adds the scratch
# (Spark checkpoint, finding B7) and EMR log (logs/emr/) expirations. Raw
# snapshots, reports, application logs and rejected-record files (logs/v1/),
# graph exports and RAG objects have NO current-version expiration: removing
# them is data destruction and a human decision. Previous (noncurrent)
# versions are different: the rule below removes them after
# noncurrent_version_expiration_days (default 7) in EVERY bucket, raw included,
# so an overwritten or deleted raw snapshot is recoverable for that window only
# (round 4, C-6).

resource "aws_s3_bucket_lifecycle_configuration" "this" {
  for_each = aws_s3_bucket.this

  bucket = each.value.id

  rule {
    id     = "abort-incomplete-multipart-and-expire-noncurrent"
    status = "Enabled"
    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = var.abort_incomplete_multipart_days
    }

    noncurrent_version_expiration {
      noncurrent_days = var.noncurrent_version_expiration_days
    }

    expiration {
      expired_object_delete_marker = true
    }
  }

  dynamic "rule" {
    for_each = each.key == "curated" ? var.scratch_prefixes : []
    content {
      id     = "expire-scratch-${replace(trimsuffix(rule.value, "/"), "/", "-")}"
      status = "Enabled"
      filter {
        prefix = rule.value
      }
      expiration {
        days = var.scratch_expiration_days
      }
      noncurrent_version_expiration {
        noncurrent_days = 1
      }
    }
  }

  # Repair 1 (F10): only EMR cluster logs (logs/emr/) expire. The
  # application's logs/v1/run=<runId>/ prefix holds run logs and
  # REJECTED-RECORD files (storage S3Layout.scala lines 36, 243-244), which are
  # evidence; removing them is a human decision, so they have no expiry.
  dynamic "rule" {
    for_each = each.key == "curated" ? ["logs/emr/"] : []
    content {
      id     = "expire-emr-logs"
      status = "Enabled"
      filter {
        prefix = rule.value
      }
      expiration {
        days = var.log_expiration_days
      }
      noncurrent_version_expiration {
        noncurrent_days = 1
      }
    }
  }

  # Lifecycle rules on a versioned bucket must be created after versioning.
  depends_on = [aws_s3_bucket_versioning.this]
}
