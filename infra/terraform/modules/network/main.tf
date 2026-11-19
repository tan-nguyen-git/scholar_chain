# Network: one VPC, three subnet tiers in each of var.az_count AZs, NO NAT.
#
# Tiers
#   public       : public-IP Fargate tasks with NO inbound rule: the runtime
#                  task (runtime_egress group) and, when Phase 13 defines
#                  them, the loader and embedding tasks (loader_egress group).
#                  Outbound: TCP 443 to anywhere (Anthropic, Voyage, S3
#                  Vectors, ECR, Logs, Secrets Manager; no NAT) and TCP 8182
#                  to the Neptune group only. The 8182 group-to-group rule
#                  stays inside the VPC and is within the accepted "public IP,
#                  outbound HTTPS" egress decision (human decision D6, Phase
#                  12 repair 1). Instances launched here get no public IP by
#                  default; the ECS service or task must ask for one.
#   private app  : EMR nodes (and any future private task). No route to the
#                  internet; reach S3 and DynamoDB through the gateway
#                  endpoints and other AWS APIs only through interface
#                  endpoints. Loaders and embedding tasks are NOT placed here
#                  (repair 1, N4): they call Voyage and S3 Vectors, which have
#                  no gateway endpoint.
#   private data : Neptune. No route to the internet.
#
# Egress without NAT
#   S3 gateway endpoint on the public, app and data route tables; DynamoDB
#   gateway endpoint on the public and app route tables only (no data-tier
#   store calls DynamoDB). Both are free. Interface endpoints are optional
#   (var.interface_endpoint_services, default none) because each one is a
#   standing hourly charge.

data "aws_availability_zones" "available" {
  state = "available"

  filter {
    name   = "opt-in-status"
    values = ["opt-in-not-required"]
  }
}

data "aws_caller_identity" "current" {}

locals {
  azs = slice(data.aws_availability_zones.available.names, 0, var.az_count)

  # /24 per subnet: public 0..2, private app 10..12, private data 20..22
  # (with the default /16). 251 usable addresses per subnet is far above the
  # bounded task and EMR counts of this project.
  public_cidrs = [for i in range(var.az_count) : cidrsubnet(var.vpc_cidr, 8, i)]
  app_cidrs    = [for i in range(var.az_count) : cidrsubnet(var.vpc_cidr, 8, 10 + i)]
  data_cidrs   = [for i in range(var.az_count) : cidrsubnet(var.vpc_cidr, 8, 20 + i)]

  # Tag that AWS's managed EMR policy AmazonEMRServicePolicy_v2 requires on the
  # subnets and security groups EMR may use (it scopes EMR's own permissions).
  emr_managed_tag = { "for-use-with-amazon-emr-managed-policies" = "true" }
}

resource "aws_vpc" "this" {
  cidr_block           = var.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true # required for private DNS of interface endpoints and Neptune

  # 2026-11-19 (security change): the EMR service creates its own
  # emr-service-vpce interface endpoint in this VPC. AmazonEMRServicePolicy_v2
  # allows ec2:CreateVpcEndpoint on the vpc resource only when the VPC carries
  # the EMR managed-policy tag, so the VPC is tagged like the app subnets.
  tags = merge(local.emr_managed_tag, { Name = "${var.name_prefix}-vpc" })
}

# Lock down the default security group: no ingress, no egress. Nothing should
# use it; every workload gets a role-specific group below.
resource "aws_default_security_group" "this" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name_prefix}-default-locked" }
}

resource "aws_internet_gateway" "this" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name_prefix}-igw" }
}

# ---------------------------------------------------------------- subnets

resource "aws_subnet" "public" {
  count = var.az_count

  vpc_id            = aws_vpc.this.id
  cidr_block        = local.public_cidrs[count.index]
  availability_zone = local.azs[count.index]

  # false: nothing gets a public IP implicitly. The one runtime egress task
  # requests a public IP explicitly in its ECS network configuration.
  map_public_ip_on_launch = false

  tags = { Name = "${var.name_prefix}-public-${local.azs[count.index]}", Tier = "public" }
}

resource "aws_subnet" "app" {
  count = var.az_count

  vpc_id                  = aws_vpc.this.id
  cidr_block              = local.app_cidrs[count.index]
  availability_zone       = local.azs[count.index]
  map_public_ip_on_launch = false

  tags = merge(local.emr_managed_tag, { Name = "${var.name_prefix}-app-${local.azs[count.index]}", Tier = "private-app" })
}

