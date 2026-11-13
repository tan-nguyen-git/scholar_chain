# ECS roles: task execution (pull image, write logs, inject secrets), runtime
# task (read-mostly data access), loader task (bounded writes to stores).

data "aws_iam_policy_document" "ecs_tasks_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
    # Confused-deputy guard: only ECS acting for this account may assume.
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }
  }
}

# ------------------------------------------------------ task execution role

data "aws_iam_policy_document" "ecs_execution" {
  statement {
    sid = "EcrAuthToken"
    # Wildcard reason: ecr:GetAuthorizationToken has no resource-level
    # permission; AWS requires "*". The token alone grants no image access.
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  statement {
    sid = "PullServicesImage"
    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:GetDownloadUrlForLayer",
      "ecr:BatchGetImage",
    ]
    resources = [local.ecr_repository_arn]
  }

  statement {
    sid       = "WriteTaskLogs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${local.log_group_arn_base}/ecs/*:log-stream:*"]
  }

  statement {
    sid       = "InjectApiKeySecrets"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [for s in aws_secretsmanager_secret.api_key : s.arn]
  }

  statement {
    sid       = "DecryptForSecretsAndImage"
    actions   = ["kms:Decrypt"]
    resources = [aws_kms_key.env.arn]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = [local.via_secrets, local.via_ecr]
    }
  }
}

resource "aws_iam_role" "ecs_execution" {
  name               = "${var.name_prefix}-ecs-execution"
  description        = "ECS task execution: pull the services image, write task logs, inject the secret records by ARN"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

resource "aws_iam_role_policy" "ecs_execution" {
  name   = "execution"
  role   = aws_iam_role.ecs_execution.id
  policy = data.aws_iam_policy_document.ecs_execution.json
}

# ------------------------------------------------------- runtime task role
# The Graph-RAG runtime (public-subnet task). Reads every store, writes only
# the runtime-owned tables and the audit prefix, queries vectors, calls no
# deployment API and cannot read secrets (they arrive as environment values
# injected by the execution role).

data "aws_iam_policy_document" "runtime" {
  statement {
    sid       = "ListRuntimeBuckets"
    actions   = ["s3:ListBucket"]
    resources = [local.bucket_arns["graph"], local.bucket_arns["rag"]]
  }

  statement {
    sid     = "ReadGraphAndRagObjects"
    actions = ["s3:GetObject"]
    resources = [
      "${local.bucket_arns["graph"]}/*",
      "${local.bucket_arns["rag"]}/*",
    ]
  }

  statement {
    sid     = "WriteAuditObjects"
    actions = ["s3:PutObject"]
    # Repair 1 (F1), prefixes read from the code on 2026-11-12. The audit
    # bucket is storage.ragBucket (services ServiceComposition.scala line
    # 134, auditBucket = config.storage.ragBucket). Keys written there:
    #   query-audit/v1/<queryId>.json        rag AuditStage.scala lines 147-149
    #   query-answer/v1/<queryId>.json       services app/ResultStore.scala line 117
    #   query-resolutions/v1/<queryId>.json  services app/ResultStore.scala line 118
    # The readiness probe (ServiceComposition.scala lines 83, 255) only checks
    # that readiness/probe.json exists, which GetObject above covers. If Phase
    # 13 changes the layout, take the prefixes from that code again.
    resources = [
      "${local.bucket_arns["rag"]}/query-audit/v1/*",
      "${local.bucket_arns["rag"]}/query-answer/v1/*",
      "${local.bucket_arns["rag"]}/query-resolutions/v1/*",
    ]
  }

  statement {
    sid = "ReadAllTables"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:BatchGetItem",
      "dynamodb:Query",
      "dynamodb:ConditionCheckItem",
      "dynamodb:DescribeTable",
    ]
    resources = values(local.table_arns)
  }

  statement {
    sid       = "WriteRuntimeTables"
    actions   = ["dynamodb:PutItem", "dynamodb:UpdateItem"]
    resources = local.runtime_write_table_arns
  }

  statement {
    sid       = "QueryVectorIndexes"
    actions   = ["s3vectors:QueryVectors", "s3vectors:GetVectors", "s3vectors:GetIndex"]
    resources = local.vector_index_arns
  }

  statement {
    sid       = "DataKeyUse"
    actions   = ["kms:Decrypt", "kms:GenerateDataKey"]
    resources = [aws_kms_key.env.arn]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = [local.via_s3, local.via_dynamodb, local.via_s3vectors]
    }
  }

  statement {
    sid = "PublishMetrics"
    # Wildcard reason: cloudwatch:PutMetricData has no resource-level
    # permission. The namespace condition limits it to ScholarChain metrics.
    actions   = ["cloudwatch:PutMetricData"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "cloudwatch:namespace"
      values   = [var.metrics_namespace]
    }
  }

  dynamic "statement" {
    for_each = local.neptune_enabled ? [1] : []
    content {
      sid       = "NeptuneReadOnly"
      actions   = ["neptune-db:connect", "neptune-db:ReadDataViaQuery", "neptune-db:GetQueryStatus"]
      resources = [local.neptune_data_arn]
    }
  }

  dynamic "statement" {
    for_each = local.bedrock_enabled ? [1] : []
    content {
      sid       = "BedrockInvokeListedModels"
      actions   = ["bedrock:InvokeModel", "bedrock:InvokeModelWithResponseStream"]
      resources = var.bedrock_model_arns
    }
  }
}

