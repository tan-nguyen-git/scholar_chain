variable "name_prefix" {
  description = "Resource name prefix, for example scholarchain-course."
  type        = string
}

variable "region" {
  description = "AWS Region of the environment. Used to build VPC endpoint service names."
  type        = string
}

variable "vpc_cidr" {
  description = "IPv4 CIDR of the VPC."
  type        = string
  # Default 10.40.0.0/16 (65,536 addresses): an RFC 1918 block with room for
  # three /24 tiers per AZ; 10.40 avoids the common 10.0 and 172.31 defaults
  # so a later peering or VPN does not collide.
  default = "10.40.0.0/16"

  validation {
    condition     = can(cidrhost(var.vpc_cidr, 0)) && tonumber(split("/", var.vpc_cidr)[1]) <= 20
    error_message = "vpc_cidr must be a valid IPv4 CIDR no smaller than /20."
  }
}

variable "az_count" {
  description = "Number of Availability Zones to spread subnets over."
  type        = number
  # Default 2: the spec minimum (line 1772). Subnets and gateway endpoints cost
  # nothing per AZ; only optional interface endpoints scale with this number.
  default = 2

  validation {
    condition     = var.az_count >= 2 && var.az_count <= 3
    error_message = "az_count must be 2 or 3."
  }
}

variable "interface_endpoint_services" {
  description = "Short service names (for example ecr.api, ecr.dkr, logs, secretsmanager, sts, elasticmapreduce) that get an interface VPC endpoint in the private application subnets."
  type        = list(string)
  # Default [] (0 endpoints): each interface endpoint costs about USD 0.01 per
  # hour per AZ in us-east-2 (UNVERIFIED price, check the AWS pricing page),
  # so 4 services in 2 AZs is about USD 58 per month if left running, more than
  # twice the USD 25 project ceiling. Enable only for a short, justified window
  # (for example private-subnet ECR pulls or EMR without NAT) and say why.
  default = []

  validation {
    condition     = length(var.interface_endpoint_services) <= 8 && alltrue([for s in var.interface_endpoint_services : can(regex("^[a-z0-9.-]+$", s))])
    error_message = "At most 8 interface endpoint services, each a short lowercase service name."
  }
}

variable "aws_owned_s3_read_arns" {
  description = "ARNs of AWS-owned S3 objects that workloads must read through the S3 gateway endpoint (ECR image layers, EMR and Amazon Linux repositories). Built in the environment from the Region."
  type        = list(string)
  # Default [] here; the environment root passes the Region-specific list.
  default = []
}
