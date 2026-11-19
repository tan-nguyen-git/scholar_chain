# ScholarChain Terraform

Owner: infra-engineer (stage S14). Authoring only: no agent runs `terraform apply`
or `terraform destroy`; the human architect applies outside agent sessions
(`docs/agents.md` section 7). Nothing here has been planned against or applied to
an AWS account. Every AWS behaviour marked UNVERIFIED and every price below is
unverified until a read-only profile exists (Phase 14).

## Layout

| Path | Content | Step |
|---|---|---|
| `modules/foundation` | Account-wide budget (USD 25, alerts at 10, 15, 20), optional cost-allocation tag activation, required-tag validation | a1 |
| `modules/network` | VPC in 2 AZs, public, private-app and private-data subnets, no NAT, S3 and DynamoDB gateway endpoints, optional interface endpoints, role-chained security groups (`runtime_egress`, `loader_egress`, `app`, `batch`, `neptune`, `endpoints`) | a1, repair 1 |
| `modules/identity` | One KMS key, three secret records without values (Anthropic key, Voyage key, services query token), IAM roles (ECS execution, runtime, loader, EMR service and instance, Step Functions, Neptune bulk loader, optional deployment role) | a1 |
| `modules/data-lake` | Raw, curated, graph and RAG buckets: SSE-KMS (environment key, bucket keys), public-access block, ACLs disabled, TLS-only and KMS-only bucket policy, versioning per bucket, lifecycle rules | a2 |
| `modules/dynamodb` | Eight operational tables plus the analytics serving table: on-demand with a request-unit ceiling, KMS, TTL on `expiresAt` where the contract permits it, PITR on the audit tables, deletion protection | a2 |
| `modules/neptune` | Neptune Serverless (one writer, `db.serverless`), subnet group on the private data subnets, cluster and instance parameter groups, KMS, IAM auth, bulk-loader role association; every resource behind `enable_neptune` (default false); its own deletion-protection and final-snapshot switches | a2, repair 1 |
| `modules/vectors` | S3 Vectors bucket, the five indexes (dimension and metric as variables), encryption, tags, account-perimeter bucket policy | a2 |
| `modules/emr` | One ephemeral EMR cluster (instantiated twice: `mapreduce` on emr-7.13.0, `spark` on emr-spark-8.1.0), private app subnet, EMR-managed groups plus the a1 batch group, fixed small capacity, auto-termination, logs to `logs/emr/`; off by default | a3 |
| `modules/compute` | ECR (immutable tags, scan on push, KMS, lifecycle), ECS cluster, ONE Fargate task definition and service for the services image (public subnet, public IP, `runtime_egress` group, secrets by ARN), its log group; desired count 0 | a3 |
| `modules/workflow` | Step Functions bounded-pipeline state machine (no execution started), run-events SQS queue and dead-letter queue, state-machine log group; no EventBridge rule | a3 |
| `modules/observability` | One dashboard and the alarms (ECS, SQS dead-letter depth, DynamoDB throttles, pipeline not succeeded, EMR failed apps and busy-too-long when enabled, Neptune capacity when enabled) | a3, repair 1 |
| `environments/course` | The one bounded, ephemeral environment; `naming.tf` is the single source of resource names; `course.example.tfvars` shows the bounded defaults with placeholders only | a1, a2, a3 |
| `../../scripts/lib/plan-classify.jq` | The single definition of "stateful" and of the plan refusal rules, shared by `plan.sh`, `deploy.sh` and `cleanup.sh` | repair 1 |
| OpenSearch | Not deployed (human decision 7) | none |
| Glue Data Catalog | Not used: no job reads a Glue table; Hadoop and Spark exchange files under core contracts | none |

Pinned versions: Terraform `~> 1.17.0` (1.17.2 installed), AWS provider `= 6.73.0`,
checksums in `environments/course/.terraform.lock.hcl` (to be committed with the
phase; until then the file is untracked).

## Values supplied at plan time (never committed)

- `TF_VAR_name_suffix`: 4 to 10 lowercase letters or digits, makes bucket names globally unique without the account ID. FIXED for the life of the environment (see "Sticky names").
- `TF_VAR_budget_alert_emails`: for example `'["someone@example.org"]'`.
- `TF_VAR_allowed_account_ids`: REQUIRED by `plan.sh`, `cleanup.sh`, `deploy.sh`, `rollback.sh` and `run-bounded-pipeline.sh`; the provider refuses any other account.
- `TF_VAR_deployment_trusted_principal_arns`: REQUIRED, at least one explicit IAM user or role ARN (human decision D2; the account root is refused by validation).
- `TF_VAR_services_image_tag`: the full 40-character Git SHA of the services image. Never `latest`. `plan.sh` sets it to HEAD.
- `TF_VAR_neptune_snapshot_window_id`: required while `enable_neptune = true` (unique per load-and-query window, for example `20261115a`).
- `TF_VAR_alarm_action_arns`, `TF_VAR_emr_busy_alarm_action_arns` (optional): for example an SNS topic ARN to page on alarms.
- `TF_VAR_aws_owned_s3_read_arns_extra` (optional): AWS-owned buckets the human verified are needed for EMR bootstrap (see "Human actions before the first apply").

`environments/course/course.example.tfvars` lists these and the bounded defaults
with placeholders only (no secret, no account ID). Secret VALUES never go in a
variable file: after apply the human fills the three Secrets Manager records
(`anthropic-api-key`, `voyage-api-key`, `services-query-token`) out of band, and
only then raises `services_desired_count` (a task started before that is expected
to fail at start; UNVERIFIED ECS behaviour).

Script configuration variables use the prefix `SC_OPS_` (for example
`SC_OPS_AWS_REGION`, `SC_OPS_TF_DIR`): the core configuration loader refuses any
unknown `SCHOLARCHAIN_*` variable, so a shell that ran a script could otherwise not
start the services (repair 1, F6).

## Human actions before the first apply

1. Confirm the S3 Vectors indexing principal `indexing.s3vectors.amazonaws.com`
   (root variable `vector_kms_indexing_principal`, single source), whether
   `kms:Decrypt` alone is enough, and whether the vector bucket's
   `aws:PrincipalAccount` deny affects it, against AWS documentation (human
   decision D11; UNVERIFIED). Otherwise set `vector_sse_type = "AES256"`.
2. Before the first EMR enable: the AWS-owned bucket list in `naming.tf` was
   checked on 2026-11-18 by the orchestrator, in a browser, against
   https://docs.aws.amazon.com/emr/latest/ManagementGuide/private-subnet-iampolicy.html
   (EMR 8.x, private subnet, us-east-2, logging on). The list now holds the
   AL2023 repository, `repo.<region>.emr.amazonaws.com`, and
   `aws157-instance-data-0-prod-<region>` and `-1` (all GetObject), plus a
   separate write-only entry, `aws157-logs-prod-<region>` (`s3:Put*`), which
   feeds the S3 endpoint policy only (statement `AwsOwnedEmrLogsWrite`). Not
   added: `prod.<region>.appinfo.src`, the persistent application UI bucket
   (feature not used). Still UNVERIFIED: the ECR layer bucket
   (`prod-<region>-starport-layer-bucket`) and `<region>.elasticmapreduce` are in
   our list but NOT on that page; they were kept (ECR layers for the services
   image, EMR artifacts for the step runner), and that they are needed or
   sufficient is unverified. Also UNVERIFIED: whether the node writes the logs
   bucket with the instance role (then the role would lack an allow) or AWS
   writes it with its own credentials; no instance-role write was added. The
   bucket names are region-specific (ap-southeast-2 differs), so `region` is
   restricted to `us-east-2` in `variables.tf`. The first real EMR enable is
   still the test. Add any further missing
   bucket through `aws_owned_s3_read_arns_extra` with the source recorded
   (repair 1, N3; a missing bucket would make node bootstrap fail and bill for
   the failed cluster). The merged list feeds both the S3 gateway endpoint
   policy and the EMR instance role's read-only `s3:GetObject` statement
   (`ReadEmrRegionalArtifacts`, repair 2, A-R3), so no separate IAM edit is
   needed. Whether nodes sign these reads is UNVERIFIED.
3. Before enabling EMR: run the read-only `aws ec2 get-ebs-encryption-by-default
   --region us-east-2` (`plan.sh` prints this hint). `manage_ebs_encryption_by_default`
   defaults to false (human decision D10). If the setting is off, the human turns
   it on outside this environment, or sets the variable to true and accepts that a
   destroy turns it OFF for the whole account and Region.
4. Check the Neptune engine `1.4.5.0` and family `neptune1.4` with
   `aws neptune describe-db-engine-versions --engine neptune`, and the release
   label `emr-spark-8.1.0` with `aws emr list-release-labels`.
5. Accept or reject the residuals in "Accepted residuals" below.

## Budget

AWS Budgets only notifies. It does not stop spending, and billing data lags by
hours. The USD 25 ceiling covers AWS, Anthropic and Voyage together; the AWS budget
sees only AWS. The budget is ANNUALLY from 2026-11-01 so it behaves as a
cumulative project total. Notes (C5-10, UNVERIFIED AWS behaviour): the forecast
alert on an annual budget may fire early once standing cost is projected over the
year; AWS limits notifications per budget; when the AWS budget reaches USD 20 the
combined total with Anthropic and Voyage may already be above 25.

