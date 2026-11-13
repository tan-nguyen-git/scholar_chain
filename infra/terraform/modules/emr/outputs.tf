output "enabled" {
  description = "Whether the cluster exists."
  value       = var.enabled
}

output "cluster_id" {
  description = "Cluster ID (j-XXXX); null when disabled. Not a secret."
  value       = one(aws_emr_cluster.this[*].id)
}

output "cluster_name" {
  description = "Cluster name."
  value       = var.cluster_name
}

output "release_label" {
  description = "EMR release label."
  value       = var.release_label
}

output "capacity" {
  description = "Instance types and counts."
  value = {
    primary = { type = var.primary_instance_type, count = 1 }
    core    = { type = var.core_instance_type, count = var.core_instance_count }
  }
}
