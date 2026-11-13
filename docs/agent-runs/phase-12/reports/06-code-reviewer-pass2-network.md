# Report 06: code-reviewer, pass 2 (network exposure)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 2 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 12 step b, brief 06 = PASS 2, Network exposure (docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md). Base commit d2a5f8c.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). No hook block happened.
TEST RESULTS: none were pasted. The brief is for offline review only. No plan output exists.
VALIDATION RESULTS: none were pasted.

PASS: 2, Network exposure

FILES READ (all absolute paths are under /Users/roserobot456/Projects/scholar_chain/):
- docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md
- infra/terraform/modules/network/main.tf, variables.tf, outputs.tf
- infra/terraform/modules/emr/main.tf, variables.tf
- infra/terraform/modules/compute/main.tf, variables.tf
- infra/terraform/modules/neptune/main.tf
- infra/terraform/modules/vectors/main.tf (lines 60-93)
- infra/terraform/modules/identity/roles_ecs.tf, roles_deploy.tf
- infra/terraform/environments/course/main.tf, variables.tf, naming.tf
- infra/terraform/README.md
- scripts/deploy.sh (lines 290-370), plus a Grep of scripts/ for network, security-group, subnet and public-IP changes
- I grepped STATE.md, carried-constraints.md and prompt.md for the egress decision text (STATE.md:73, carried-constraints.md:31)

FINDINGS (most severe first)

N1. major. Interface endpoints with private DNS break the public runtime task.
- Where: infra/terraform/modules/network/main.tf:374-385 (`private_dns_enabled = true`) together with :361-370 (the endpoints group admits only `app` and `batch`, not `runtime_egress`).
- Failing input: `interface_endpoint_services = ["ecr.api","ecr.dkr","logs","secretsmanager"]`. variables.tf:39 offers exactly these values.
- What happens: private DNS works for the whole VPC, including the public subnets. The Fargate task in a public subnet then resolves the ECR, Logs and Secrets Manager hostnames to the endpoint network interfaces. Its outbound 0.0.0.0/0:443 rule (:277-284) lets the traffic leave, but the endpoints group drops it.
- Impact: the image pull, the secret injection and the awslogs driver all fail, so the runtime task cannot start. Today the default `elasticmapreduce` endpoint does not trigger this, because the runtime never calls EMR. Any later use of the variable as documented does.
- Owner: infra-engineer.
- Fix: add an ingress rule on the endpoints group from `runtime_egress` on port 443, or document and validate that these service names must not be enabled while the runtime runs.

N2. major. The Neptune group has no egress, but the bulk loader needs S3 (UNVERIFIED).
- Where: network/main.tf:262-267 ("no outbound"). No egress rule exists for `aws_security_group.neptune`, and :238-239 says Terraform removes the default allow-all rule.
- Context: the module routes the S3 gateway endpoint to the data route table "because the Neptune bulk loader requires an S3 gateway endpoint in the cluster's VPC" (:192-195, neptune/main.tf:9-11).
- Failing input: `enable_neptune = true`, then a loader job reading s3://<graph bucket>/... .
- Impact: if the loader's S3 traffic leaves through the cluster's network interfaces, which is what the endpoint requirement implies, a group with no egress blocks it. The S07 load step would fail and nothing in the code would show why.
- Owner: infra-engineer.
- Fix: add egress 443 to the S3 gateway prefix list on the neptune group, or cite AWS documentation that loader traffic is not filtered by the cluster's security group.

N3. major. The S3 endpoint policy may be missing EMR repository buckets (UNVERIFIED).
- Where: naming.tf:125-129. The list is the starport layer bucket, `<region>.elasticmapreduce` and `al2023-repos-<region>-de612dc2`. The comment itself says "as remembered; UNVERIFIED offline". It is applied at network/main.tf:171-183.
- Failing input: `enable_emr_mapreduce = true` with nodes in the private app subnet that has no NAT (environments/course/main.tf:168).
- Impact: these S3 reads are the nodes' only path to package repositories. If the EMR package repository bucket used by emr-7.x is not in the list (I recall a `repo.<region>.emr.amazonaws.com` bucket, also UNVERIFIED), the `aws:ResourceAccount` perimeter (:164-168) denies the reads. Node bootstrap could then fail and bill for a failed cluster.
- Owner: infra-engineer.
- Fix: check the list against the AWS "private subnets, minimum S3 endpoint policy" page for EMR 7.x and AL2023 before the first EMR enable, and record the source.

