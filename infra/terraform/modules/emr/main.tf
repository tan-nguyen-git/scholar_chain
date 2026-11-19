# EMR (spec module 5): one ephemeral cluster for one job runtime, behind
# var.enabled (default false). The course environment instantiates this module
# twice, because the build pins two runtimes (build.sbt lines 12-17,
# project/dependency-ledger.properties lines 23-26):
#   mapreduce : the hadoop job jar on EMR emr-7.13.0 (Hadoop 3.4.2)
#   spark     : the spark job jar on emr-spark-8.1.0 (Spark 4.1.1, Scala 2.13)
# One cluster cannot carry two release labels.
#
# Placement (resolves the a1 reachability risk): PRIVATE application subnet,
# no public IP, no NAT. The nodes reach S3 and DynamoDB through the a1 gateway
# endpoints and the EMR control plane through the elasticmapreduce interface
# endpoint, which the environment root creates only while a cluster is
# enabled (environments/course/main.tf, local.emr_interface_endpoints).
# Rejected alternative: a public subnet. It would need public IPs on every
# node, EMR's managed groups in a public subnet accept EMR service traffic
# from the internet side, and the a1 public subnets are not tagged for the
# EMR managed policy. See infra/terraform/README.md, "EMR placement".
#
# Capacity: instance groups, 1 primary + core_instance_count core nodes
# (default 1, hard maximum 4), on-demand. Fixed size, except where
# var.managed_scaling is set (Phase 15, experiment B; the spark cluster only,
# see the managed scaling resource below). Scale-out is a cost risk, so the
# limits are explicit and capped at 4. No task group and no Spot:
# neither job runtime handles a lost node (a failed Hadoop stage or Spark step
# is not resumed), so a Spot reclaim would fail the whole run and cost a
# rerun. Note (repair 1, F4): JobMain's overwrite guard (requireFresh) checks
# local paths only and does not see an existing s3:// output directory, and
# JobMain runs the MapReduce LOCAL runner (Jobs.localConf), so as built a
# Hadoop stage runs in one JVM on the primary node, not on the core nodes. A
# cluster entry point is open for hadoop-engineer.
#
# Lifetime (repair 1, C5-3): auto-termination fires only when the cluster is
# IDLE. A hung step keeps it busy and billing with no upper bound from EMR
# itself. Bounds that exist: the Step Functions step and execution timeouts
# (whether a timeout cancels the running EMR step is UNVERIFIED offline), and
# the observability module's emr-<runtime>-busy-too-long alarm, which
# notifies (it cannot terminate a cluster); a human then sets the enable
# variable to false and applies.
#
# Encryption at rest: S3 output and logs use the bucket default SSE-KMS key
# (step a2). Node EBS volumes are encrypted only if the account's EBS
# encryption-by-default setting is on. The environment root does NOT manage
# it by default (repair 1, human decision D10,
# manage_ebs_encryption_by_default = false); see the plan.sh pre-check hint
# and infra/terraform/README.md. No EMR security
# configuration: local-disk encryption with the environment key would need
# nodes to call KMS directly, i.e. a kms interface endpoint and more KMS
# grants, for scratch data that is deleted with the cluster.
#
# Bootstrap and configuration: none. The job jars carry their dependencies
# (sbt packageJobs assemblies), every input is a step argument, and no
# secret is ever passed to a node.

# Phase 15 (experiment B): EMR managed scaling, optional per cluster. Bounds
# are explicit. The primary node is outside the limits. Only the core group
# exists, so maximum_core_capacity_units equals the maximum (no task group, no
# Spot). The environment root sets it for the spark cluster only. The
# precondition keeps the starting core count inside the scaling limits.
resource "aws_emr_managed_scaling_policy" "this" {
  count = var.enabled && var.managed_scaling != null ? 1 : 0

  lifecycle {
    precondition {
      condition     = var.core_instance_count >= var.managed_scaling.min_units && var.core_instance_count <= var.managed_scaling.max_units
      error_message = "core_instance_count must lie between managed_scaling min_units and max_units."
    }
  }

  cluster_id = aws_emr_cluster.this[0].id

  compute_limits {
    unit_type                       = "Instances"
    minimum_capacity_units          = var.managed_scaling.min_units
    maximum_capacity_units          = var.managed_scaling.max_units
    maximum_ondemand_capacity_units = var.managed_scaling.max_units
    maximum_core_capacity_units     = var.managed_scaling.max_units
  }
}