resource "aws_subnet" "data" {
  count = var.az_count

  vpc_id                  = aws_vpc.this.id
  cidr_block              = local.data_cidrs[count.index]
  availability_zone       = local.azs[count.index]
  map_public_ip_on_launch = false

  tags = { Name = "${var.name_prefix}-data-${local.azs[count.index]}", Tier = "private-data" }
}

# ----------------------------------------------------------- route tables

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name_prefix}-public-rt" }
}

# The only default route in the VPC. It serves the public tier only.
resource "aws_route" "public_internet" {
  route_table_id         = aws_route_table.public.id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.this.id
}

resource "aws_route_table_association" "public" {
  count          = var.az_count
  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

# One route table per private tier, shared across AZs: with no NAT there is no
# per-AZ next hop to keep separate. Neither table has a default route.
resource "aws_route_table" "app" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name_prefix}-app-rt" }
}

resource "aws_route_table_association" "app" {
  count          = var.az_count
  subnet_id      = aws_subnet.app[count.index].id
  route_table_id = aws_route_table.app.id
}

resource "aws_route_table" "data" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name_prefix}-data-rt" }
}

resource "aws_route_table_association" "data" {
  count          = var.az_count
  subnet_id      = aws_subnet.data[count.index].id
  route_table_id = aws_route_table.data.id
}

# ------------------------------------------------------- gateway endpoints