## State: local, backup after every apply, sticky names

State is local and git-ignored (human decision 4, confirmed by decision D5). It is
the ONLY record of the billable resources: if it is lost, the resources are
orphaned (Neptune keeps its deletion protection) and `cleanup.sh` refuses to run
(S3-7).

State backup (human decision D5): after EVERY apply, the human copies the state
file of `environments/course` to a location outside the repository (for example an
encrypted folder or a versioned private bucket), named with the date and the
applied plan's sha256, and keeps the last few copies. Agents never read or copy
state. `deploy.sh` and `cleanup.sh` print this reminder after the apply command.

Sticky names (S3-3, D5): `name_suffix` and `environment` are fixed for the life of
the environment. A different value would replace every bucket: Terraform would
first destroy the bucket sub-resources (public-access block, policy, encryption,
versioning, lifecycle) and then fail on the non-empty bucket delete, leaving the
live buckets unprotected. `plan.sh` and `cleanup.sh` compare the planned values
with the applied `names` output and refuse a mismatch; `plan.sh` also refuses any
stateful delete or replacement without an approval (next section).

Remote state (design only, not created): a separate bootstrap root creates one S3
state bucket (versioning, SSE-KMS, public-access block, TLS-only policy,
`prevent_destroy`). The S3 backend uses native locking (`use_lockfile = true`,
Terraform 1.10 or later), so no DynamoDB lock table. One key per environment.
Bucket, key, region and KMS key are passed with `-backend-config` at init, so no
account-specific value is committed. See `environments/course/backend.tf`.

## Plan refusals (scripts/plan.sh and scripts/deploy.sh)

One shared classifier, `scripts/lib/plan-classify.jq`, defines the stateful types
(S3 buckets and their sub-resources, S3 Vectors bucket, indexes and policy,
DynamoDB tables, Neptune cluster and instance, KMS key, ECR repository, secrets,
log groups, SQS queues). `plan.sh` REFUSES (no `.meta` file is written, so
`deploy.sh` cannot use the plan) when:

- a stateful resource is deleted or replaced, except
  - `module.neptune.*` with `--approve-neptune-teardown <cluster identifier>` (the
    Neptune off procedure, human decision D3), and
  - `module.vectors.*` with `--approve-vector-rebuild <vector bucket name>` (an
    index or vector-bucket rebuild deletes the vectors; human decision D4);
- a Neptune cluster would be deleted while its deletion protection is still on;
- the USD 25 budget or the account-wide EBS encryption default is deleted or
  replaced (both are in the stateful list since round 4, B-04). A CloudWatch
  alarm that is deleted without being recreated is only printed as
  `PROTECTION-REMOVED` with a note, not refused, because alarms leave with their
  feature switch (there is no approval path for the "other" category);
- `name_suffix` or `environment` differ from the applied values;
- `allowed_account_ids` is empty.

Before any of that, `plan.sh` and `cleanup.sh` refuse (exit 2) when the Terraform
root holds any `*.tfvars`, `*.tfvars.json` or `*.auto.tfvars*` file other than
`course.example.tfvars` (repair 2, A-R4). Terraform loads `terraform.tfvars` and
`*.auto.tfvars` automatically, they outrank the checked `TF_VAR_*` values, and
`.gitignore` hides them from the clean-tree check. Var files stay outside the
repository.

The SECURITY-CHANGE list also covers default security groups, routes, subnets,
VPC endpoints, ECS task definitions and services, S3 ownership controls, EMR
clusters and Neptune clusters (round 4, B-05). `COUNTS` includes `forget=<n>` for
`removed` blocks (B-12). A category token (`--approve-neptune-teardown`,
`--approve-vector-rebuild`) approves a replacement as well as a deletion of the
resources it covers (B-12, recorded).

All scripts use the repository the script itself lives in (a different current
directory is refused, B-10), pin `SC_OPS_TF_DIR` to this repository's course root
(B-03), set `AWS_PAGER=""` (B-14), and mask the account ID in SQS queue URLs
(B-02). `--plan-file`, `SC_OPS_PLAN_DIR` and `SC_OPS_TF_VAR_FILE` are made
absolute after argument parsing (B-08); `plan.sh` and `cleanup.sh` refuse an
`SC_OPS_PLAN_DIR` inside the repository other than under `target/` (A3-2; the
`.gitignore` half belongs to build-engineer). `plan.sh` refuses a non-default
workspace instead of reading its empty state as a first plan of the environment
(B-11).

`plan.sh` records an accepted approval in `<plan>.meta`, and `deploy.sh` re-runs
the same classifier with it. Whole-environment deletion goes through
`cleanup.sh` only. The `.meta` file is a local file and is not itself signed; the
plan sha256 is still checked.

## Network shape and the public-IP exposure trade-off

- No NAT gateway (a standing hourly charge plus data processing). Private subnets
  have no default route. S3 is reached through a free gateway endpoint on the
  public, app and data route tables; DynamoDB through a free gateway endpoint on
  the public and app route tables. The two GATEWAY endpoint policies admit only
  this account's resources plus a short list of AWS-owned read-only buckets (ECR
  layers, EMR and Amazon Linux repositories, EMR instance data; list checked
  against the AWS page on 2026-11-18, see "Human actions before the first
  apply" item 2) and one write-only AWS-owned bucket (EMR system logs, S3
  endpoint only). Optional INTERFACE endpoints
  (`elasticmapreduce`, and any the human adds) carry no endpoint policy, so AWS's
  default full-access policy applies to them (round 4, A3-6; recorded, not
  changed: a restrictive policy could break service-principal calls, UNVERIFIED
  offline). Their reach is limited by the security group (443 from the workload
  groups only) and by the callers' IAM policies.
- Public-IP Fargate tasks: the runtime task (`runtime_egress` group) and, when
  Phase 13 defines them, the loader and embedding tasks (`loader_egress` group,
  repair 1, N4). Neither group has an inbound rule; outbound is TCP 443 to
  anywhere and TCP 8182 to the Neptune group. The 8182 group-to-group rule stays
  inside the VPC and is within the accepted egress decision (human decision D6).
- Trade-off: each such task has a public IPv4 address. With no inbound rule
  (true of the loader and embedding groups; the services group gets an inbound
  rule only from `services_ingress_cidrs`, see the "Reachability (Phase 15
  note ...)" item under the services task), unsolicited connections are dropped by the security group, but the task can
  open HTTPS to any host, so a compromised task could send data out over 443
  (security groups cannot filter by host name). There are no VPC flow logs, so
  there is no network-level record of that egress (N9; a cost trade-off). The
  data stores are not reachable from the internet: they sit in private subnets
  with no internet route, and their groups admit only role groups. A public IPv4
  address costs about USD 0.005 per hour (UNVERIFIED). Alternatives that remove
  the public address (a NAT gateway, or an egress proxy) cost more than the course
  budget allows as a standing resource.
- Loader and embedding placement (N4): public subnet with `loader_egress`, because
  they call Voyage (internet) and S3 Vectors (no gateway endpoint). Rejected:
  private app subnets plus interface endpoints for `s3vectors`, `ecr.api`,
  `ecr.dkr`, `logs` and `secretsmanager`: about USD 0.10 per hour, about USD 73
  per month standing (UNVERIFIED), and Voyage would still need internet egress.
  No loader task definition exists yet (storage-engineer, rag-engineer, Phase 13).
- Interface endpoints with private DNS resolve for the whole VPC, public subnets
  included, so the endpoints group admits 443 from the public task groups too
  (repair 1, N1). Otherwise enabling an ECR, Logs or Secrets Manager endpoint
  would stop the public tasks from starting.
- The Neptune group allows outbound 443 to the S3 gateway prefix list only, for
  the bulk loader's S3 reads (repair 1, N2; UNVERIFIED whether the cluster
  security group filters that traffic).

## EMR placement (step a3, resolves the a1 reachability risk)

Decision: EMR runs in a PRIVATE application subnet with no public IP, and the
`elasticmapreduce` interface endpoint exists while `enable_emr_mapreduce` or
`enable_emr_spark` is true.

- Endpoint lifetime (repair 1, C5-1): the endpoint follows the ENABLE VARIABLE,
  not the cluster. After a cluster idles out and terminates itself, the endpoint
  keeps billing (about USD 0.02 per hour, USD 0.48 per day, about USD 14.6 per
  month, UNVERIFIED) until the human sets both enable variables to false and
  applies. `run-bounded-pipeline.sh` prints this reminder on every exit after
  it has found the cluster enabled (success, failure, timeout, script error; not
  on a signal, since it has no INT or TERM trap).
- Why private: the nodes need S3 (jars, input, output, logs) and DynamoDB
  (provenance tables), both on free gateway endpoints, plus the EMR control plane.
  Nothing on the nodes is reachable from the internet, and the endpoint group
  admits only the workload groups.
- Rejected: EMR in a public subnet. Every node would need a public IP (about
  USD 0.005 per address-hour, UNVERIFIED), EMR's managed groups in a public
  subnet admit EMR service traffic from outside the VPC, and the public subnets
  are not tagged for `AmazonEMRServicePolicy_v2`.
