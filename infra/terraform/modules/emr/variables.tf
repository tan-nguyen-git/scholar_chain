variable "enabled" {
  description = "Create the cluster. false creates nothing (no cluster, no security group)."
  type        = bool
  # Default false: an EMR cluster bills every instance-hour it exists. It is
  # created only for a bounded run window (human decision 12, USD 25 total).
  default = false
}

variable "cluster_name" {
  description = "Cluster name (from naming.tf)."
  type        = string
}

variable "runtime" {
  description = "Which job runtime this cluster serves: mapreduce (hadoop job jar) or spark (spark job jar)."
  type        = string

  validation {
    condition     = contains(["mapreduce", "spark"], var.runtime)
    error_message = "runtime must be mapreduce or spark."
  }
}

variable "release_label" {
  description = "EMR release label."
  type        = string
  # No default here: the environment root passes the label from the
  # dependency ledger for each runtime (see environments/course/variables.tf).

  validation {
    condition     = can(regex("^emr-[a-z0-9.-]+$", var.release_label))
    error_message = "release_label must look like emr-7.13.0."
  }
}

variable "applications" {
  description = "EMR applications to install."
  type        = list(string)

  validation {
    condition     = length(var.applications) >= 1 && alltrue([for a in var.applications : contains(["Hadoop", "Spark"], a)])
    error_message = "applications may contain only Hadoop and Spark."
  }
}

variable "subnet_id" {
  description = "Private application subnet of the cluster (tagged for the EMR managed policy)."
  type        = string
}

variable "vpc_id" {
  description = "VPC of the EMR-managed security groups."
  type        = string
}

variable "vpc_cidr_block" {
  description = "CIDR of the VPC. The EMR-managed security groups get egress to it (never 0.0.0.0/0)."
  type        = string
}

variable "additional_security_group_ids" {
  description = "Extra security groups for every node (the a1 batch group: egress to the gateway endpoints, the interface endpoints and Neptune)."
  type        = list(string)
}

variable "service_role_arn" {
  description = "EMR service role (step a1)."
  type        = string
}

variable "instance_profile_arn" {
  description = "EMR EC2 instance profile (step a1)."
  type        = string
}

variable "log_uri" {
  description = "S3 URI for cluster logs (separate EMR log bucket, emr/<runtime>/ prefix)."
  type        = string

  validation {
    condition     = can(regex("^s3://[a-z0-9][a-z0-9.-]+[a-z0-9]/emr/", var.log_uri))
    error_message = "log_uri must be under s3://<EMR log bucket>/emr/."
  }
}

variable "primary_instance_type" {
  description = "Primary node instance type."
  type        = string
  # Default m5.xlarge (4 vCPU, 16 GiB): a small general-purpose type that EMR
  # supports for every release; about USD 0.24 per hour including the EMR fee
  # in us-east-2 (UNVERIFIED price).
  default = "m5.xlarge"
}

variable "core_instance_type" {
  description = "Core node instance type."
  type        = string
  # Default m5.xlarge: same reason and price as the primary node.
  default = "m5.xlarge"
}

variable "core_instance_count" {
  description = "Initial core node count. Fixed unless managed_scaling is set; a change on a live cluster is ignored (recreate it)."
  type        = number
  # Default 2 here (the module default is unchanged): two YARN workers keep a
  # 100,000-work bounded run parallel while the cluster costs about USD 0.72
  # per hour in total (UNVERIFIED price). The course environment passes 1.
  default = 2

  validation {
    condition     = var.core_instance_count >= 1 && var.core_instance_count <= 4
    error_message = "core_instance_count must be 1 to 4 (hard maximum; raising it needs the human's approval with a cost estimate)."
  }
}

variable "managed_scaling" {
  description = "EMR managed scaling limits in instances (core group only, on-demand). null creates no policy. min_units equal to max_units also creates no policy (fixed size = core_instance_count), because EMR rejects max equal to min (2026-11-19: 'Invalid configuration for managed scaling. The specified max capacity must be greater than min capacity.'). A policy is created only when max_units > min_units."
  type = object({
    min_units = number
    max_units = number
  })
  # Default null: fixed capacity as before. Hard maximum 4 matches
  # core_instance_count; raising it needs the human's approval with a cost
  # estimate.
  default = null

  validation {
    condition     = var.managed_scaling == null ? true : (var.managed_scaling.min_units >= 1 && var.managed_scaling.max_units <= 4 && var.managed_scaling.min_units <= var.managed_scaling.max_units)
    error_message = "managed_scaling needs 1 <= min_units <= max_units <= 4."
  }
}

variable "core_ebs_size_gib" {
  description = "gp3 data volume size per core node, GiB."
  type        = number
  # Default 64: HDFS replicas and shuffle spill for a bounded subset; about
  # USD 0.007 per hour per node at about USD 0.08 per GB-month (UNVERIFIED
  # price).
  default = 64

  validation {
    condition     = var.core_ebs_size_gib >= 32 && var.core_ebs_size_gib <= 256
    error_message = "core_ebs_size_gib must be 32 to 256."
  }
}

variable "idle_timeout_seconds" {
  description = "EMR auto-termination idle timeout in seconds."
  type        = number
  # Default 1800 (30 minutes): an IDLE cluster terminates itself after 30
  # minutes (about USD 0.37 at the default size, UNVERIFIED price). A busy or
  # hung cluster is NOT bounded by this timeout (see main.tf, "Lifetime").
  # Stages are submitted by the state machine, not by hand.
  default = 1800

  validation {
    condition     = var.idle_timeout_seconds >= 600 && var.idle_timeout_seconds <= 7200
    error_message = "idle_timeout_seconds must be 600 to 7200."
  }
}

variable "ebs_root_volume_size_gib" {
  description = "Root EBS volume size of every node, GiB."
  type        = number
  # Default 32: room for the job jars and logs before they are pushed to S3.
  default = 32
}

variable "step_concurrency_level" {
  description = "Number of EMR steps that may run at the same time on the cluster (aws_emr_cluster step_concurrency_level)."
  type        = number
  # Default 1 keeps all earlier behaviour: steps run one after another. A
  # value above 1 raises the YARN load a cluster can receive at once, so it
  # is cost relevant. The provider and EMR accept 1 to 256 (UNVERIFIED here:
  # the documentation server was not reachable; the range is from memory of
  # the EMR API, StepConcurrencyLevel). The environment caps it at 3.
  default = 1

  validation {
    condition     = var.step_concurrency_level >= 1 && var.step_concurrency_level <= 256
    error_message = "step_concurrency_level must be 1 to 256."
  }
}
