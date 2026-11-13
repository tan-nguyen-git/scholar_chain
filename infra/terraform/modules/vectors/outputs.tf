# Names and ARNs only; nothing here is a secret.

output "vector_bucket_name" {
  description = "Vector bucket name (core config s3Vectors.vectorBucket)."
  value       = aws_s3vectors_vector_bucket.this.vector_bucket_name
}

output "vector_bucket_arn" {
  description = "Vector bucket ARN."
  value       = aws_s3vectors_vector_bucket.this.vector_bucket_arn
}

output "index_names" {
  description = "Index names (core config s3Vectors.indexes.*)."
  value       = sort(keys(aws_s3vectors_index.this))
}

output "index_shape" {
  description = "Dimension and metric shared by every index."
  value       = { dimension = var.dimension, distance_metric = var.distance_metric, data_type = "float32" }
}