- `sts` is not in the default list: nodes get credentials from the instance
  profile through instance metadata. If a run shows an STS call failing, add
  `"sts"` to `emr_interface_endpoint_services` (UNVERIFIED offline).
- Security groups: three EMR-managed groups per cluster (primary, core,
  service access), created empty and tagged for the managed policy; EMR adds
  its own rules at start. The a1 `batch` group is attached to every node as an
  additional group. Security groups are additive, so if EMR adds an
  allow-all egress to its managed groups (UNVERIFIED), `batch` restricts nothing
  inside the VPC (N6); there is still no internet route.
- Two clusters, because the build pins two runtimes: the hadoop job jar on
  `emr-7.13.0` (Hadoop 3.4.2) and the spark job jar on `emr-spark-8.1.0`
  (Spark 4.1.1, Scala 2.13). One cluster cannot carry two release labels.
- Note 2026-11-19 (first EMR creation attempt, human's apply of the Stage 0
  smoke plan): the apply created the S3 endpoint policy update, the EMR
  instance role policy update, the elasticmapreduce interface endpoint and the
  three EMR security groups, then failed on `module.emr["spark"].aws_emr_cluster.this[0]`
  with `RunJobFlow ... ValidationException: Specified application: Hadoop is
  invalid.` The spark cluster passed `["Hadoop", "Spark"]` for
  `emr-spark-8.1.0`. Change: the spark applications are now the root variable
  `emr_spark_applications`, default `["Spark"]` ("Spark" is the accepted name,
  confirmed by `aws emr describe-release-label` (observed 2026-11-19, human: the
  release lists AmazonCloudWatchAgent, JupyterEnterpriseGateway, Livy, Spark;
  Hadoop is not listed); cluster creation itself is still unproven past request
  validation; `aws emr list-clusters --active` returned 0 clusters). The
  mapreduce cluster (`["Hadoop"]`, `emr-7.13.0`) is unchanged and has not been
  created yet. Observation: RunJobFlow reached EMR request validation, so the
  Organizations policy did not block EMR at that point (inference, not proof).
- Note 2026-11-19 (third attempt, after the VPC tag fix): EMR passed the
  `emr-service` endpoint step, then cluster `j-050855112D883IXN38LU` went
  TERMINATED_WITH_ERRORS in about 50 seconds with `VALIDATION_ERROR: Service
  role ... has insufficient EC2 permissions`. CloudTrail (read by the human;
  ordering unknown) showed `ec2:DescribePrefixLists` denied for the service
  role, which AmazonEMRServicePolicy_v2 (v6) does not include. Change: one
  inline read-only statement `ec2:DescribePrefixLists` on `*` (no resource-level
  support) in `modules/identity/roles_emr.tf`. That this denial causes the
  error is inferred, not proven. Open observation: `ListProfileAssociations`
  AccessDenied (probably route53profiles, not EC2) was also recorded. It is not
  shown to be fatal and NO Route 53 permission was added. It is the first
  suspect if the next attempt still reports insufficient permissions.
- Note 2026-11-19 (ROOT CAUSE, observed then reasoned): the clusters ended
  `VALIDATION_ERROR: Service role ... has insufficient EC2 permissions`
  because `aws_emr_cluster` lacked the user tag
  `for-use-with-amazon-emr-managed-policies = true`. The AWS documentation
  (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-iam-policies.html,
  read by the orchestrator 2026-11-19) says that with the v2 managed policies
  (AmazonEMRServicePolicy_v2, attached to our service role) the cluster must
  be provisioned with that tag, which EMR propagates to ENIs, instances,
  volumes and launch templates; subnets and any supplied security groups must
  be tagged (they are), and the VPC too when EMR creates default groups (it is
  tagged). Evidence: a CLI cluster with our service role, instance profile,
  private app subnet and `--tags for-use-with-amazon-emr-managed-policies=true`
  passed validation and reached STARTING (`j-0135296327WSDCGARG71`, "Provisioning
  Amazon EC2 capacity"; the final outcome of that test was still pending when
  written). Change: `modules/emr/main.tf` merges the existing local
  `emr_managed_tag` into the cluster `tags`. The resource is shared, so the
  tag covers the mapreduce and the spark cluster. The earlier hypotheses
  (Organizations policy, IAM timing, `DescribePrefixLists`,
  `ListProfileAssociations`) were not the cause. The two read-only inline
  policies added for them (describe-prefix-lists, list-profile-associations)
  were added on a wrong diagnosis; they are harmless and may be removed in a
  later cleanup (not removed now).
  Update 2026-11-19: in the second attempt it was the only denied call, so
  `route53profiles:ListProfileAssociations` (read-only, on `*`) is now granted
  by a second inline policy in `modules/identity/roles_emr.tf`. Cause still
  inferred, not proven; the next CloudTrail lookup decides.
- Note 2026-11-19 (EGRESS RULES, observed then reasoned): with the cluster tag
  in place the cluster launched the primary instance and then terminated with
  `VALIDATION_ERROR: The security group sg-... for the master instance i-...
  does not have any egress rule` (reported after about 32 minutes). Cause:
  Terraform's `aws_security_group` removes the default allow-all egress rule
  when none is declared (the plan showed `egress = []`), and for custom managed
  groups EMR adds the standard inbound rules but not the outbound rules
  (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-man-sec-groups.html,
  read by the orchestrator in a browser 2026-11-19; I did not fetch it). Change
  (`modules/emr/main.tf`, new variable `vpc_cidr_block`): separate
  `aws_vpc_security_group_egress_rule` resources, no inline egress. Primary and
  core: all protocols to the VPC CIDR, TCP 443 to the service-access group;
  primary also TCP 9443 to the service-access group (documented minimum for
  5.30 to 7.x); service-access: all protocols to the VPC CIDR. The 443 and 9443
  rules are redundant with the CIDR rule and kept so the documented minimum is
  explicit. No rule opens 0.0.0.0/0. S3 and DynamoDB gateway traffic is not
  duplicated: the shared `batch` group, attached to every node, already allows
  443 to both prefix lists and to the interface endpoint group. The cluster
  `depends_on` the rules. Accepted residuals: all-protocol egress inside the
  VPC is wider than the documented minimum (it is what Spark needs between
  nodes, and the default groups allow more); the service-access group is on
  EMR's own service endpoint for 8.x releases and that endpoint needs inbound
  443 from the VPC CIDR, which EMR adds itself (observed in earlier runs). Our
  own `elasticmapreduce` interface endpoint duplicates EMR's; recommendation
  only, not changed here. Not yet applied; the effect is unproven until a
  cluster starts.
- Capacity: 1 primary + 1 core `m5.xlarge` by default
  (`emr_core_instance_count`, hard maximum 4 core nodes by validation),
  on-demand, no task group. Managed scaling applies to the spark cluster only
  (min 1, max 3 core nodes by default); the mapreduce cluster is fixed. A
  1 -> 3 -> 1 scaling cycle is an expectation, not an observed result, and
  needs the Spark job to request more than one core node's capacity.
- Managed scaling policy (2026-11-19): the first Terraform-created cluster
  (`j-0492987LTCEYPBGM3ZZ`, emr-spark-8.1.0, 1 primary +
  1 core, private subnet) was created in 4m16s and reached the ready state.
  Then `aws_emr_managed_scaling_policy.this[0]` failed with `ValidationException:
  Invalid configuration for managed scaling. The specified max capacity must be
  greater than min capacity.` (min = max = 1). Change: the policy is created only
  when the cluster is enabled AND max is strictly greater than min; min equal to
  max now means no policy and the cluster stays at `emr_core_instance_count`.
  The precondition (starting count within min..max) stays on the policy. How to
  run a window:
  - FIXED window: `TF_VAR_emr_managed_scaling_min=1 TF_VAR_emr_managed_scaling_max=1`
    (no policy; 1 primary + 1 core).
  - SCALED window: min 1, max 3 (the defaults); the policy is created and the
    core group may grow to 3.
  In a FIXED window with `emr_core_instance_count` other than min, the starting
  count is simply the fixed size; keep min = max = the intended count.
- No Spot: neither runtime resumes a failed stage or step, so a reclaimed node
  fails the run and costs a rerun.
- Hadoop entry point (F4, open for hadoop-engineer): the state machine runs
  `scholarchain.hadoop.runtime.JobMain`, which uses the MapReduce LOCAL runner;
  as built a stage runs in one JVM on the primary node, not on the core nodes,
  and its overwrite guard checks local paths only, so it does not see an
  existing `s3://` output directory.
- Lifetime bounds (repair 1, C5-3): auto-termination (1800 s) fires only when a
  cluster is IDLE. A hung step keeps it busy. The step timeout (2 h) and the
  execution timeout (4 h) belong to Step Functions; whether they cancel the
  running EMR step is UNVERIFIED. Independent bound: the
  `emr-<runtime>-busy-too-long` alarm fires when the cluster has not been idle for
  `emr_max_busy_hours` (default 5) hours. It only NOTIFIES (CloudWatch cannot
  terminate an EMR cluster), through `alarm_action_arns` plus
  `emr_busy_alarm_action_arns`; with no action it only shows in the console. The
  human then sets the enable variable to false and applies. UNVERIFIED
  dependency (repair 2, B-N3): the alarm uses EMR's `IsIdle` metric. As built,
  JobMain runs the MapReduce local runner (F4), so a Hadoop step runs no YARN
  application; if EMR reports `IsIdle = 1` during such a step, the alarm may
  never fire for a hung Hadoop step (and auto-termination might even end the
  cluster mid-step). This bound depends on hadoop-engineer F4 or on checking the
  `IsIdle` semantics.