# Endpoint policies are a perimeter, not a grant: IAM role policies grant the
# least-privilege actions. The endpoint policy only limits WHICH buckets and
# tables can be reached through the endpoint (this account's, plus the listed
# AWS-owned read-only buckets), so a compromised workload cannot copy data to
# a bucket in another account over the endpoint.
data "aws_iam_policy_document" "s3_endpoint" {
  statement {
    sid    = "OwnAccountResourcesOnly"
    effect = "Allow"
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    # Wildcard reason: endpoint policies are evaluated in addition to IAM; the
    # roles already restrict actions. The control here is the resource-account
    # condition, which applies to every S3 action.
    actions   = ["s3:*"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "aws:ResourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }

  dynamic "statement" {
    for_each = length(var.aws_owned_s3_read_arns) > 0 ? [1] : []
    content {
      sid    = "AwsOwnedReadOnly"
      effect = "Allow"
      # Wildcard principal reason: endpoint policies name no caller; the
      # IAM roles grant the callers. This statement only lets GetObject reach
      # the listed AWS-owned buckets (ECR layers, EMR and Amazon Linux
      # repositories), which the account-perimeter statement above excludes.
      principals {
        type        = "*"
        identifiers = ["*"]
      }
      actions   = ["s3:GetObject"]
      resources = var.aws_owned_s3_read_arns
    }
  }

  # EMR system logs bucket (AWS page of 2026-11-18, s3:Put* when cluster
  # logging is enabled). Perimeter only: it lets the write reach the AWS-owned
  # bucket, which the account-perimeter statement excludes. It grants no
  # identity permission. Whether the node signs this write with the instance
  # role (which then has no matching IAM allow) or AWS writes it with its own
  # credentials is UNVERIFIED offline; no instance-role statement is added.
  dynamic "statement" {
    for_each = length(var.aws_owned_s3_write_arns) > 0 ? [1] : []
    content {
      sid    = "AwsOwnedEmrLogsWrite"
      effect = "Allow"
      principals {
        type        = "*"
        identifiers = ["*"]
      }
      actions   = ["s3:Put*"]
      resources = var.aws_owned_s3_write_arns
    }
  }
}

resource "aws_vpc_endpoint" "s3" {
  vpc_id            = aws_vpc.this.id
  service_name      = "com.amazonaws.${var.region}.s3"
  vpc_endpoint_type = "Gateway"
  policy            = data.aws_iam_policy_document.s3_endpoint.json

  # Public table included: keeps the runtime task's S3 traffic off the
  # internet path. Data table included: the Neptune bulk loader requires an S3
  # gateway endpoint in the cluster's VPC.
  route_table_ids = [aws_route_table.public.id, aws_route_table.app.id, aws_route_table.data.id]

  tags = { Name = "${var.name_prefix}-s3-gw" }
}

data "aws_iam_policy_document" "dynamodb_endpoint" {
  statement {
    sid    = "OwnAccountTablesOnly"
    effect = "Allow"
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    # Wildcard reason: same as the S3 endpoint; the perimeter is the
    # resource-account condition, the grants are in the IAM roles.
    actions   = ["dynamodb:*"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "aws:ResourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}

resource "aws_vpc_endpoint" "dynamodb" {
  vpc_id            = aws_vpc.this.id
  service_name      = "com.amazonaws.${var.region}.dynamodb"
  vpc_endpoint_type = "Gateway"
  policy            = data.aws_iam_policy_document.dynamodb_endpoint.json

  # Not on the data table: no data-tier store calls DynamoDB.
  route_table_ids = [aws_route_table.public.id, aws_route_table.app.id]

  tags = { Name = "${var.name_prefix}-dynamodb-gw" }
}

# ------------------------------------------------------- security groups
#
# Chained by role: every rule that admits traffic names a source security
# group, never a CIDR. The only CIDR rules are the public tasks' outbound 443
# to the internet (runtime_egress and loader_egress), which the Anthropic,
# Voyage and S3 Vectors calls require.
#
# A group created by aws_security_group with no inline rules has AWS's default
# allow-all egress removed by Terraform, so each group starts closed
# (Terraform provider behaviour as documented; UNVERIFIED offline).

resource "aws_security_group" "runtime_egress" {
  name        = "${var.name_prefix}-runtime-egress"
  description = "Runtime Fargate task in a public subnet: no inbound, outbound HTTPS and Neptune only"
  vpc_id      = aws_vpc.this.id
  tags        = { Name = "${var.name_prefix}-runtime-egress", Role = "runtime-egress" }
}

# Repair 1 (N4): placement decision for the storage loaders (S07, S09) and
# embedding generation (S08). They run as PUBLIC-subnet Fargate tasks with a
# public IP and this group: no inbound, outbound 443 to anywhere and 8182 to
# Neptune, the same shape and the same accepted trade-off as the runtime task
# (a compromised task could send data out over 443). Reason: they call Voyage
# (internet) and S3 Vectors (no gateway endpoint), and pull their image and
# write logs. Rejected: private app subnets plus interface endpoints for
# s3vectors, ecr.api, ecr.dkr, logs and secretsmanager: 5 services x 2 AZs x
# about USD 0.01 per AZ-hour = about USD 0.10 per hour, about USD 73 per month
# standing (UNVERIFIED prices), and Voyage would still need internet egress.
# No loader task definition exists yet (Phase 13, storage-engineer and
# rag-engineer); this group costs nothing until a task uses it.
resource "aws_security_group" "loader_egress" {
  name        = "${var.name_prefix}-loader-egress"
  description = "Loader and embedding Fargate tasks in a public subnet: no inbound, outbound HTTPS and Neptune only"
  vpc_id      = aws_vpc.this.id
  tags        = { Name = "${var.name_prefix}-loader-egress", Role = "loader-egress" }
}

resource "aws_security_group" "app" {
  name        = "${var.name_prefix}-app"
  description = "Private application workloads: outbound to gateway endpoints, interface endpoints and Neptune only"
  vpc_id      = aws_vpc.this.id
  tags        = { Name = "${var.name_prefix}-app", Role = "app" }
}

resource "aws_security_group" "batch" {
  name        = "${var.name_prefix}-batch"
  description = "EMR nodes: outbound to gateway endpoints, interface endpoints and Neptune only"
  vpc_id      = aws_vpc.this.id
  tags        = merge(local.emr_managed_tag, { Name = "${var.name_prefix}-batch", Role = "batch" })
}

resource "aws_security_group" "neptune" {
  name        = "${var.name_prefix}-neptune"
  description = "Neptune: inbound 8182 from workload groups only; outbound HTTPS to the S3 gateway endpoint only"
  vpc_id      = aws_vpc.this.id
  tags        = { Name = "${var.name_prefix}-neptune", Role = "data-neptune" }
}

resource "aws_security_group" "endpoints" {
  name        = "${var.name_prefix}-endpoints"
  description = "Interface VPC endpoints: inbound 443 from the workload groups only"
  vpc_id      = aws_vpc.this.id
  tags        = { Name = "${var.name_prefix}-endpoints", Role = "endpoints" }
}

# Public-subnet task groups (runtime_egress, loader_egress): outbound only.
# Not created before repair 1 was applied anywhere, so the for_each addresses
# replace the earlier single runtime rules without any live change.
locals {
  public_task_sgs = {
    runtime = aws_security_group.runtime_egress.id
    loader  = aws_security_group.loader_egress.id
  }
}

resource "aws_vpc_security_group_egress_rule" "public_task_https_internet" {
  for_each = local.public_task_sgs

  security_group_id = each.value
  description       = "HTTPS to Anthropic, Voyage, S3 Vectors and public AWS endpoints (ECR, Logs, Secrets Manager) since there is no NAT"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0" # destination IPs of the external APIs are not stable; port is the control
}

# Phase 15 route (a): optional narrow inbound for the ONE runtime task, plain
# HTTP (the service serves no TLS; the bearer token crosses the network in the
# clear, and /healthz and /readyz are unauthenticated). One rule per /32 in
# runtime_ingress_cidrs; none when the list is empty (the default). The group
# description still says "no inbound" because changing it would REPLACE the
# group; that text is TRUE ONLY WHILE runtime_ingress_cidrs IS EMPTY.
resource "aws_vpc_security_group_ingress_rule" "runtime_http" {
  for_each = toset(var.runtime_ingress_cidrs)

  security_group_id = aws_security_group.runtime_egress.id
  description       = "Plain HTTP to the services task from one operator address"
  ip_protocol       = "tcp"
  from_port         = var.runtime_ingress_port
  to_port           = var.runtime_ingress_port
  cidr_ipv4         = each.value
}

resource "aws_vpc_security_group_egress_rule" "public_task_to_neptune" {
  for_each = local.public_task_sgs

  security_group_id            = each.value
  description                  = "openCypher queries and bulk-load requests to Neptune (inside the VPC; human decision D6)"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = aws_security_group.neptune.id
}

# Repair 1 (N2): the Neptune bulk loader reads the graph exports from S3
# through the S3 gateway endpoint in the cluster's VPC. If that traffic leaves
# through the cluster's network interfaces, the neptune group needs this
# egress (UNVERIFIED offline whether the cluster security group filters it;
# the rule is scoped to the S3 gateway prefix list, so it opens no internet
# path).
resource "aws_vpc_security_group_egress_rule" "neptune_https_s3" {
  security_group_id = aws_security_group.neptune.id
  description       = "HTTPS to S3 through the gateway endpoint (Neptune bulk loader)"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = aws_vpc_endpoint.s3.prefix_list_id
}

# app and batch: same outbound shape, separate groups so Neptune and future
# ingress rules can tell them apart.
locals {
  private_workload_sgs = {
    app   = aws_security_group.app.id
    batch = aws_security_group.batch.id
  }
}

resource "aws_vpc_security_group_egress_rule" "private_https_s3" {
  for_each = local.private_workload_sgs

  security_group_id = each.value
  description       = "HTTPS to S3 through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = aws_vpc_endpoint.s3.prefix_list_id
}

resource "aws_vpc_security_group_egress_rule" "private_https_dynamodb" {
  for_each = local.private_workload_sgs

  security_group_id = each.value
  description       = "HTTPS to DynamoDB through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = aws_vpc_endpoint.dynamodb.prefix_list_id
}

resource "aws_vpc_security_group_egress_rule" "private_https_endpoints" {
  for_each = local.private_workload_sgs

  security_group_id            = each.value
  description                  = "HTTPS to interface VPC endpoints"
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  referenced_security_group_id = aws_security_group.endpoints.id
}

resource "aws_vpc_security_group_egress_rule" "private_to_neptune" {
  for_each = local.private_workload_sgs

  security_group_id            = each.value
  description                  = "openCypher and bulk-load requests to Neptune"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = aws_security_group.neptune.id
}

# neptune: inbound from the four workload groups only.
resource "aws_vpc_security_group_ingress_rule" "neptune_from_workloads" {
  for_each = merge(local.private_workload_sgs, local.public_task_sgs)

  security_group_id            = aws_security_group.neptune.id
  description                  = "Neptune 8182 from the ${each.key} group"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = each.value
}

# endpoints: inbound 443 from the workload groups only. Repair 1 (N1): the
# public task groups are included because private DNS on an interface
# endpoint resolves for the whole VPC, public subnets too, so with an ECR,
# Logs or Secrets Manager endpoint enabled the public tasks' calls land on the
# endpoint and would otherwise be dropped here (task start would fail).
resource "aws_vpc_security_group_ingress_rule" "endpoints_from_workloads" {
  for_each = merge(local.private_workload_sgs, local.public_task_sgs)

  security_group_id            = aws_security_group.endpoints.id
  description                  = "HTTPS from the ${each.key} group"
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  referenced_security_group_id = each.value
}

# ---------------------------------------------- optional interface endpoints

resource "aws_vpc_endpoint" "interface" {
  for_each = toset(var.interface_endpoint_services)

  vpc_id              = aws_vpc.this.id
  service_name        = "com.amazonaws.${var.region}.${each.value}"
  vpc_endpoint_type   = "Interface"
  private_dns_enabled = true
  subnet_ids          = aws_subnet.app[*].id
  security_group_ids  = [aws_security_group.endpoints.id]

  tags = { Name = "${var.name_prefix}-${replace(each.value, ".", "-")}-if" }
}
