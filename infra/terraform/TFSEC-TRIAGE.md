# tfsec triage (Phase 13, human decision 9)

Tool: tfsec v1.28.14 (`tfsec --version`), local static scan, no AWS contact.
Command per module (same flags as `scripts/check.sh` step 7):
`tfsec infra/terraform/modules/<name> --no-colour --no-module-downloads --format json --soft-fail`

Counts per module, before and after this change (observed):

| Module | Before | After |
|---|---|---|
| compute | 1 (1 LOW) | 1 |
| data-lake | 36 (24 HIGH, 8 MEDIUM, 4 LOW) | 8 (8 MEDIUM) |
| dynamodb | 6 (6 MEDIUM) | 6 |
| identity | 1 (1 HIGH) | 1 |
| network | 1 (1 MEDIUM) | 1 |
| emr, foundation, neptune, observability, vectors, workflow | 0 | 0 |
| Total | 45 | 17 (1 HIGH, 15 MEDIUM, 1 LOW) |

`environments/course` cannot be scanned: tfsec 1.28.14 stops with
"naming.tf:150: Unsupported block type; Blocks of type "check" are not expected
here". The root is therefore not covered by tfsec (not verified by any other scanner).

## Findings

| Module | Rule | Sev | Resource | What the rule says | Decision |
|---|---|---|---|---|---|
| data-lake | AVD-AWS-0086 aws-s3-block-public-acls (x4) | HIGH | aws_s3_bucket.this[*] | Bucket has no public ACL block | FALSE POSITIVE. `aws_s3_bucket_public_access_block.this` sets all four flags true for every bucket (for_each over the buckets). tfsec cannot follow `each.value.id` through for_each. Silenced with `#tfsec:ignore` on the bucket. |
| data-lake | 0087 block-public-policy, 0091 ignore-public-acls, 0093 no-public-buckets (x4 each) | HIGH | same | Same public access block settings | FALSE POSITIVE, same reason and same silencing. |
| data-lake | 0094 specify-public-access-block (x4) | LOW | same | No public access block resource | FALSE POSITIVE, same reason. |
| data-lake | 0088 enable-bucket-encryption (x4) | HIGH | same | No server-side encryption | FALSE POSITIVE. `aws_s3_bucket_server_side_encryption_configuration.this` applies SSE-KMS with bucket keys. Silenced. |
| data-lake | 0132 encryption-customer-key (x4) | HIGH | same | Use a customer-managed key | FALSE POSITIVE. The encryption resource uses `var.kms_key_arn`, the one environment customer-managed key. No key per bucket was added. Silenced. |
| data-lake | 0089 enable-bucket-logging (x4; the emr_logs bucket now has self-logging to _s3-access/, so it no longer needs this exception, 2026-11-19) | MEDIUM | same | No S3 access logging | ACCEPTED. Needs an access-log bucket (standing resource, storage and request cost, a further bucket to secure) for a USD 25, ephemeral course environment. Object-level activity is not audited; CloudTrail data events are not enabled either. Revisit for the persistent variant. |
| data-lake | 0090 enable-versioning (x4) | MEDIUM | same | Versioning not enabled | FALSE POSITIVE for defaults. `aws_s3_bucket_versioning.this` uses `var.versioning_status`, whose course default is Enabled for all four roles. tfsec cannot evaluate the link. Left unsilenced because the status is configurable (a Suspended override would make it true). |
| dynamodb | 0024 enable-table-pitr (x6: analytics, query_job, entity_link_cache, query_session, evidence_index, idempotency) | MEDIUM | aws_dynamodb_table.this[*] | Point-in-time recovery off | ACCEPTED. PITR is on only for the tables named in `point_in_time_recovery_tables` (the audit and serving tables). These six are caches, job state, sessions, derived analytics and idempotency keys, rebuildable from pipeline outputs. PITR is billed per GB-month; it is not justified for the course budget. tfsec flags `contains(...)` as unevaluated and flags the table type regardless. Deletion protection stays on. |
| identity | 0057 iam-no-policy-wildcards | HIGH | data.aws_iam_policy_document.states, roles_workflow.tf:93 (statement VendedLogDelivery) | Wildcard resource in an IAM policy | ACCEPTED, with the concrete reason. The CloudWatch Logs vended-delivery actions Step Functions logging needs (`logs:CreateLogDelivery` and the others in that statement) do not support resource-level permissions (reason recorded in the file; AWS documentation not re-checked here, UNVERIFIED). The one wider grant is `logs:PutResourcePolicy` on `*`, already noted in the file (IAM-8). Not fixed because removing or narrowing it would break state machine logging; removing logging is a design decision for the human. Left visible, not silenced. This is the one remaining HIGH. |
| network | 0178 vpc-flow-logs | MEDIUM | aws_vpc.this | VPC flow logs not enabled | ACCEPTED. A flow-log group and delivery add standing log-ingestion cost with no consumer in this project, and the VPC has no public workloads (no NAT gateway; the default security group is locked). Revisit for the persistent variant. |
| compute | 0034 ecs-enable-container-insights | LOW | aws_ecs_cluster.this | Container Insights off | ACCEPTED. Deliberately `disabled`: Insights publishes per-task custom metrics (cost). The alarms use the free AWS/ECS service metrics. Enable for a short diagnosis window. |

## Fixes made

One edit: `infra/terraform/modules/data-lake/main.tf`, seven `#tfsec:ignore:<id>` comment
lines above `aws_s3_bucket.this` (comments only). Effect on a plan: none. No resource,
attribute or lifecycle changed, so nothing is replaced or destroyed. It removes 28
false-positive findings (24 HIGH, 4 LOW). No genuine unfixed gap was found in public
access, encryption in transit (the bucket policy denies `aws:SecureTransport=false`) or
encryption at rest, so no functional Terraform fix was made.

## Verification and limits

- `terraform fmt -check -recursive` in `infra/terraform`: exit 0.
- `terraform init -backend=false -lockfile=readonly` and `terraform validate` in
  `environments/course`: "Success! The configuration is valid."
- Not verified: the `#tfsec:ignore` form works on 1.28.14 for the listed rule ids (observed
  by the count drop, 36 to 8 in data-lake), but a different tfsec version may differ.
  No `terraform plan` was run, so "no plan effect" is reasoned, not observed. The
  environment root was not scanned. tfsec does not evaluate for_each links, so other
  modules that use for_each may hide findings. Scope of tfsec is its built-in checks only.