- Procedure (C5-6): enable `mapreduce`, run the hadoop phase, then in ONE apply
  set `enable_emr_mapreduce = false` and `enable_emr_spark = true`, run the spark
  phase, then set `enable_emr_spark = false` and apply. Any apply that leaves an
  enable variable true recreates an idled-out cluster (about USD 0.4 or more each
  time, UNVERIFIED).
- Encryption at rest: S3 output and logs use the bucket's SSE-KMS default. Node
  EBS volumes are encrypted only if the account's EBS encryption by default is on
  (see "Human actions before the first apply", item 3). No EMR security
  configuration (local-disk encryption with the environment key would need a
  `kms` interface endpoint and more grants for scratch data). In-transit
  encryption between nodes is not configured (needs certificates); traffic stays
  inside the private subnet.
- Bootstrap and configuration: none. The jars carry their dependencies, every
  input is a step argument, no secret reaches a node.

## Runtime compute (step a3)

- ECR repository `scholarchain-course-services`: `IMMUTABLE` tags (a Git SHA
  tag can never move), scan on push, SSE-KMS with the environment key,
  lifecycle keeps the newest 10 images and expires untagged ones after 1 day,
  `force_delete` only in `cleanup_mode`.
- ECS cluster with on-demand `FARGATE` only (no `FARGATE_SPOT`: jobs are held in
  memory), Container Insights off (custom-metric cost).
- ONE task definition and service, `scholarchain-course-services`: 0.5 vCPU
  (chosen for JVM headroom, an assumption, not a measurement; 256 CPU also pairs
  with 1024 MiB, UNVERIFIED, and is cheaper), 1024 MiB (the compute module
  validates the Fargate CPU and memory pair, round 4, C-2), ARM64, public subnet, public IP, the a1 `runtime_egress` group (no
  inbound; outbound 443 and Neptune), desired count 0, deployment circuit
  breaker with rollback, at most 100% of the desired count during a deployment
  (P8-15), no ECS Exec.
- Consolidation justification: the repository has one deployable service
  module, which composes query, graph retrieval, vector retrieval, ranking,
  synthesis, verification and job workers in one process
  (`docs/services.md` sections 5 and 14). Seven services would be seven copies
  of one jar. The service's own desired count is its independent scaling
  control; batch work scales on EMR.
- Secrets by ARN through the execution role: `SC_API_QUERY_TOKEN` (the services
  bearer token, `docs/services.md` section 7), and `ANTHROPIC_API_KEY`,
  `VOYAGE_API_KEY` (the names equal the services constants
  `ServiceSettings.AnthropicKeyEnv` and `VoyageKeyEnv`, `ServiceSettings.scala`
  lines 202-203, Phase 13 step a1; nothing reads them yet, because `Main` wires
  the local rule model, not a provider client). No value is in Terraform, the
  plan or the ECS API.
- Plain environment: the infrastructure-derived core configuration keys
  (`SCHOLARCHAIN_STORAGE_*`, `SCHOLARCHAIN_DYNAMODB_*`, `SCHOLARCHAIN_S3_VECTORS_*`,
  application keys, and the Neptune endpoint and port when enabled). The other
  core keys come from the configuration file of the Phase 13 composition.
  As built, the services `Main` wires only in-memory backends (a local object
  store, a local DynamoDB client and a local rule model; `Main.scala` 125-134),
  so these S3, DynamoDB, vector and Neptune variables are set on the task but
  not consumed until Phase 13 (round 4, C-11; `docs/infrastructure.md` also
  says so).
- **Reachability (Phase 15 note, 2026-11-18; this replaces the earlier
  "NOT REACHABLE AS BUILT").** Configuration: the task is reachable only from
  operator /32 addresses in `services_ingress_cidrs` (default empty; at most 3
  entries; `0.0.0.0/32` and `0.0.0.0/0` are refused), only while
  `services_desired_count` is above 0. There is no load balancer or target
  group, the traffic is plain HTTP, and every route except `/healthz` and
  `/readyz` needs the bearer token. The plan guard refuses
  `services_desired_count > 0` with no ingress CIDR unless
  `services_ack_unreachable` is true. The `compute.reachable` output now
  computes this from those two variables; it states configuration, not task
  health. Observed in the 2026-11-18 run: the service answered from one
  operator /32 with `services_ingress_cidrs` set and a desired count of 1.
  History (Phase 13): before ingress existed, nothing was reachable. Since
  Phase 13 step a1, `Main` can bind a literal non-loopback
  address with `--bind-host <address> --allow-non-loopback-bind`. That opt-in
  serves plain HTTP, and the bearer token is NOT the only gate to reason
  about: `/healthz` and `/readyz` need no token, and repeated `/readyz` calls
  can open a downstream circuit breaker (`docs/services.md` 17.1 item 4);
  every other route needs a bearer token (`Main.NonLoopbackWarning`, which the service prints on
  such a bind, and `docs/services.md` section 4.4). `docs/services.md` 17.1
  item 1 still asks for a fronting load balancer or Pekko HTTP 1.4.x before
  any exposure.
  `Main` still needs `--export-dir` (a local directory) and `--spark-run`, the
  image carries no export, and `services_container_command` is empty, so a
  started task exits 2. The HTTP smoke checks run against a LOCAL container
  only (`scripts/smoke-test.sh --local`).
- Internal discovery: none. One service has no peers; Cloud Map would add a
  private hosted zone for nothing.
- Deployment (repair 1, S6-01): Terraform registers every task-definition
  revision (image tag = the planned Git SHA). After the human's apply,
  `deploy.sh --stage release` builds and pushes the image and points the service
  at exactly the Terraform-managed revision (output `compute.task_definition_arn`,
  an ARN only); it registers nothing itself, so Terraform-side changes to the
  environment, secrets, size and roles reach the service. `ignore_changes =
  [task_definition]` stays so an apply does not switch the service before the
  image is pushed, and so a rollback is not undone. `rollback.sh` rolls back the
  IMAGE only (it copies the current revision with the previous image).
- Deployment role (IAM-3): OPTIONAL. The scripts run under the AWS profile the
  human names; nothing makes them assume the deployment role. If the human points
  the profile at it, note that `rollback.sh` registers a revision with tags;
  since round 4 (A3-3) the role holds `ecs:TagResource` on revisions of the
  services family, only with `ecs:CreateAction = RegisterTaskDefinition`
  (whether ECS needs it is UNVERIFIED offline), and since Phase 13 (F10)
  `ecs:ListTagsForResource` on the same family, for the `describe-task-definition
  --include TAGS` read in `rollback.sh` step 6 (that the read needs it is
  UNVERIFIED AWS behaviour), and that `terraform output` needs state access the
  role does not have.

## Workflow and messaging (step a3)

- One STANDARD state machine `scholarchain-course-bounded-pipeline`, a1
  `states` role, no execution started. States: input check (needs `runId` and
  `hadoopStages` or `spark`), at most 12 Hadoop stages run one at a time as
  `addStep.sync` on the mapreduce cluster (`JobMain` main class, arguments from
  the input), then the Spark step (`command-runner.jar`, `spark-submit`
  arguments from the input) on the spark cluster, then one outcome record to
  the run-events queue. Every step times out after 2 hours, the execution after
  4 hours. Logs at level ERROR without execution data.
- Outcome records (repair 1, P8-04): success, a caught step failure (including a
  step timeout) and a refused input are recorded in the queue. An execution that
  reaches the 4-hour execution timeout ends TIMED_OUT and writes NO record (the
  execution-level timeout is not caught; UNVERIFIED AWS semantics); neither does
  an aborted execution or a failed SendMessage. The `pipeline-not-succeeded`
  alarm sums failed, timed-out and aborted executions.
- The `states` role (repair 1, IAM-2) holds only what the state machine uses:
  DescribeCluster, AddJobFlowSteps, DescribeStep and CancelSteps on clusters
  tagged with this environment, `sqs:SendMessage` on the run-events queue, the
  one managed rule of the `addStep.sync` integration, and the vended log-delivery
  actions. RunJobFlow, AddTags, TerminateJobFlows, PassRole on the EMR and loader
  roles and the ECS task actions are removed (AddTags on `*` let it re-tag any
  cluster into the tag boundary).
- Entity resolution is not a state: `sbt packageJobs` packages only the hadoop
  and spark jars, and `ResolveMain` has no cluster launch
  (`docs/entity-resolution.md` line 290). The Spark step reads the assignment
  file by argument.
- SQS: `scholarchain-course-run-events` plus `-run-events-dlq` (3 receives,
  14-day retention, SSE-SQS). The state machine is the producer; the step a4
  run script or the human reads the record. No query-job queue: jobs run
  in-process with their state in DynamoDB (`docs/services.md` section 9), and
  no code consumes a queue.
