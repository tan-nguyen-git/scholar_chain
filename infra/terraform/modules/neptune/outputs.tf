# null when the module is disabled. The endpoint is a deployment value (core
# config neptune.endpoint), not a secret: access needs IAM authentication and
# network reachability from the workload security groups.

output "enabled" {
  description = "Whether the cluster exists."
  value       = var.enabled
}

output "cluster_resource_id" {
  description = "Cluster resource ID (cluster-XXXX) used in neptune-db IAM ARNs; null when disabled."
  value       = one(aws_neptune_cluster.this[*].cluster_resource_id)
}

output "cluster_identifier" {
  description = "Cluster identifier; null when disabled."
  value       = one(aws_neptune_cluster.this[*].cluster_identifier)
}

output "endpoint" {
  description = "Writer endpoint host name (core config neptune.endpoint); null when disabled."
  value       = one(aws_neptune_cluster.this[*].endpoint)
}

output "port" {
  description = "Port (core config neptune.port); null when disabled."
  value       = one(aws_neptune_cluster.this[*].port)
}

output "capacity_ncu" {
  description = "Serverless capacity bounds."
  value       = { min = var.min_capacity_ncu, max = var.max_capacity_ncu }
}