resource "aws_iam_role" "runtime" {
  name               = "${var.name_prefix}-runtime"
  description        = "Graph-RAG runtime task: read stores, write runtime tables and audit objects, query vectors"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

resource "aws_iam_role_policy" "runtime" {
  name   = "runtime"
  role   = aws_iam_role.runtime.id
  policy = data.aws_iam_policy_document.runtime.json
}

# --------------------------------------------------------- loader task role
# Storage loaders (S07, S09) and embedding generation (S08): read pipeline
# outputs, write the serving and provenance tables, put vectors, load Neptune.

data "aws_iam_policy_document" "loader" {
  statement {
    sid       = "ListPipelineBuckets"
    actions   = ["s3:ListBucket"]
    resources = [local.bucket_arns["curated"], local.bucket_arns["graph"], local.bucket_arns["rag"]]
  }

  statement {
    sid     = "ReadPipelineOutputs"
    actions = ["s3:GetObject"]
    resources = [
      "${local.bucket_arns["curated"]}/*",
      "${local.bucket_arns["graph"]}/*",
      "${local.bucket_arns["rag"]}/*",
    ]
  }

  statement {
    sid     = "WriteLoaderAndEmbeddingObjects"
    actions = ["s3:PutObject"]
    # Repair 1 (F2), prefixes read from the code on 2026-11-12; line numbers
    # re-read in repair 2 (B-N4) (storage S3Layout.scala: key(dir, "v1", ...),
    # bucket per prefix in S3Prefix.bucketOf, line 39):
    #   curated: curated/v1/...           S3Layout.curatedTableKey (line 125),
    #                                     called by Loaders.scala line 831
    #   curated: reports/v1/load/...      S3Layout.loadReportKey (line 230);
    #                                     defined layout, no production caller
    #                                     found yet (granted for the S07 load
    #                                     report)
    #   graph:   graph/v1/opencypher/...  S3Layout.graphBulkLoadKey (line 150)
    #                                     and graphBulkLoadManifestKey (line
    #                                     168), called by NeptuneLoader.scala
    #                                     lines 298, 326
    #   graph:   graph/v1/vector-index/... S3Layout.vectorIndexSpecKey (line
    #                                     216), key at S3VectorsStore.scala line
    #                                     340, write at line 347, even when the
    #                                     index exists. ASSUMED graph bucket
    #                                     (repair 2, B-N5): the bucket is the
    #                                     constructor argument specBucket
    #                                     (line 72), and no production code
    #                                     constructs S3VectorsStore yet; the
    #                                     Phase 13 composition (storage-
    #                                     engineer) confirms it
    #   rag:     semantic-context/v1/...  S3Layout.semanticTextKey (line 187),
    #                                     called by Loaders.scala line 608
    #   rag:     embedding-text/...       rag WorkBuilder.scala lines 74-81;
    #                                     ASSUMED rag bucket (the services
    #                                     composition reads texts from
    #                                     storage.ragBucket, ServiceComposition
    #                                     .scala line 137)
    #   rag:     embedding-identity/v1/... storage EmbeddingIdentityRegistry
    #                                     .scala line 94; the caller chooses the
    #                                     bucket and is not wired yet: ASSUMED rag
    # NOT granted: logs/v1/ (S3Layout.runLogKey has no production caller).
    resources = [
      "${local.bucket_arns["curated"]}/curated/v1/*",
      "${local.bucket_arns["curated"]}/reports/v1/load/*",
      "${local.bucket_arns["graph"]}/graph/v1/opencypher/*",
      "${local.bucket_arns["graph"]}/graph/v1/vector-index/*",
      "${local.bucket_arns["rag"]}/semantic-context/v1/*",
      "${local.bucket_arns["rag"]}/embedding-text/*",
      "${local.bucket_arns["rag"]}/embedding-identity/v1/*",
    ]
  }

  statement {
    sid = "WriteLoaderTables"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:Query",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:BatchWriteItem",
      "dynamodb:ConditionCheckItem",
      "dynamodb:DescribeTable",
    ]
    resources = local.loader_write_table_arns
  }

  statement {
    sid       = "PutVectors"
    actions   = ["s3vectors:PutVectors", "s3vectors:GetVectors", "s3vectors:GetIndex", "s3vectors:ListVectors"]
    resources = local.vector_index_arns
  }

  statement {
    sid       = "DataKeyUse"
    actions   = ["kms:Decrypt", "kms:GenerateDataKey"]
    resources = [aws_kms_key.env.arn]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = [local.via_s3, local.via_dynamodb, local.via_s3vectors]
    }
  }

  statement {
    sid       = "PublishMetrics"
    actions   = ["cloudwatch:PutMetricData"]
    resources = ["*"] # same reason as the runtime role: no resource-level support; namespace condition
    condition {
      test     = "StringEquals"
      variable = "cloudwatch:namespace"
      values   = [var.metrics_namespace]
    }
  }

  dynamic "statement" {
    for_each = local.neptune_enabled ? [1] : []
    content {
      sid = "NeptuneLoad"
      actions = [
        "neptune-db:connect",
        "neptune-db:ReadDataViaQuery",
        "neptune-db:WriteDataViaQuery",
        "neptune-db:StartLoaderJob",
        "neptune-db:GetLoaderJobStatus",
        "neptune-db:GetQueryStatus",
      ]
      resources = [local.neptune_data_arn]
    }
  }

  dynamic "statement" {
    for_each = local.bedrock_enabled ? [1] : []
    content {
      sid       = "BedrockInvokeListedModels"
      actions   = ["bedrock:InvokeModel"]
      resources = var.bedrock_model_arns
    }
  }
}

resource "aws_iam_role" "loader" {
  name               = "${var.name_prefix}-loader"
  description        = "Storage loader and embedding tasks: read pipeline outputs, write stores"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

resource "aws_iam_role_policy" "loader" {
  name   = "loader"
  role   = aws_iam_role.loader.id
  policy = data.aws_iam_policy_document.loader.json
}