- EventBridge: no rule. Only the AWS-managed rule of the Step Functions
  `.sync` integration exists.

## Observability (step a3)

- Log groups, all under `/scholarchain/course/` (the a1 key policy condition),
  SSE-KMS with the environment key, retention 30 days:
  `/scholarchain/course/ecs/services`, `/scholarchain/course/states/bounded-pipeline`.
  EMR logs go to S3 (`logs/emr/<runtime>/`, expire after 30 days).
- Alarms (no actions by default; `alarm_action_arns` adds them; missing data
  is not breaching): ECS CPU above 85% and memory above 90% for 15 minutes;
  any message in the run-events dead-letter queue; DynamoDB read and write
  throttle events summed over all nine tables; any failed, timed-out or aborted
  pipeline execution; failed YARN apps and busy-too-long per enabled EMR
  cluster; Neptune at its maximum NCU for 15 minutes when enabled.
- Dashboard `scholarchain-course`: ECS, pipeline executions, DynamoDB
  throttles, dead-letter depth, EMR and Neptune when enabled.
- Custom metrics (API latency, LLM usage, S3 Vectors client, errors): the
  namespace is `ScholarChain`, equal to the a1 `cloudwatch:namespace`
  condition (one value in `naming.tf` feeds both). No code publishes there yet
  (the services expose Prometheus text at `/metrics`); the dashboard says so in
  a text widget. A metric contract is Phase 13 work.

## Cost table (repair 1; every price UNVERIFIED, us-east-2 list prices as remembered)

The USD 25 ceiling is cumulative for the whole project and covers AWS,
Anthropic and Voyage. Only AWS is below. Every figure is an ESTIMATE.

| Item | Default capacity | Reason | Price basis (UNVERIFIED) | Cost |
|---|---|---|---|---|
| KMS key | 1 key, yearly rotation | one key for every store | USD 1 per key-month | USD 1.00 / month |
| KMS requests | S3 (bucket keys), DynamoDB, S3 Vectors, Secrets Manager, Logs | encryption at rest | USD 0.03 per 10,000 requests | cents; included in the S3/KMS run row below |
| Secrets Manager | 3 records | two API keys, one services token | USD 0.40 per secret-month | USD 1.20 / month |
| CloudWatch alarms | 24 alarm metrics (ECS 2, DLQ 1, pipeline 3, DynamoDB 2 x 9) | throttles on every table, executions not succeeded | USD 0.10 per alarm metric-month (free tier of 10 not counted) | USD 2.40 / month |
| CloudWatch dashboard | 1 | one view | first 3 dashboards free | USD 0 |
| Logs | 30-day retention, a few MB | evidence window | USD 0.50 per GB ingested | under USD 0.10 |
| S3 data lake | a bounded subset, about 5 GB | raw, curated, graph, rag | USD 0.023 per GB-month | about USD 0.12 / month |
| ECR | at most 10 images of about 0.3 GB | rollback targets | USD 0.10 per GB-month | at most USD 0.30 / month |
| DynamoDB storage, PITR | small; PITR on 3 tables | audit tables only | 25 GB free; USD 0.20 per GB-month PITR | about USD 0 |
| VPC, subnets, IGW, gateway endpoints, security groups, budget, SQS, Step Functions | free tiers | | free or within free tier | USD 0 |
| **Standing total** | | | | **about USD 5.1 / month; about USD 3.1 from 2026-11-12 to 2026-11-30 (18 days); it continues into December if the environment is kept for grading** |
| EMR mapreduce cluster | 1 + 2 `m5.xlarge`, 64 GiB gp3 per core | bounded 100,000-work run | USD 0.192 EC2 + 0.048 EMR per node-hour, gp3 and root EBS USD 0.08 per GB-month | about USD 0.745 / hour, only while it exists |
| EMR spark cluster | same | same | same | about USD 0.745 / hour, only while it exists |
| EMR interface endpoint | 1 service x 2 AZs | private nodes, no NAT | USD 0.01 per AZ-hour | USD 0.02 / hour while EITHER EMR enable variable is true, also after the clusters idled out |
| Neptune Serverless | 1 to 2.5 NCU, off by default | load-and-query window | about USD 0.16 per NCU-hour | USD 0.16 to 0.40 / hour while enabled; it does NOT stop by itself |
| Neptune storage and I/O | graph of the bounded subset, well under 10 GB | while enabled | about USD 0.10 per GB-month, I/O per million requests | cents (ASSUMED) |
| Neptune final snapshot | one per window, graph-sized | taken when Neptune is turned off (default) | about USD 0.02 per GB-month | cents per month until the human deletes it |
| Fargate services task | 0.5 vCPU, 1 GiB, ARM64, desired 0 | reachable only from `services_ingress_cidrs` /32 entries when count > 0 (Phase 15 note) | about USD 0.032 per vCPU-hour, 0.0036 per GB-hour, public IPv4 0.005 per hour | USD 0.025 / hour per running task |
| S3 Vectors | up to 10,000 vectors x 256 dimensions x 4 B, about 10 MB; a few hundred queries | approved scale | storage, PUT and query charges | under USD 0.10 per run (ASSUMED) |
| DynamoDB requests | on-demand, ceiling 100 RU and 100 WU per second per table | bounded runaway | about USD 0.625 per million writes, 0.125 per million reads | runaway at both ceilings: about USD 0.27 / hour per table, about USD 2.43 / hour for all nine |

### Worst case of one bounded run, per cluster and per execution (ESTIMATE)

Bounds taken from the code (EMR rows only; the Neptune and Fargate hours in the
table are ASSUMED, chosen windows, not code bounds: nothing stops Neptune or the
smoke task, and a Neptune window left for 24 h at maximum capacity costs about
USD 9.6 instead of 1.65, UNVERIFIED prices): the hadoop execution is capped at 4 h by its
execution timeout (up to 12 stages of at most 2 h each); the spark execution is
one step capped at 2 h by the step timeout; each cluster idles 0.5 h before it
terminates itself; cluster provisioning about 0.25 h (ASSUMED). These bounds hold
only if a Step Functions timeout cancels the running EMR step (UNVERIFIED; see
the last paragraph).

| Part | Hours | Cost (UNVERIFIED prices) |
|---|---|---|
| mapreduce cluster: 0.25 h start + hadoop execution at its 4 h timeout + 0.5 h idle | 4.75 | USD 3.54 |
| spark cluster: 0.25 h start + spark step at its 2 h timeout + 0.5 h idle | 2.75 | USD 2.05 |
| EMR interface endpoint while an enable variable is true (both windows, disabled promptly) | 7.5 | USD 0.15 |
| Neptune at its maximum for a 4 h load-and-query window (ASSUMED window), plus a month of its final snapshot | 4 | USD 1.65 |
| Fargate smoke task (ASSUMED 4 h window) | 4 | USD 0.10 |
| DynamoDB loads, about 2 million writes and 2 million reads | | USD 1.50 |
| S3 requests (about 100,000 PUT and 100,000 GET) and KMS requests | | USD 0.85 |
| S3 Vectors storage, PUT and queries | | USD 0.10 |
| Standing cost 2026-11-12 to 2026-11-30 | | USD 3.10 |
| **Total AWS worst case (estimate)** | | **about USD 13.0** |

That leaves about USD 12.0 of the USD 25 ceiling for a rerun and for the
Anthropic and Voyage charges, which the AWS budget does not see. (The step a3
table said about USD 10.3; it capped the mapreduce cluster at 2 h of steps,
which the 4-hour execution bound does not support, and left out start-up time,
the extra alarm metrics and the later start date.)

Largest risks, none of which shows in the all-off standing cost:
- A hung EMR step that a Step Functions timeout does not cancel (UNVERIFIED):
  the cluster never idles and bills about USD 0.75 per hour, about USD 18 per
  day, until a human acts; the busy-too-long alarm notifies after 5 hours.
- An EMR enable variable left true after the cluster idled out: the interface
  endpoint bills about USD 0.48 per day, and the next apply recreates the cluster.
- A Neptune cluster left enabled: about USD 3.84 per day at the minimum; it never
  stops by itself. Use the Neptune off procedure.
- A DynamoDB loop at the on-demand ceilings: about USD 0.27 per hour per table,
  about USD 2.43 per hour if all nine tables run at both ceilings. The throttle
  alarms do not fire just under the ceiling, and Budgets data lags by hours.

## Data stores (step a2)

### Buckets and prefixes

Four buckets, one per core key (`storage.rawBucket`, `curatedBucket`,
`graphBucket`, `ragBucket`), named `scholarchain-course-<role>-<name_suffix>`.
Artifacts, logs and reports are prefixes of the curated bucket, not separate
buckets: the storage adapters already write `reports/v1/...` and `logs/v1/...`
there (`docs/storage.md` section 3.1) and the core configuration has no other
bucket key. EMR jars go under `artifacts/<git sha>/` (with `gitsha` and `sha256`
object metadata, written by `run-bounded-pipeline.sh`), EMR logs under
`logs/emr/` (step a3). The EMR instance role is explicitly denied writes and
deletes under `artifacts/*` and `logs/v1/*` (round 4, A3-1, security change), so
code that runs on the cluster cannot replace the jar it runs or the retained
evidence.

