output "vpc_id" {
  description = "VPC ID."
  value       = aws_vpc.this.id
}

output "availability_zones" {
  description = "AZs the subnets are spread over."
  value       = local.azs
}

output "public_subnet_ids" {
  description = "Public subnets. Only public-IP Fargate tasks with the runtime_egress or loader_egress group may be placed here."
  value       = aws_subnet.public[*].id
}

output "app_subnet_ids" {
  description = "Private application subnets (no internet route)."
  value       = aws_subnet.app[*].id
}

output "data_subnet_ids" {
  description = "Private data subnets (no internet route)."
  value       = aws_subnet.data[*].id
}

output "route_table_ids" {
  description = "Route table IDs by tier."
  value = {
    public = aws_route_table.public.id
    app    = aws_route_table.app.id
    data   = aws_route_table.data.id
  }
}

output "security_group_ids" {
  description = "Role security groups."
  value = {
    runtime_egress = aws_security_group.runtime_egress.id
    loader_egress  = aws_security_group.loader_egress.id
    app            = aws_security_group.app.id
    batch          = aws_security_group.batch.id
    neptune        = aws_security_group.neptune.id
    endpoints      = aws_security_group.endpoints.id
  }
}

output "gateway_endpoint_ids" {
  description = "Gateway endpoint IDs."
  value = {
    s3       = aws_vpc_endpoint.s3.id
    dynamodb = aws_vpc_endpoint.dynamodb.id
  }
}

output "interface_endpoint_ids" {
  description = "Interface endpoint IDs by service (empty by default)."
  value       = { for k, v in aws_vpc_endpoint.interface : k => v.id }
}