N4. major. The loaders' stated placement cannot reach what they call.
- Where: network/main.tf:8 places "private ECS tasks, loaders and EMR" in the private app tier, which has no default route. The loader role (identity/roles_ecs.tf:187-282) covers embedding generation (S08, which calls Voyage over the internet), `s3vectors:PutVectors` (S3 Vectors has no gateway endpoint), and Neptune.
- Failing input: a loader or embedding ECS task placed in `app_subnet_ids` with the `app` or `batch` group, as the tier comment says.
- Impact: it cannot reach Voyage, S3 Vectors, ECR, CloudWatch Logs or Secrets Manager. It cannot even pull its image, because no interface endpoints exist by default (README:79-85). No loader task is defined yet, so this is a design gap rather than a live fault. Phase 13 will hit it.
- Owner: infra-engineer, with storage-engineer and rag-engineer for where the loaders run.
- Fix: decide the loader placement now and state it. Either run them as public-subnet tasks under the same accepted trade-off, with their own outbound-only group, or add the needed interface endpoints (including s3vectors) with their cost. Then correct the tier comment.

N5. minor. The code does not exactly match the egress shape the human accepted.
- What was accepted: carried-constraints.md:31 and STATE.md:73 record "no inbound, outbound HTTPS only".
- What the code has: network/main.tf:286-293 adds outbound TCP 8182 to the Neptune group, and :349-358 adds the matching Neptune ingress from `runtime_egress`. The module header (:4-5) still says "outbound TCP 443 only". README:68-69 and the group description (:243) do disclose 8182.
- Impact: the extra rule is chained to a security group, not to a CIDR, and stays inside the VPC, so the internet exposure does not change. It is still a deviation from the decision text, and the module header is wrong.
- Owner: infra-engineer, to fix the header comment. Human, to confirm that the 8182 group-to-group rule is inside the accepted decision.

N6. minor. EMR-managed groups probably make the `batch` egress limit a no-op (UNVERIFIED).
- Where: emr/main.tf:47-61 creates empty EMR-managed groups with `ignore_changes = [ingress, egress]`. README:106-110 says the `batch` group "supplies the egress".
- Why it matters: security groups are additive. If EMR adds its usual all-traffic egress to the managed primary and core groups (AWS behavior as I recall it, UNVERIFIED), the nodes have unrestricted egress inside the VPC, and `batch` restricts nothing.
- Impact: there is no internet route, so this is not internet exposure. The README claim overstates the control.
- Owner: infra-engineer.
- Fix: correct the README wording, or record the observed EMR rules after the first run.

N7. info. The deployment role can change the service's network configuration.
- Where: identity/roles_deploy.tf:66-72 grants `ecs:UpdateService` on `service/<cluster>/<prefix>-*`. UpdateService also accepts networkConfiguration, which covers security groups, subnets and assignPublicIp.
- What I checked: scripts/deploy.sh:324-325 passes only `--task-definition`, so no script does this.
- Impact: a hand-run update could attach another existing group in the VPC. The role cannot create groups or rules, so the residual risk is low. Terraform would show drift on the next plan, because only `task_definition` is in ignore_changes (compute/main.tf:213-218).
- Owner: infra-engineer (record as accepted residual).

N8. info. One interface endpoint AZ is unused.
- Where: the EMR interface endpoint is created in every app subnet (network/main.tf:381), but both clusters use only `app_subnet_ids[0]` (environments/course/main.tf:168).
- Impact: one of the two endpoint AZs bills while EMR is on and is never used. This is a cost matter for pass 5.
- Owner: infra-engineer.

N9. info. There are no VPC flow logs, so there is no network-level record of the runtime task's 0.0.0.0/0:443 egress. This is a plausible cost trade-off, but it is not stated next to the exfiltration risk in README:70-78. Owner: infra-engineer (state it, or add a short-retention option behind a variable).