| Bucket | Versioning | Extra lifecycle (all buckets: abort multipart after 1 day, noncurrent versions after 7 days, expired delete markers) |
|---|---|---|
| raw | Enabled (source of truth) | no current-version expiration (a raw snapshot never expires), but an overwritten or deleted snapshot is recoverable only for the 7-day noncurrent-version window like every bucket (round 4, C-6) |
| curated | Enabled | `scratch/`, `analytics/v1/_state/` and `runs/analytics/v1/_state/` expire after 3 days (Spark checkpoints, Phase 11 finding B7); `logs/emr/` after 30 days. Application logs and rejected-record files under `logs/v1/` never expire (repair 1, F10: they are evidence; deleting them is a human decision) |
| graph | Enabled | none |
| rag | Enabled | none (semantic context, embedding texts and query audit objects are evidence) |

Bucket policy: TLS only; a PutObject that names an algorithm other than
`aws:kms`, another key, or `aws:kms` with NO key id is denied (repair 1, P4-F2).
Clients send no encryption header (the bucket default applies) or the
environment key's full ARN; an alias or bare key id is also denied (fails closed).

Spark checkpoints: pass `checkpoint=s3://<curated bucket>/scratch/spark-checkpoint/run=<id>`
to `AnalyticsMain`, or use the curated bucket root or `s3://<curated>/runs` as the
output root so the default `<out>/analytics/v1/_state/...` path falls under a
rule. S3 lifecycle filters match literal prefixes only.

Workload S3 write grants (repair 1, F1 and F2, prefixes read from the code): the
runtime role writes `query-audit/v1/`, `query-answer/v1/` and
`query-resolutions/v1/` in the rag bucket; the loader role writes `curated/v1/`
and `reports/v1/load/` (curated), `graph/v1/opencypher/` and
`graph/v1/vector-index/` (graph), and `semantic-context/v1/`, `embedding-text/`
and `embedding-identity/v1/` (rag; the last two ASSUMED in the rag bucket, the
callers are not wired yet). File and line evidence is in
`modules/identity/roles_ecs.tf`.

### DynamoDB

| Role | Keys | TTL on `expiresAt` | PITR |
|---|---|---|---|
| run_ledger | `pk`, `sk` | never (audit) | on |
| entity_link_cache | `pk`, `sk` | enabled (permitted) | off |
| query_session | `pk` | enabled (permitted) | off |
| evidence_bundle | `pk` | never (audit) | on |
| artifact_registry | `pk`, `sk` | never (audit) | on |
| query_job | `pk` | enabled (permitted) | off |
| idempotency | `pk` | enabled (REQUIRED) | off |
| evidence_index | `pk`, `sk` | enabled (permitted) | off |
| analytics | `recordKey`, `windowId` | never | off (reloaded from curated outputs) |

All on-demand, capped at 100 read and 100 write request units per second per
table (repair 1, C5-4; was 1000): about 17 minutes per table for 10^5 items of at
most 1 KB (ASSUMED item size). A TTL enabled on a table where it is only
permitted is harmless: an item without `expiresAt` never expires.

Analytics table name (human decision D8): `scholarchain-course-analytics`, with
the override `analytics_table_name` (validated against the core table grammar,
no 12-digit token, no `amazonaws`). The Spark `LoadNames.dynamoTable` placeholder
is `scholarchain-analytics` and the loader refuses a manifest naming another
table: OPEN for spark-engineer, who must make the name settable (F8). Likewise
the Spark `LoadNames.bucket` placeholder `scholarchain-curated` can never equal a
Terraform bucket name, so a cloud curated load of a Spark export is refused until
spark-engineer makes it settable (F3, a blocker for the bounded run).

### Neptune

Off by default (`enable_neptune = false`). When on: Serverless 1 to 2.5 NCU
(about USD 0.16 per hour idle, about USD 0.40 per hour at the maximum,
UNVERIFIED prices), one writer, 1-day backups, IAM authentication, KMS,
private data subnets, `apply_immediately = true`, automatic minor upgrades OFF
(so a plan never tries to downgrade a version AWS upgraded; S3-6). Engine
`1.4.5.0` and family `neptune1.4` are UNVERIFIED. Turning it on also adds the
runtime read-only and loader `neptune-db` statements, scoped to the cluster
resource ID. Enabling it needs `neptune_snapshot_window_id`.

Neptune off procedure (repair 1, human decision D3; both applies by the human
outside agent sessions):

1. Plan with `TF_VAR_neptune_deletion_protection=false`, and, ONLY if no final
   snapshot is wanted, `TF_VAR_neptune_skip_final_snapshot=true` in the SAME
   step (everything else unchanged), using `scripts/plan.sh`; the plan shows an
   in-place update of the cluster only. Review and apply. The snapshot switch
   must be applied here: when step 2 removes the cluster, the delete uses the
   `skip_final_snapshot` and `final_snapshot_identifier` values stored in state
   by this apply, so setting the switch only in step 2 has no effect
   (UNVERIFIED Terraform semantics, repair 2, N-C5).
2. Plan with `TF_VAR_enable_neptune=false` (keep the step 1 values) using
   `scripts/plan.sh --approve-neptune-teardown scholarchain-course-graph`. `plan.sh`
   refuses this plan if deletion protection is still on, or if it deletes any
   other stateful resource. Review and apply. Neptune takes a final snapshot
   `scholarchain-course-graph-final-<window id>` unless step 1 applied
   `neptune_skip_final_snapshot = true`. Set `TF_VAR_neptune_deletion_protection`
   back to true (and the snapshot switch back to false) for the next window.

The snapshot is billed storage and is encrypted with the environment key;
deleting it is a separate human data-destruction decision. `cleanup_mode` still
lifts Neptune's protection and skips the snapshot for a full cleanup.

### S3 Vectors

One vector bucket, five indexes (`researcher-profile-v1`,
`collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`,
`topic-institution-summary-v1`), float32, cosine, dimension 256 by default.
The adapter's `ensureIndexes` reports the indexes UNCHANGED only if the data
type, metric, non-filterable keys AND the dimension match (P8-06): the default
256 matches Voyage `voyage-4-lite`; a 1024 specification (Phase 7 manifest,
`local-hash`) is reported as a mismatch.

Baseline model (human decision D9, ASSUMPTION stated here): the Voyage label is
the baseline embedding model, so its vectors go to this base vector bucket. A
non-baseline label writes to `<base>-<model slug>` (`docs/embeddings.md`
section 5), which is neither created nor granted. Open for rag-engineer and
storage-engineer to decide and record (F7).

Deletion safeguard (repair 1, S3-2, human decision D4): the five indexes are
Terraform resources, so ANY destroy or replacement of the vector bucket (a plain
destroy, a changed `name_suffix`, `vector_sse_type`, or KMS key) deletes the
indexes and their vectors first; `force_destroy = false` does not prevent it.
Changing `vector_dimension` replaces all five indexes. The guard is procedural:
`plan.sh` refuses any index or vector-bucket delete or replacement unless the
human passes `--approve-vector-rebuild <vector bucket name>`, and `deploy.sh`
accepts it only with that approval recorded. Rebuilding means regenerating the
Voyage embeddings, which costs money.

The KMS key policy allows the indexing principal (root variable
`vector_kms_indexing_principal`, UNVERIFIED, human decision D11) to decrypt for
this vector bucket only; with `vector_sse_type = "AES256"` the statement is
dropped.

### Cleanup mode

`cleanup_mode` (default false) removes the Terraform deletion safeguards:
bucket and vector-bucket `force_destroy`, DynamoDB and Neptune deletion
protection, the Neptune final snapshot, and the ECR repository `force_delete`.
Cleanup is two human steps outside agent sessions:

1. `scripts/cleanup.sh --step 1 ...` plans with `cleanup_mode=true`. The plan may
   only UPDATE the S3 buckets, the vector bucket, the DynamoDB tables, the
   Neptune cluster and the ECR repository; any other update, any creation and any
   deletion is refused (repair 1, S3-8). The human applies it.
2. `scripts/cleanup.sh --step 2 ...` plans the destroy and lists every resource it
   deletes. The human applies it.

Notes:
- The KMS key is deleted only after the resources that reference it in this
  configuration; anything outside state that is encrypted with it (Neptune final
  snapshots of earlier windows, DynamoDB PITR system backups that AWS may keep for
  up to 35 days, ASSUMED; S3-11) becomes unreadable when the key deletion
  completes after the 7-day window.
- Secrets (S3-4, ASSUMED AWS behaviour): the three secret records enter a 7-day
  recovery window. A new apply of `course` inside that window fails on
  CreateSecret. Either wait, or the human restores each record
  (`aws secretsmanager restore-secret`) and imports it (`terraform import`) before
  the apply.
- Task-definition revisions registered by `rollback.sh` are not in state and stay
  registered (S6-11; no cost ASSUMED).
- Back up the state after each apply (see "State").

## Persistent variant (documented, not created)

