variable "vector_bucket_name" {
  description = "S3 Vectors vector bucket name (core config s3Vectors.vectorBucket), from naming.tf."
  type        = string

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$", var.vector_bucket_name))
    error_message = "vector_bucket_name must be 3 to 63 lowercase letters, digits or hyphens."
  }
}

variable "index_names" {
  description = "The five required index names (docs/storage.md section 5; core VectorIndexName)."
  type        = list(string)

  validation {
    condition = toset(var.index_names) == toset([
      "researcher-profile-v1", "collaboration-community-v1", "paper-abstract-v1",
      "collaboration-path-v1", "topic-institution-summary-v1",
    ])
    error_message = "index_names must be exactly the five core VectorIndexName values."
  }
}

variable "dimension" {
  description = "Embedding dimension of every index. Must equal the dimension of the embedding model whose vectors are stored here."
  type        = number
  # Default 256: the dimension of Voyage AI voyage-4-lite, the embedding model
  # the instructor approved for every cloud run (carried-constraints.md
  # section 3). The Phase 7 manifest and the local-hash embedder declare 1024,
  # but local-hash vectors are a local plumbing test, never written to a cloud
  # index, so a 1024 index would only refuse the real vectors
  # (DIMENSION_MISMATCH, docs/embeddings.md section 6). Set 1024 only for a
  # cloud smoke run with local-hash. CHANGING THIS VALUE REPLACES ALL FIVE
  # INDEXES AND DELETES THEIR VECTORS; that is the required rebuild when the
  # model changes (carried-constraints.md section 3), and a human decision.
  default = 256

  validation {
    condition     = var.dimension >= 1 && var.dimension <= 4096 && floor(var.dimension) == var.dimension
    error_message = "dimension must be an integer from 1 to 4096."
  }
}

variable "distance_metric" {
  description = "Distance metric of every index (cosine or euclidean)."
  type        = string
  # Default cosine: the metric of the Phase 7 manifest and of the local
  # embedder (docs/embeddings.md line 43); the storage adapter maps COSINE to
  # "cosine" (S3VectorsStore.metricOf).
  default = "cosine"

  validation {
    condition     = contains(["cosine", "euclidean"], var.distance_metric)
    error_message = "distance_metric must be cosine or euclidean."
  }
}

variable "non_filterable_metadata_keys" {
  description = "Metadata keys stored but not filterable. MUST equal VectorMetadataCodec.NonFilterableKeys, or the adapter's createIndex reports a CONDITION_FAILED mismatch."
  type        = list(string)
  # Default: the nine keys of
  # modules/storage/src/main/scala/scholarchain/storage/vectors/VectorMetadataCodec.scala
  # lines 41 to 66 (read 2026-11-12). The adapter compares the set
  # (S3VectorsStore.scala line 282).
  default = [
    "textBucket",
    "textKey",
    "textHash",
    "schemaVersion",
    "indexName",
    "embeddingModelId",
    "sourceRunId",
    "transformationId",
    "provenanceDepth",
  ]
}

variable "sse_type" {
  description = "Vector bucket encryption: aws:kms (environment key) or AES256 (S3-managed)."
  type        = string
  # Default aws:kms: the same customer-managed key as every other store.
  # AES256 is the fallback if the KMS key-policy statement for the S3 Vectors
  # indexing service (identity module, UNVERIFIED principal) proves wrong.
  default = "aws:kms"

  validation {
    condition     = contains(["aws:kms", "AES256"], var.sse_type)
    error_message = "sse_type must be aws:kms or AES256."
  }
}

variable "kms_key_arn" {
  description = "ARN of the environment KMS key, used when sse_type is aws:kms."
  type        = string
}

variable "force_destroy" {
  description = "Allow Terraform to delete the vector bucket while it still holds indexes that are NOT in this configuration. Only the course environment in cleanup_mode passes true. It does not protect the five Terraform-managed indexes (see main.tf)."
  type        = bool
  # Default false: deleting vectors is data destruction (docs/agents.md
  # section 7). The effective guard for the managed indexes is the plan.sh
  # refusal (human decision D4).
  default = false
}