AREAS CHECKED WITH NO FINDING (observed in the files)
- Public subnets have `map_public_ip_on_launch = false` (network/main.tf:73). The app and data tiers are also false (:84, :95).
- The only 0.0.0.0/0 route is on the public route table (:108-112). The app and data route tables have no default route (:122-142). No IPv6 CIDR is assigned, so there is no IPv6 egress path.
- The default security group is adopted with no rules (:52-55).
- No security group in the repository has an ingress rule with a CIDR. The only CIDR rule is the runtime egress on 443 (:277-284). I checked with a Grep for `0.0.0.0` and `::/0` across infra/terraform.
- Groups are chained by role. Neptune admits 8182 only from app, batch and runtime_egress (:349-358). The endpoints group admits 443 only from app and batch (:361-370).
- The runtime task: assign_public_ip = true only in the ECS service (compute/main.tf:201-205). No ingress rule, load balancer, target group or Cloud Map namespace. ECS Exec is off (:207). desired_count defaults to 0 with a maximum of 2 (compute/variables.tf:108-121). The port mapping has no matching ingress rule. "Not reachable" therefore holds at two layers: the security group and the loopback bind.
- Neptune: `publicly_accessible = false` (neptune/main.tf:104), private data subnets only (environments/course/main.tf:104), IAM authentication on (:65).
- EMR: private app subnet, no public IP, service-access group present, the managed groups and app subnets carry the AmazonEMRServicePolicy_v2 tag (network/main.tf:86, :259; emr/main.tf:55). The interface endpoint exists only while a cluster is enabled (environments/course/main.tf:9-10, :31). The cluster has `depends_on` network (:181).
- Gateway endpoint policies: the account perimeter via `aws:ResourceAccount`. The AWS-owned exception is limited to `s3:GetObject` on the listed ARNs. DynamoDB is not routed to the data tier, and the reason is stated.
- The S3 gateway endpoint on the public route table keeps the runtime's in-Region S3 traffic inside the perimeter.
- The vector bucket policy denies every other account (vectors/main.tf:65-87). The data-lake public-access block is set (data-lake/main.tf:55-62).
- Scripts: none changes subnets, security groups or public-IP settings. The Grep of scripts/ found only plan.sh:216/241, which flags security-group changes for human review.
- The public-IP trade-off is disclosed in README:61-85: a public IPv4 address, no inbound, possible exfiltration over 443, data stores not reachable from the internet. Apart from N5, N1 and N9, the code matches the stated shape.

UNVERIFIED POINTS (I cannot confirm any of these offline)
- That Terraform's `aws_security_group` removes AWS's default egress on create (network/main.tf:238-239). This underlies N2 and the "starts closed" claim.
- That the Neptune bulk loader's S3 traffic is filtered by the cluster security group (N2).
- The AWS-owned bucket names, and whether an EMR 7.x repository bucket is missing (N3).
- Which rules EMR adds to the managed groups in a private subnet (N6).
- Whether private-subnet EMR 7.x nodes also need `sts`, `kms` or other endpoints (environments/course/variables.tf:366-368 says the same).
- All prices, including public IPv4 and interface endpoint hourly cost.
- That private DNS on an interface endpoint resolves for public-subnet tasks in the same VPC (N1). This is standard VPC DNS behavior as I understand it.

ASSUMPTIONS: The authoring reports 01-04 were not used as evidence. Every finding comes from the code. N4 assumes the loader and embedding tasks will run as ECS tasks, as the tier comment and the `ecs-tasks` trust on the loader role (roles_ecs.tf:284-288) indicate.

RISKS: The public runtime task can send data to any host over 443 (accepted by the human and disclosed). N1 and N3 would surface only at run time and cost money in failed runs.

VERDICT: REQUEST_CHANGES (N1, N2 and N4 must be fixed or explicitly decided before Phase 14. N3 must be verified before the first EMR enable.)

MANUAL ACTION REQUIRED: The human confirms that the Neptune 8182 group-to-group egress (N5) is within the accepted "outbound HTTPS only" decision.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The orchestrator routes N1 to N9 to infra-engineer (N4 also to storage-engineer and rag-engineer). After the repair, a fresh code-reviewer re-reviews pass 2.