A persistent environment would be a second root `environments/persistent` using
MODULE COPIES (S3-10: `prevent_destroy` must be a literal inside each resource's
lifecycle block, so a separate root cannot add it to resources in the shared
modules) with these differences: `Lifecycle = "persistent"` tag;
`kms_deletion_window_days = 30`; `secret_recovery_window_days = 30`;
`prevent_destroy = true` on the KMS key, secrets and every data store; deletion
protection on Neptune and DynamoDB; point-in-time recovery and versioning on;
remote state required before the first apply.
Step a2 additions for that variant: no `cleanup_mode` variable (protection is
literal); `prevent_destroy = true` on every bucket, table, the Neptune cluster,
the vector bucket and the five indexes; PITR on every table; Neptune backups 7
days; noncurrent object versions kept 90 days.
Step a3 additions for that variant: `prevent_destroy = true` and no
`force_delete` on the ECR repository; log retention 90 days; EMR clusters and
the services desired count still off by default.

## Accepted residuals (for human acceptance)

- F8 (Phase 15 review): tfsec high AVD-AWS-0057 on the states policy,
  statement `VendedLogDelivery` in `modules/identity/roles_workflow.tf`. The
  wildcard resource is, in the reviewer's reading, a rule false positive for the
  `logs:*LogDelivery*` actions, which take no resource-level permission (not
  re-verified against the AWS documentation here; no network call was made:
  UNVERIFIED). The same statement also grants `logs:PutResourcePolicy` on `*`,
  which is a real, broader grant (it lets the role rewrite account-wide
  CloudWatch Logs resource policies; see IAM-8 in the code comment). Accepted
  as is because Step Functions logging needs it. The human may choose to split
  the statement later, keeping the delivery actions on `*` and scoping
  `PutResourcePolicy`. The policy is unchanged.

- EMR AWS-owned bucket list (2026-11-18): checked against the AWS page (read in
  a browser by the orchestrator on 2026-11-18) for us-east-2 / EMR 8.x. Residual UNVERIFIED: the ECR
  layer and `<region>.elasticmapreduce` buckets are not on that page; who signs
  the system-logs write (instance role or AWS) is unknown, so the instance role
  has no write to it; `AwsOwnedEmrLogsWrite` uses a wildcard principal and
  `s3:Put*` as on the page. The first EMR enable is the real test.

- EMR service VPC endpoint (2026-11-19, security change): the second apply
  failed with "ec2:CreateVpcEndpoint ... not authorized" for the assumed role
  `scholarchain-course-emr-service`: the EMR service creates its own
  `emr-service-vpce` endpoint in the VPC. The role already attaches
  AmazonEMRServicePolicy_v2 (`modules/identity/roles_emr.tf:30`), whose
  statements CreateAndModifyEmrServiceVPCEndpoint, CreateEmrServiceVPCEndpoint
  and TagEmrServiceVPCEndpoint (as quoted by the orchestrator from policy
  version v6, observed in a browser) cover the action. The VPC lacked the
  `for-use-with-amazon-emr-managed-policies=true` tag that the first statement
  requires on `vpc/*`, so the VPC is now tagged (`modules/network/main.tf`).
  No inline statement was added (it would duplicate the managed policy). Accepted
  residual: with the tag, the EMR service role may create and modify VPC
  endpoints in this VPC, but only on resources tagged as above, and may create
  only endpoints requested with the tag and Name `emr-service-vpce`. The tag is
  also what lets it use the tagged app subnets and EMR security groups for that
  call. The human reviews the plan.

- EMR service role `ec2:DescribePrefixLists` (2026-11-19, security change):
  added as an inline statement on `*` to the role
  `scholarchain-course-emr-service` because CloudTrail showed it denied and the
  AWS managed policy lacks it. Read-only, no resource-level support, so `*`.
  The cause of "insufficient EC2 permissions" is inferred, not proven. Open
  observation: `route53profiles:ListProfileAssociations` (probable) AccessDenied
  in the same trail; not shown to be fatal; not granted. First suspect if the
  next attempt still fails on permissions.

- EMR service role `route53profiles:ListProfileAssociations` (2026-11-19,
  security change): added as a second inline policy
  (`list-profile-associations`) on `scholarchain-course-emr-service`. Observed
  by the human in CloudTrail: in the second attempt (after the VPC tag fix)
  the only denied call was `ListProfileAssociations` (15:22:09 UTC), with no
  `DescribePrefixLists` or `CreateVpcEndpoint` denial, and the cluster still
  ended with "insufficient EC2 permissions". The managed policy lacks any Route
  53 action. One read-only List action on `*`; the action name and resource-level
  support are UNVERIFIED offline. The cause is inferred, not proven. The next
  CloudTrail lookup decides whether more is needed. The earlier
  `DescribePrefixLists` statement is kept (EMR was seen calling it in the first
  attempt). Human acceptance required. SUPERSEDED 2026-11-19: both inline
  statements were added on a wrong diagnosis. The root cause was the missing
  cluster tag (see "EMR placement", note "ROOT CAUSE"). They are read-only and
  harmless and may be removed in a later cleanup; not removed now.

- D1 (IAM-1): the optional deployment role can reach the runtime role's data
  access and the three injected secret values INDIRECTLY, by registering a task
  definition (any image) that uses the runtime and execution roles and updating
  the service. The loader role is no longer passable. Human acceptance required.
- D7 (S6-06): `deploy.sh` and `cleanup.sh` PRINT the human's apply command text;
  no script executes Terraform apply or destroy.
- `.meta` approval records are local files and are not signed; the plan sha256
  is checked (see "Plan refusals").
- Approval tokens prove file identity, not human identity; the human gate is
  the settings ask list for `./scripts/` and the empty script registry (S6-10).
