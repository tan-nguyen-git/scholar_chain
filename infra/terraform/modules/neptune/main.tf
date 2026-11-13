# Neptune (spec module 7): one Serverless cluster with one writer instance,
# created only when enabled (human decision 6: Serverless, minimum capacity,
# off by default). Every resource uses count so a disabled environment
# creates nothing and bills nothing for Neptune.
#
# Access: IAM database authentication is ON. The runtime role gets read-only
# neptune-db actions and the loader role load actions, both scoped to this
# cluster's resource ID (identity module, wired through cluster_resource_id
# in the environment root). The bulk loader reads graph exports through the
# associated neptune-s3-loader role and the S3 gateway endpoint on the data
# route table. Network: private data subnets only, the neptune security group
# admits 8182 only from the workload groups; publicly_accessible is false.

locals {
  instances = var.enabled ? 1 : 0
}

resource "aws_neptune_subnet_group" "this" {
  count = local.instances

  name        = var.cluster_identifier
  description = "Private data subnets for ${var.cluster_identifier}"
  subnet_ids  = var.subnet_ids
}

resource "aws_neptune_cluster_parameter_group" "this" {
  count = local.instances

  name        = "${var.cluster_identifier}-cluster"
  family      = var.parameter_group_family
  description = "Cluster parameters for ${var.cluster_identifier}"

  # Audit log off: it would ship every query to CloudWatch Logs (ingestion
  # cost); observability is decided in step a3.
  parameter {
    name  = "neptune_enable_audit_log"
    value = "0"
  }
}

resource "aws_neptune_parameter_group" "this" {
  count = local.instances

  name        = "${var.cluster_identifier}-instance"
  family      = var.parameter_group_family
  description = "Instance parameters for ${var.cluster_identifier}"

  parameter {
    name  = "neptune_query_timeout"
    value = tostring(var.query_timeout_ms)
  }
}

resource "aws_neptune_cluster" "this" {
  count = local.instances

  cluster_identifier                   = var.cluster_identifier
  engine                               = "neptune"
  engine_version                       = var.engine_version
  port                                 = 8182
  neptune_subnet_group_name            = aws_neptune_subnet_group.this[0].name
  neptune_cluster_parameter_group_name = aws_neptune_cluster_parameter_group.this[0].name
  vpc_security_group_ids               = [var.security_group_id]

  iam_database_authentication_enabled = true
  iam_roles                           = [var.bulk_loader_role_arn]

  storage_encrypted = true
  kms_key_arn       = var.kms_key_arn

  serverless_v2_scaling_configuration {
    min_capacity = var.min_capacity_ncu
    max_capacity = var.max_capacity_ncu
  }

  backup_retention_period = var.backup_retention_days
  preferred_backup_window = var.preferred_backup_window
  copy_tags_to_snapshot   = true
  deletion_protection     = var.deletion_protection
  skip_final_snapshot     = var.skip_final_snapshot
  # Unique per load-and-query window (repair 1, S3-5): a second enable and
  # disable cycle would otherwise collide on an existing "<id>-final"
  # snapshot. The identifier is stored with the cluster at create time and
  # used when the cluster is deleted.
  final_snapshot_identifier = var.skip_final_snapshot ? null : "${var.cluster_identifier}-final-${var.final_snapshot_window_id}"

  # Repair 1 (S3-6): an ephemeral cluster. Modifications such as turning
  # deletion protection off before a teardown take effect at once instead of
  # waiting for the maintenance window (UNVERIFIED offline which attributes
  # Neptune defers otherwise).
  apply_immediately = true

  tags = { Name = var.cluster_identifier }

  # Lifecycle decision (stateful): no prevent_destroy (not allowed with a
  # variable; the course cluster must be removable). Safeguards: deletion
  # protection (its own switch, independent of cleanup_mode, human decision
  # D3) and a final snapshot unless skip_final_snapshot. A change of
  # engine_version across a major line, kms_key_arn, storage_encrypted or the
  # subnet group REPLACES the cluster and loses the graph; the graph is then
  # rebuilt from the S3 bulk export, and scripts/plan.sh refuses such a plan
  # without the Neptune teardown approval. The persistent variant adds
  # prevent_destroy and 7-day backups.
}

resource "aws_neptune_cluster_instance" "writer" {
  count = local.instances

  identifier                   = "${var.cluster_identifier}-writer"
  cluster_identifier           = aws_neptune_cluster.this[0].id
  engine                       = "neptune"
  engine_version               = var.engine_version
  instance_class               = "db.serverless" # capacity comes from the scaling configuration
  neptune_parameter_group_name = aws_neptune_parameter_group.this[0].name
  neptune_subnet_group_name    = aws_neptune_subnet_group.this[0].name
  publicly_accessible          = false
  apply_immediately            = true
  # false (repair 1, S3-6): an AWS-applied minor upgrade would make the next
  # plan try to set the pinned engine_version back (a downgrade). Upgrades
  # are made by changing engine_version in Terraform instead.
  auto_minor_version_upgrade = false

  tags = { Name = "${var.cluster_identifier}-writer" }

  # One writer, no reader replica: a replica doubles the minimum capacity
  # cost and the course workload is a single user.
}
