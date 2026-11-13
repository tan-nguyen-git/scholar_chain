# S3 Vectors (spec module 8): one vector bucket and the five required indexes.
#
# The indexes match exactly what the storage adapter would create
# (S3VectorsStore.createIndex: data type float32, the configured metric and
# dimension, VectorMetadataCodec.NonFilterableKeys), so the adapter's
# ensureIndexes finds them and reports UNCHANGED instead of a mismatch, but
# only if the adapter's configured dimension equals var.dimension (see the
# index resource below; P8-06). The
# adapter also writes the index specification object to the graph bucket
# (graph/v1/vector-index/bucket=<vector bucket>/<index>/index-spec.json); that
# object is application data, not created here.
#
# One vector bucket per model version (docs/embeddings.md section 5,
# ModelVectorTargets: a non-baseline model writes to
# <baseBucket>-<slug(label)>) is NOT created here: only the baseline bucket
# exists, and the IAM grants of the identity module name only it. A second
# model needs a reviewed change that adds its bucket and grants.
#
# Not created: OpenSearch (human decision 7).

data "aws_caller_identity" "current" {}

resource "aws_s3vectors_vector_bucket" "this" {
  vector_bucket_name = var.vector_bucket_name

  encryption_configuration {
    sse_type    = var.sse_type
    kms_key_arn = var.sse_type == "aws:kms" ? var.kms_key_arn : null
  }

  force_destroy = var.force_destroy

  tags = { Name = var.vector_bucket_name }

  # Lifecycle decision (stateful): no prevent_destroy (course environment must
  # be removable). force_destroy is NOT an effective safeguard here (repair 1,
  # S3-2): the five indexes are Terraform resources that depend on this
  # bucket, so any destroy or replacement of the bucket (a plain destroy, a
  # changed name_suffix, a changed vector_sse_type, a replaced KMS key)
  # destroys the indexes FIRST, deleting their vectors, and then deletes an
  # empty bucket. The safeguard is procedural instead (human decision D4):
  # scripts/plan.sh REFUSES any plan that deletes or replaces an
  # aws_s3vectors_index or aws_s3vectors_vector_bucket unless the human
  # passes the explicit vector-rebuild approval, and deploy.sh refuses such a
  # plan without the same approval recorded by plan.sh. Encryption settings
  # cannot be changed in place; a change replaces the bucket.
  # Persistent variant: prevent_destroy on the bucket and indexes.
}

resource "aws_s3vectors_index" "this" {
  for_each = toset(var.index_names)

  vector_bucket_name = aws_s3vectors_vector_bucket.this.vector_bucket_name
  index_name         = each.key
  data_type          = "float32"
  dimension          = var.dimension
  distance_metric    = var.distance_metric

  metadata_configuration {
    non_filterable_metadata_keys = var.non_filterable_metadata_keys
  }

  tags = { Name = each.key, VectorBucket = var.vector_bucket_name }

  # Lifecycle decision (stateful): dimension, metric, data type and metadata
  # configuration are fixed at creation. Changing any of them REPLACES the
  # index and DELETES ITS VECTORS. That is the intended rebuild after an
  # embedding-model change (carried-constraints.md section 3), and it must be
  # an explicit, reviewed plan line, never a side effect: scripts/plan.sh
  # refuses it without the vector-rebuild approval (human decision D4). The
  # persistent variant adds prevent_destroy.
  #
  # Matching the adapter (P8-06): the adapter's ensureIndexes reports
  # UNCHANGED only if data type, metric, non-filterable keys AND dimension
  # match (S3VectorsStore.scala compares found.dimension with the spec). The
  # default dimension 256 matches Voyage voyage-4-lite; a 1024 specification
  # (the Phase 7 manifest and local-hash) is reported as a mismatch.
}

# Access policy: only principals of this account may use the bucket. Grants
# to individual roles stay in the identity policies (runtime: query; loader:
# put and get), so this policy is a perimeter, not a grant.
data "aws_iam_policy_document" "vector_bucket" {
  statement {
    sid    = "DenyOtherAccounts"
    effect = "Deny"
    # Wildcard reason: a Deny for every principal outside this account, on
    # every S3 Vectors action, on this bucket and its indexes. It widens
    # nothing.
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    actions = ["s3vectors:*"]
    resources = [
      aws_s3vectors_vector_bucket.this.vector_bucket_arn,
      "${aws_s3vectors_vector_bucket.this.vector_bucket_arn}/index/*",
    ]
    condition {
      test     = "StringNotEquals"
      variable = "aws:PrincipalAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}

resource "aws_s3vectors_vector_bucket_policy" "this" {
  vector_bucket_arn = aws_s3vectors_vector_bucket.this.vector_bucket_arn
  policy            = data.aws_iam_policy_document.vector_bucket.json
}