- KMS root delegation (P8-12): any account principal whose own identity policy
  grants KMS actions on the key (for example the human's administrator) can use
  it; the workload roles are scoped by `kms:ViaService`.
- Jar check in `run-bounded-pipeline.sh` (repair 2 N-C3, recorded in round 3,
  R2-3): only a 404 / NotFound answer to the jar `head-object` counts as
  "absent". The operator profile therefore needs `s3:ListBucket` on the
  curated bucket: without it S3 is expected to answer 403 for a missing jar
  (UNVERIFIED AWS behaviour), and the script refuses (exit 2) instead of
  building and uploading the jar.
- Jar upload race (R2-3): two runs of the same commit started in the seconds
  between the jar re-check and the upload are not excluded; both may pass the
  re-check, and the later `aws s3 cp` then overwrites the earlier object at the
  same `artifacts/<git sha>/` key (no conditional write is used). Run one
  pipeline at a time.

## Limits and recorded review items (Phase 12 review, repair 1)

Changed in Phase 13 repair round 3 (re-review reports 21 and 23; no cloud
call, no script run except `scripts/tests/run-script-tests.sh`, which now
executes `archive-evidence.sh` on synthetic trees only):

- [R1-N1, R1-N3] `archive-evidence.sh` reads `git_sha=`, `tree=` and
  `failed_blocking_gates=` from the chosen `check-summary.txt` and labels every
  gathered record with the commit it names; a check of another commit
  (CHECK-LOG-REVISION-MISMATCH), a failed check (CHECK-FAILED) or a failed
  directory listing (LIST-ERROR) is indexed and ends the script with the new
  exit 8 (archive kept, marked EVIDENCE-PROBLEM). The script header lists what
  is and is not checked.
- [R1-N2] The tool check of `deploy.sh`, `rollback.sh`,
  `run-bounded-pipeline.sh` and `smoke-test.sh` (cloud mode) uses `type -P`,
  so a missing AWS CLI is refused with exit 2 again (the `aws()` function of
  `aws-bounds.sh` had hidden it from `command -v`).
- [R1-N8, R1-N9, R1-N10] A symbolic-link intermediate directory in a manifest
  input path is refused; an evidence directory that overlaps a gathered source
  is refused; `*.tfvars` files are never archived; the secret scan also
  matches AWS session token assignments and 64-hex values next to a token,
  bearer, secret, api_key or password name (a bare 64-hex value is not
  matched: every sha256 has that shape).
- Theme 3 findings 2 and 3: comments no longer give "loopback-only bind" as the
  reason the service is unreachable (comment and text changes only).

Changed in Phase 13 repair round 1 (review reports 11 and 13; no cloud call,
no script run except `scripts/tests/run-script-tests.sh`):

- [T1-M1, T1-m1] The `archive-evidence.sh` secret scan moved to
  `scripts/lib/secret-scan.sh`: the 12-digit account rule runs after canonical
  UUIDs are masked (run ids no longer match), grep errors fail the script
  (exit 7) instead of reading as 0 hits, every file is read as text, and AWS
  secret-key assignments, `Authorization: Bearer`, JWTs and an ASSUMED Voyage
  key shape (`pa-`, UNVERIFIED) were added.
- [T1-M2] `deploy.sh` and `rollback.sh` write `image_digest=` (the ECR digest)
  into their records; `archive-evidence.sh` lists it in `INDEX.txt`.
  UNOBSERVED (no cloud call).
- [T1-M3] One shared preamble, `scripts/lib/aws-bounds.sh`: AWS CLI connect
  10 s and read 30 s per attempt, reads at most 3 attempts, every other call
  1 attempt; `terraform plan -lock-timeout=0s`. AWS behaviour UNVERIFIED
  offline; the file lists what is not bounded.
- [T1-m5] `terraform init -lockfile=readonly` in `check.sh`, `plan.sh` and
  `cleanup.sh` (`target/phase13-logs/r1-infra/terraform-init-lockfile-readonly.log`:
  `-backend=false -lockfile=readonly` on the course root, exit 0, lock file
  unchanged).
- [T1-m2, T1-m6, T3-F1] `archive-evidence.sh --check-log-dir` needs a
  `check-summary.txt` and refuses `target/terraform-plans`; raw experiment
  files and smoke response files are archived with checksums.
- [T1-m3, T1-i4, T3-F7, T3-F12] `run-experiment.sh`: inputs paired per
  mapping, quotes removed, MISSING with a declared sha256 fails, secret-pattern
  paths refused, `execution_scope: local_only` allows cost 0 in gate G3,
  `human_approval_required` and `production_commit` checked.
- [T1-M4] `scripts/tests/run-script-tests.sh`, run by `check.sh` gate 9.

Changed in Phase 13 step a3 (round 4 minors, re-review report 31):

- [F3] The classifier header and the `plan.sh` notice now say that only
  CloudWatch alarms reach PROTECTION-REMOVED (budget and EBS default deletes
  are STATEFUL-REFUSED).
- [F5] Every script refuses (exit 2) outside a git work tree instead of
  running `cd ""`.
- [F7] `plan.sh` refuses a non-default workspace in steps 4 and 5, before any
  plan is saved.
- [F8] The default pair 512 CPU and 1024 MiB passes the three validation
  expressions of `modules/compute`. Step a3 reported this from a `terraform
  console` run in an empty directory (agent-reported, no log). Repair round 1
  re-ran the same three expressions in an empty directory and logged them
  (`target/phase13-logs/r1-infra/probes.log`, 2026-11-13, Terraform 1.17.2,
  darwin arm64): 512 with 1024 `true`, 512 with 512 `false`, 1024 with 1024
  `false`, 256 with 1024 `true`. Whether AWS Fargate accepts the pair is still
  UNVERIFIED offline.
- [F9] `SC_OPS_RELEASE_DIR` must resolve under `<repo>/target/`, checked in
  step 1 of `deploy.sh` and `rollback.sh`.
- [F10] The optional deployment role grants `ecs:ListTagsForResource` on the
  services task-definition family (for `rollback.sh` step 6; UNVERIFIED AWS
  behaviour). A security change for the human's review.
- [B-13] See below.

Recorded in round 4 (fresh review, reports 24 to 26; not changed):

- [A-R6] The deployment role could drop `RegisterTaskDefinition` if rollback
  reused an existing revision instead of registering a copy (human decision).
- [A-R7, A3-5] The trusted-principal ARN validation accepts a user or role ARN of
  any 12-digit account, so a mistyped or foreign account would be trusted across
  accounts (MFA is still required). An account check against
  `allowed_account_ids` was not added.
- [A3-7] Anyone allowed `states:StartExecution` on the state machine can pass
  `artifacts.hadoopJar` and `spark.args` and so run arbitrary commands on EMR as
  the instance role (`command-runner.jar`). No role in this configuration grants
  `StartExecution`, so today only administrator-level principals can. `spark.args`
  is not validated in CheckInput.
- [A3-1] An existing jar in S3 is trusted by its user metadata (`gitsha`,
  `sha256`), not by its content. S3 `ChecksumSHA256` was not used (composite
  checksums on multipart uploads, CLI behaviour UNVERIFIED). The control is the
  EMR instance role's Deny on `artifacts/*` and `logs/v1/*`.
- [B-07] The jar built by `run-bounded-pipeline.sh` must be the only match under
  `target/modules/<id>`; a modification-time test was not used because
  sbt-assembly may leave an up-to-date jar untouched.
- [B-11] A failure of `terraform output -json names` for any reason other than a
  selected non-default workspace is still read as a first plan of the
  environment (error text UNVERIFIED). `TF_CLI_ARGS*` are not cleared.
- [B-12] A category approval token also allows a replacement of the covered
  resources, exactly like a deletion.
- [B-13] The plan output passes through `sed` into `tee`; `sed` buffers into a
  pipe, so the output could appear in chunks and buffered text was lost on
  SIGINT. Phase 13: every script's mask now runs `sed -u` (unbuffered) when a
  start-up probe shows the local `sed` accepts it; otherwise it falls back to
  the old buffered `sed -E`. The output is not hidden either way. That the
  macOS `sed` accepts `-u` was agent-reported in step a3 without a log;
  repair round 1 ran the same probe and logged it
  (`target/phase13-logs/r1-infra/probes.log`, 2026-11-13: `/usr/bin/sed`,
  Darwin 24.6.0 arm64, output `y`, exit 0). GNU `sed` documents `-u`; not run
  here.
- [A3-6] Interface endpoints have no endpoint policy (see the network section).

Recorded, not changed in this round (finding id in brackets):

- [N7] The deployment role's `ecs:UpdateService` also accepts a network
  configuration; no script uses it, the role cannot create groups, and Terraform
  shows drift on the next plan.
- [N8] The EMR interface endpoint is created in both app subnets while the
  clusters use only the first; one AZ-hour of the two is unused (about USD 0.01
  per hour while enabled).
- [N9] No VPC flow logs (see the network section).
- [IAM-6] Secret injection is by ARN only; the Anthropic and Voyage variable
  names match the services constants since Phase 13 step a1 (see "Runtime
  compute"); no provider client reads them yet.
- [IAM-7] The Neptune bulk-loader trust (`rds.amazonaws.com`) has no
  SourceAccount or SourceArn condition (support on this path UNVERIFIED; misuse
  needs PassRole in this account).
- [IAM-8] `logs:PutResourcePolicy` on `*` is now the broadest grant of the states
  role, required by Step Functions logging.
- [C5-9] The CloudWatch alarm free tier (10 metrics, UNVERIFIED) is not counted,
  so the alarm cost is an overestimate.
- [C5-10] Budget notes, see "Budget".
- [P4-F4] Secret-record wording now says three records everywhere.
- [P4-F5] The run-events queues use SSE-SQS and have no TLS-only queue policy;
  the payload holds run IDs and status names only.
- [P4-F6] No EMR security configuration (no in-transit or local-disk encryption
  with the environment key).
- [P4-F7] The Neptune cluster parameter group does not set TLS enforcement; the
  engine default is UNVERIFIED and the parameter name was not verified offline,
  so it was not added.
- [P4-F8] Store the secret values before raising the desired count.
- [P4-F9] Local state holds secret ARNs only, never values.
- [S6-11] Rollback revisions are outside state (see "Cleanup mode").
- [S6-12] Each script filters stdout and stderr through two separate process
  substitutions, so in a combined log FAIL and RESULT lines can appear out of
  order with STEP lines, or after a caller's `EXIT=` line.
- [S6-13] A failure inside a subshell can print two RESULT lines (cosmetic).
- [S6-14] `--sample-size` is declared and recorded, not passed to the execution:
  it is NOT an enforced bound.
- [P8-14] The lock file is committed only with the phase commit.
- [P8-17] CLOSED in Phase 15 (2026-11-18): `compute.reachable` was a hard-coded
  `false`; it is now `length(services_ingress_cidrs) > 0 && services_desired_count > 0`
  (configuration, not health).
- [F4] Hadoop `JobMain` is a local-runner CLI (see "EMR placement").
- [S6-03] `deploy.sh --skip-build` accepts only an image whose
  `org.opencontainers.image.revision` label equals HEAD. Since Phase 13 step a2
  `packaging/Dockerfile` sets the label (`sbt dockerLocal`: HEAD for a clean
  tree, `<sha>-dirty` or `unknown` otherwise), so an image from a dirty tree is
  refused. Observed 2026-11-13 for a DIRTY tree only: `scripts/package.sh
  --allow-dirty` built the image and read its label. Cited by name:
  `target/phase13-logs/package.log` is the FOURTH `package.sh` run (21:21Z,
  after repair round 1); its `[info] dockerLocal: built
  scholarchain-services:local, org.opencontainers.image.revision=...-dirty`
  line names the label `29f010ac17b853f7e6630aa2670913b9d665236d-dirty`, its
  line 84 is `SCHOLARCHAIN RESULT package.sh OK exit=0 ... deployable=false`
  and its line 85 is `EXIT=0`. The first three runs were overwritten in that
  log and survive only in `docs/agent-runs/phase-13/STATE.md`, which also
  records the orchestrator's `docker image inspect` of the label (section
  "package.sh run"). No clean-tree
  image has been built, and `deploy.sh --skip-build` has never run, so the
  refusal itself is read from code, not observed.

Cross-owner items (not infra-engineer's to change): F3 and F8 (spark-engineer:
settable `LoadNames`), F4 (hadoop-engineer: cluster entry point), F7 and P8-06
(rag-engineer and storage-engineer: baseline label, dimension), loader and
embedding task definitions and their placement in the public subnet with
`loader_egress` (storage-engineer, rag-engineer), the services bind, `Main`
arguments and provider key variable names (service-engineer), the Dockerfile
revision label (build-engineer), and the script registry (factory-engineer,
after human ratification).