locals {
  emr_managed_tag = { "for-use-with-amazon-emr-managed-policies" = "true" }
  sg_names        = ["primary", "core", "service-access"]
}

# EMR-managed security groups. EMR adds the rules it needs between them when
# the cluster starts; Terraform defines none, so it does not fight EMR over
# them. revoke_rules_on_delete lets a destroy remove groups that reference
# each other. Tagged so AmazonEMRServicePolicy_v2 (a1 service role) may use
# them.
resource "aws_security_group" "emr" {
  for_each = var.enabled ? toset(local.sg_names) : toset([])

  name                   = "${var.cluster_name}-${each.key}"
  description            = "EMR-managed ${each.key} group of ${var.cluster_name}; rules are added by EMR"
  vpc_id                 = var.vpc_id
  revoke_rules_on_delete = true

  tags = merge(local.emr_managed_tag, { Name = "${var.cluster_name}-${each.key}", Role = "emr-${each.key}" })

  lifecycle {
    # EMR writes the rules; a later plan must not try to remove them.
    ignore_changes = [ingress, egress]
  }
}

resource "aws_emr_cluster" "this" {
  count = var.enabled ? 1 : 0

  name          = var.cluster_name
  release_label = var.release_label
  applications  = var.applications
  service_role  = var.service_role_arn
  log_uri       = var.log_uri

  # Ephemeral: the cluster waits for steps and terminates itself after
  # idle_timeout_seconds without work. No termination protection: the
  # cluster holds no state that is not on S3.
  keep_job_flow_alive_when_no_steps = true
  termination_protection            = false
  step_concurrency_level            = 1 # stages run one after another
  ebs_root_volume_size              = var.ebs_root_volume_size_gib

  auto_termination_policy {
    idle_timeout = var.idle_timeout_seconds
  }

  ec2_attributes {
    subnet_id                         = var.subnet_id
    instance_profile                  = var.instance_profile_arn
    emr_managed_master_security_group = aws_security_group.emr["primary"].id
    emr_managed_slave_security_group  = aws_security_group.emr["core"].id
    service_access_security_group     = aws_security_group.emr["service-access"].id
    additional_master_security_groups = join(",", var.additional_security_group_ids)
    additional_slave_security_groups  = join(",", var.additional_security_group_ids)
  }

  master_instance_group {
    instance_type  = var.primary_instance_type
    instance_count = 1
  }

  core_instance_group {
    instance_type  = var.core_instance_type
    instance_count = var.core_instance_count

    ebs_config {
      size                 = var.core_ebs_size_gib
      type                 = "gp3"
      volumes_per_instance = 1
    }
  }

  # Root cause fix (2026-11-19). With the v2 managed policies
  # (AmazonEMRServicePolicy_v2 on the service role) the CLUSTER itself must
  # carry the user tag for-use-with-amazon-emr-managed-policies = true. EMR
  # propagates it to the ENIs, instances, volumes and launch templates it
  # creates. Without it the cluster ended TERMINATED_WITH_ERRORS with
  # "VALIDATION_ERROR: Service role ... has insufficient EC2 permissions".
  # The tag is the local emr_managed_tag defined above. This resource serves
  # both runtimes (mapreduce and spark), so the tag applies to both.
  # Source: https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-iam-policies.html
  tags = merge(local.emr_managed_tag, { Name = var.cluster_name, Runtime = var.runtime })

  lifecycle {
    # Phase 15: with managed scaling EMR changes the core instance count at
    # run time. Without this, a later plan would show a cluster edit to put
    # the count back. This applies to EVERY cluster of this module, the
    # mapreduce cluster too: changing core_instance_count on a live cluster is
    # ignored by Terraform. The cluster is ephemeral, so recreate it instead
    # (set the enable flag to false, apply, then true).
    ignore_changes = [core_instance_group[0].instance_count]
  }

  # Lifecycle decision: stateless compute. Outputs and logs are on S3, so a
  # destroy or an auto-termination loses nothing. After auto-termination the
  # next plan shows the cluster to be created again; set the enable variable
  # to false and apply to record that it is gone. Until then the EMR
  # interface endpoint (environment root) keeps billing, because it follows
  # the enable variable, not the cluster's life (repair 1, C5-1). Any apply
  # that leaves the variable true recreates the cluster (C5-6).
}
