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

variable "aws_owned_s3_write_arns" {
  description = "ARNs of AWS-owned S3 objects that EMR nodes must WRITE through the S3 gateway endpoint (the EMR system logs bucket). Kept apart from the read list. Built in the environment from the Region."
  type        = list(string)
  default     = []

  validation {
    condition     = alltrue([for a in var.aws_owned_s3_write_arns : can(regex("^arn:aws[a-z-]*:s3:::[a-z0-9][a-z0-9.-]+[a-z0-9]/\\*$", a))])
    error_message = "Each aws_owned_s3_write_arns entry must be arn:<partition>:s3:::<bucket>/* (no wildcard in the bucket name)."
  }
}

variable "runtime_ingress_cidrs" {
  description = "IPv4 CIDRs allowed to reach the runtime task on runtime_ingress_port (plain HTTP). Each must be a /32 single address."
  type        = list(string)
  # Default [] : no inbound rule is created and the runtime group stays closed.
  default = []

  validation {
    condition     = length(var.runtime_ingress_cidrs) <= 3 && alltrue([for c in var.runtime_ingress_cidrs : can(regex("^((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])/32$", c)) && c != "0.0.0.0/32"])
    error_message = "runtime_ingress_cidrs: at most 3 entries, each a dotted-quad IPv4 /32 (0.0.0.0/0, 0.0.0.0/32, IPv6 and ranges are refused)."
  }
}

variable "runtime_ingress_port" {
  description = "TCP port opened on the runtime group for runtime_ingress_cidrs (the container port)."
  type        = number
  default     = 8080

  validation {
    condition     = var.runtime_ingress_port >= 1024 && var.runtime_ingress_port <= 65535
    error_message = "runtime_ingress_port must be 1024 to 65535."
  }
}
