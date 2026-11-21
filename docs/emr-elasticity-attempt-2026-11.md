# EMR elasticity experiment, Stage 0 smoke on EMR (2026-11-19): failed launches, failed Spark windows, then success on window 3

Status (updated 2026-11-19, end of day): the Stage 0 smoke SUCCEEDED on the third Spark window (section 11). Before that, six Terraform clusters never started a node (sections 2 and 3), and two Spark windows failed (section 12). *Update 2026-11-20 UTC: the scaled window ran and showed no scale-out, so cloud elasticity is NOT demonstrated (section 18). The 50k cloud run was NOT run.* The sentence that follows is the 2026-11-19 state: Cloud ELASTICITY (scaled window, 50k input) was NOT run and NOT evaluated. Sections 1 to 10 describe the state before the launch fix was confirmed and are kept as history. Where they say the fix was "not yet re-run" or "pending confirmation", sections 11 to 17 supersede them. Cost figures are computed from unverified list prices (section 15), not read from a bill. No approval is claimed beyond what section 1 records.

Author: documentation-engineer (S19). First written 2026-11-19 at `27e1c2b` and `807cdd5`, updated at `cb7769c`, and updated again at HEAD `a6cc5fb` (sections 11 to 17). Branch `phase-13`. Not committed by the author.

Labels: every statement is marked Observed (with its source) or Assumed. All "Observed" statements were observed by the orchestrator in its session on 2026-11-19 and passed to the author in the S19 work order. The author ran no cloud command, no Terraform command and no sbt, and has not seen the raw terminal output or the CloudTrail records. Account identifiers, user names, addresses and secrets are left out on purpose. `<REPO>` is the repository root.

## 1. Goal

Observed (work order):

| Item | Value |
|---|---|
| Purpose | Stage 0 smoke of the cloud elasticity experiment |
| Input | 10k works |
| Cluster | fixed, 1 core node, EMR Spark |
| EMR release | `emr-spark-8.1.0` |
| Region | `us-east-2` |
| Cost ceiling | USD 1.00, human stop at USD 0.90 |
| Manifest sha256 | `8f29869b65f79d9a34bdf490719c384f59c3fc5bbb61f51601236f933e09b237` |
| Approval | by the human for Stage 0 only (smoke only). The full experiment was never approved |

The cloud experiment manifest is [`<REPO>/experiments/manifests/exp-b-elasticity-v1.yaml`](../experiments/manifests/exp-b-elasticity-v1.yaml) (Assumed: that is the manifest the hash refers to; the author did not recompute the hash).

## 2. Attempts

Observed (orchestrator, 2026-11-19), in order.

| # | What happened | Cause, as recorded | Repair |
|---|---|---|---|
| 1 | The apply created the S3 endpoint policy and EMR instance role updates, the `elasticmapreduce` interface endpoint and three EMR security groups. Then `RunJobFlow` failed: `Specified application: Hadoop is invalid` | Valid application names for the release, from `describe-release-label`: `AmazonCloudWatchAgent`, `JupyterEnterpriseGateway`, `Livy`, `Spark` | Commit `714908c`: the Spark applications default is `["Spark"]` |
| 2 | Cluster created, then `TERMINATED_WITH_ERRORS` in about 30 s. The EMR service role was denied `ec2:CreateVpcEndpoint` "because no identity-based policy allows" (CloudTrail `errorMessage`) | The VPC lacked the tag `for-use-with-amazon-emr-managed-policies=true`, which `AmazonEMRServicePolicy_v2` (v6) conditions on | Commit `d948732`: VPC tag, applied in place. This was a genuine fix. EMR then created its own interface endpoint `emr-service-vpce` (service `aws.api.us-east-2.emr-service-cell01`) outside Terraform |
| 3, 4, 5 | Three more clusters ended `TERMINATED_WITH_ERRORS` within about 40 to 50 s, all with `VALIDATION_ERROR: Service role ... has insufficient EC2 permissions` | Not repaired at the time. Root cause found later: the cluster lacked the managed-policy tag (section 3) | Commit `1ea38ea` (inline `ec2:DescribePrefixLists`, read-only) and commit `4cbc2a6` (inline `route53profiles:ListProfileAssociations`, read-only; the action name was checked in the AWS Service Authorization Reference). Neither changed the outcome |

| 6 | Cluster-only feasibility retry, late morning 2026-11-19, from commit `807cdd5`: no step, idle timeout 600 s (relayed, unverified), release `emr-spark-8.1.0`, Spark-only applications, 1 primary + 1 core `m5.xlarge`. All IAM changes had been in place for hours: the two read-only inline policies, the VPC tag and the managed policy. Plan: 9 to add, 1 to change, 1 to destroy (plan sha256 `52c473b2f96015658c7b96d311c6db626ed1edf4cf616c1ca6a5b2339158432e`). Terraform created the `elasticmapreduce` interface endpoint, the three EMR security groups and then cluster `j-04931023...` (id truncated here), which ended `TERMINATED_WITH_ERRORS` in about 50 s with the same `VALIDATION_ERROR: Service role ... has insufficient EC2 permissions` | Not established at the time. IAM propagation timing is ruled out: the policies had existed for hours (Observed logic). Root cause found afterwards (section 3): the Terraform cluster carried only `Name` and `Runtime` tags plus provider default tags | None at the time. Teardown in section 5 |
| 7 | AWS CLI cluster using `EMR_DefaultRole`, created that day at 17:05Z by `aws emr create-default-roles` (with `EMR_EC2_DefaultRole` and `EMR_AutoScaling_DefaultRole`), no managed-policy tag | Failed earlier, at `createVPCEndpoint`. The default role carries the older policy. INCONCLUSIVE for the tag question. 0 instances | None |
| 8 | AWS CLI cluster `j-0135296327WSDCGARG71` using OUR service role `scholarchain-course-emr-service`, instance profile `scholarchain-course-emr-instance`, the private app subnet, `--tags for-use-with-amazon-emr-managed-policies=true` and idle timeout 600 s (relayed, unverified). Before this test the human tagged the two leftover EMR default security groups (`ElasticMapReduce-Master-Private`, `-Slave-Private`) with the same tag; the ServiceAccess group had been deleted | At the first status check the cluster was `STARTING` with the message "Provisioning Amazon EC2 capacity", so validation passed. 0 instances at that moment. The human terminated it within minutes. Final state and any instance count before termination were NOT observed by the orchestrator | Commit `cb7769c`: the shared cluster resource merges the managed-policy tag into its tags |

Observed (orchestrator, from the human's terminal output): attempt 6 is the sixth Terraform cluster creation. No node ever existed in attempts 1 to 6. `list-instances` for the first cluster returned 0 instances, and every cluster terminated within a minute. Attempts 7 and 8 were made with the AWS CLI, not Terraform.

CloudTrail for the EMR session (Observed):

| Cluster | Result |
|---|---|
| First | Denied: `DescribePrefixLists`, `CreateVpcEndpoint`, `ListProfileAssociations` |
| Second | Denied: only `ListProfileAssociations` |
| Third | Eight EC2 `Describe` calls, all succeeded. No denial recorded |

## 3. Cause: tag requirement of the v2 managed policies (strongly supported, not proven)

### 3.1 Root cause, found 2026-11-19

Observed (the orchestrator read, in a browser, the AWS documentation page `https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-iam-policies.html`; the author did not read it): with the v2 managed policies (`AmazonEMRServicePolicy_v2`, attached to our service role), the cluster itself must be provisioned with the user tag `for-use-with-amazon-emr-managed-policies = true`. EMR propagates the tag to ENIs, EC2 instances, EBS volumes and launch templates. It also tags the security groups it creates itself. Security groups you supply and the subnets must be tagged by you, and so must the VPC if EMR creates the default security groups.

Observed (work order): our Terraform `aws_emr_cluster` had only `Name` and `Runtime` tags, plus provider default tags. Every Terraform-created cluster therefore failed validation. The tags on the VPC, subnets and security groups were present but not enough.

Evidence for the fix (Observed, orchestrator, from the human's terminal output): attempt 8 (section 2), with our own service role and the tag, passed validation and reached `STARTING`. Attempt 7, without the tag and with the default role, was inconclusive. Commit `cb7769c` (Observed, git log): the shared cluster resource now merges the tag into its tags.

Why "strongly supported" and not "proven" (Assumed, author's judgement): attempt 8 was a CLI cluster, not a Terraform one, and the human terminated it within minutes. Not yet verified: a Terraform-created cluster passing validation and reaching `WAITING` with our own security groups and endpoint; whether the private subnet, the S3 endpoint allow-list and EMR's own endpoint suffice for bootstrap; the step run.

Retracted or ruled out as causes: the Organizations-policy explanation (retracted, 3.2); IAM propagation timing (attempt 6); `ec2:DescribePrefixLists` and `route53profiles:ListProfileAssociations` (the two read-only inline policies stay, harmless, and may be removed later). The IAM simulator could not reproduce EMR's validation.

Lesson: the real source of truth was the vendor documentation of the managed policy's tagging requirements. It should have been read at the first "insufficient permissions" error, before CloudTrail and simulator work.

### 3.2 Earlier investigation and retraction

The rest of this section is the earlier investigation. Items 4 to 6 and the "Consequence" paragraph below were written before the root cause was known and are superseded by 3.1.

**Retraction.** An earlier version of this file said an AWS Organizations policy, or the account plan, blocks EMR. That was WRONG. It came from a simulation run without a Region context, which the orchestrator over-interpreted. The corrected facts follow. All are Observed by the orchestrator on 2026-11-19 from outputs the human pasted. The author saw none of the raw outputs.

Observed (2026-11-19, `aws iam simulate-principal-policy` on the service role, run WITHOUT a Region context, so evaluated in `us-east-1`):

- Every EC2 `Describe` action tested, and `route53profiles:ListProfileAssociations`, came back `explicitDeny`, with no matching statement in the role's own policies.
- The role has no permissions boundary. Attached: `AmazonEMRServicePolicy_v2` plus our inline policies `pass-instance-role`, `describe-prefix-lists` and `list-profile-associations`.
- For `ec2:DescribeVpcs`, `OrganizationsDecisionDetail` said `AllowedByOrganizations=False` and `PermissionsBoundaryDecisionDetail` was None.
- `iam:GetRole` was `implicitDeny` with `AllowedByOrganizations=True`.

Observed afterwards (2026-11-19, orchestrator, from the human's pasted outputs):

1. The working account is a MEMBER of an AWS organization whose management account is registered to the human. The human read the organization's service control policies there: `AdvancedModeRegionRestrictionSecurityControlPolicy`, `BudgetsSpendLimitDenyBedrockUsage`, `BudgetsSpendLimitDenyLambdaUsage`, `BudgetsSpendLimitDenyNewWorkloads`, `BudgetsSpendLimitDenySageMakerUsage`, `FullAWSAccess`, `ManagedAccountSecurityControlPolicy`.
2. The region-restriction policy has a statement `UsEast1Partitional`. When `aws:RequestedRegion` is `us-east-1`, it denies everything except a list of global services (`iam:*`, `route53:*` and others; no EC2 `Describe`, no `route53profiles`). A statement `RegionFloor` denies when the Region is not one of: unspecified, `us-east-1`, `us-east-2`, `us-west-2`. A simulator without context evaluates in `us-east-1`. That explains the results above exactly: IAM allowed, EC2 and `route53profiles` denied. The denial was an artifact of the missing Region context, not a block in `us-east-2`.
3. The human re-ran the simulator with `--context-entries aws:RequestedRegion=us-east-2`. `ec2:DescribeVpcs`, `ec2:DescribePrefixLists` and `route53profiles:ListProfileAssociations` were allowed, with `AllowedByOrganizations` True. `ec2:RunInstances`, `ec2:CreateVolume` and `elasticmapreduce:RunJobFlow` were `implicitDeny` with `AllowedByOrganizations` True. So the role's own policy has no unconditional allow for those tag-conditioned actions, and Organizations does not deny them.
4. The text of `BudgetsSpendLimitDenyNewWorkloads` (read by the orchestrator) would deny `elasticmapreduce:RunJobFlow`, `ec2:RunInstances`, `ec2:CreateVolume`, `ec2:CreateNatGateway`, `ecs:CreateService` and many other chargeable creations if it were attached. `RunJobFlow` succeeded in all five attempts, so it was not attached to the member account at those times. Assumed: its attachment state was not read. The human has not yet checked the Targets tab.
5. On 2026-11-19 the human activated "advanced features" in AWS Settings. It is irreversible, and its dialog said it deletes project spend limits. So the USD 20 project spend limit no longer exists and AWS no longer caps spend (Observed from the dialog text; the effect was not re-read). Cost control now rests on the human and on the manifest ceilings.

6. Observed (attempt 6, see section 2): the cluster-only retry with every IAM policy in place for hours failed with the same `VALIDATION_ERROR`.

Consequence (superseded by 3.1): at that point the cause was unknown. The Organizations explanation is retracted, and no plan or account restriction is established. IAM propagation timing is ruled out (Observed logic from item 6). The hypotheses then open (Assumed) were a context-dependent evaluation we cannot reproduce, an account-level condition, or something in the EMR service. 3.1 replaces them.

Decision status: the human chose "Document the limit" on 2026-11-19, BEFORE the retraction and before the root cause. That choice rested on the retracted explanation and is overtaken by section 8.

## 4. Consequences

Observed (work order and commit list):

- The two read-only IAM statements (`DescribePrefixLists`, `ListProfileAssociations`) were added on a diagnosis that turned out wrong (section 3.1). The Spark-only default and the VPC tag were genuine fixes. The cluster tag (`cb7769c`) is the fix for the validation failure.
- Assumed: the two IAM additions are harmless, because they are read-only. They may be removed in a later cleanup. The author did not read the IAM policy files.
- Observed (work order): `docs/agents.md` section 8 records the 2026-11-15 observation that an Organizations policy on the Free plan denied EMR. Given section 3 (the Organizations explanation is retracted and the tag cause is found), that explanation should be re-checked. The file is constitutional and not the author's, so it is reported to the orchestrator, not edited.

## 5. Teardown lessons

Observed:

- The `emr-service-vpce` endpoint is not Terraform-managed. It held the service-access security group and blocked the destroy for about 10 minutes, until the human deleted it (`aws ec2 delete-vpc-endpoints`, observed accepted).
- Delete that endpoint by hand before the VPC security groups can be destroyed.
- Interface endpoints bill hourly (Assumed: from general AWS pricing, not read from a bill).

After attempt 6 (Observed, from the human's terminal output):

- The human first deleted EMR's recreated own endpoint `emr-service-vpce` (`aws ec2 delete-vpc-endpoints`, `Unsuccessful []`).
- The teardown plan was 0 add, 0 change, 4 destroy (plan sha256 `f04ff24e3b1becf13cd7629abae77f01f8e4d4dd8758328d318dde89ac16322c`). The apply reported 0 added, 0 changed, 4 destroyed. The service-access security group took 2m9s to delete and the Terraform endpoint 1m51s.
- Deleting `emr-service-vpce` before the teardown apply avoided the 10-minute stall seen earlier.

## 6. End state

Observed (2026-11-19). After the attempt 6 teardown, the human's terminal output showed `interface_endpoints` `{}`, `emr.spark.enabled` false and `cluster_id` null. The other rows below were read after attempts 1 to 5 and were not re-read after attempt 6 (Assumed unchanged).

| Check | Result |
|---|---|
| `terraform output` `interface_endpoints` | `{}` |
| `emr.spark.enabled` | false |
| `cluster_id` | null |
| services desired count | 0 |
| Active EMR clusters (read-only check) | 0 |
| VPC endpoints | only the two gateway endpoints |
| Security groups tagged for the EMR policy | only the shared batch security group |
| Running ECS tasks | 0 |
| Inputs in the curated bucket | remain under `experiments/elasticity-v1/in/10000`: 30 export objects, 7881359 bytes, and assignments, 20679470 bytes |

## 7. Cost

Computed from list prices, unverified: nodes 0 (none started); interface endpoint hours about USD 0.3 in total over all six attempts. The billing console was not re-read after the attempts. Treat both numbers as Assumed.

## 8. What this means for the report

- Cloud elasticity (EMR managed scaling) was NOT evaluated (Observed). *Update, end of day:* the fixed 1-core Stage 0 smoke on 10k works succeeded (section 11). *Update 2026-11-20:* the scaled window ran with no scale-out, so cloud elasticity is still NOT demonstrated (section 18). The 50k cloud run was NOT run.
- *History, superseded by section 11:* the cloud elasticity experiment was feasible again, pending the confirmation test in section 3.1.
- The local scalability experiment continues as an additional result, not only a substitute. Manifest `exp-c-local-scalability-v1` ([`<REPO>/experiments/manifests/exp-c-local-scalability-v1.yaml`](../experiments/manifests/exp-c-local-scalability-v1.yaml)). It measures scalability on one 14-core machine. It is not elasticity. *Update:* results are now written up in [`reports/experiments/exp-c-local-scalability-results-v1.md`](../reports/experiments/exp-c-local-scalability-results-v1.md) (the author did not read it for this update and quotes no number from it). The earlier text "runs are in progress and results are pending" is superseded.
- The plan, manifest and specs for the cloud experiment exist and were validated offline (Observed, work order). See [`reports/experiments/elasticity-plan-v1.md`](../reports/experiments/elasticity-plan-v1.md).
- Next steps (Assumed, recommendation): run the confirmation test, a Terraform-created cluster from `cb7769c` with our own security groups and endpoint, human-approved with a cost estimate. Check that bootstrap and the step run work. Until it passes, the cause stays "strongly supported". The AWS support case and the Targets-tab check of `BudgetsSpendLimitDenyNewWorkloads` are no longer needed for the validation failure (Assumed).

## 9. Process lessons

Observed, kept brief:

- Shell variables are per terminal tab. A value set in one tab was not present in another.
- A proxy setting in the shell broke plain-HTTP calls (the same cause as the 2026-11-18 curl timeout, [`infrastructure.md`](infrastructure.md) section 9.1).
- An IAM policy and the cluster were created in parallel, in one apply. The cluster could start before the policy existed. Attempt 6 removed this variable and the failure stayed, so it was not the cause.
- Delete the unmanaged EMR endpoint `emr-service-vpce` before the teardown apply. It avoids the stall.
- CloudTrail lags, so a denial may not appear for several minutes. Read it after the event has had time to land.
- Orchestrator sequencing mistake: Terraform files were edited while the check run was in progress.
- Read the vendor documentation first. The managed policy's tagging requirement (`for-use-with-amazon-emr-managed-policies`) was documented, and reading that page at the first "insufficient permissions" error would have saved six clusters and several IAM changes. The IAM simulator did not reproduce EMR's validation.
- Orchestrator over-interpretation: a simulation run without a Region context was read as proof of an Organizations block. Run the simulator with the Region context of the real call (`aws:RequestedRegion`) before concluding from it.

## 10. Not verified by the author

- The plan hashes, resource counts, durations and cluster outcome of attempt 6 are relayed from the work order. The author did not see the terminal output.
- Every figure in sections 1 to 7 is relayed from the work order. The raw terminal output, CloudTrail records and simulator output were not seen.
- The manifest hash was not recomputed.
- Commits `714908c`, `d948732`, `1ea38ea` and `4cbc2a6`: the author did not read their diffs.
- The cost figures and the hourly billing of endpoints.
- Everything in section 3: the AWS documentation page content (read by the orchestrator, not the author), the simulator results, the policy list and text, and the effect of activating advanced features.
- Attempts 7 and 8: cluster id, states, timings and the human's tagging of the security groups are relayed from the work order. Attempt 8's final state was not observed by anyone reporting here.
- Commit `cb7769c`: the author did not read its diff.
- The cost of attempts 7 and 8 is not recorded.

## 11. Outcome: the third Spark window succeeded

Source for this whole section: the orchestrator's session of 2026-11-19, relayed to the author in the S19 work order, plus the commit list and files named. The author saw no raw terminal output, no cloud console and no S3 listing, and ran no cloud command, Terraform command or sbt.

Observed (orchestrator, relayed):

| Item | Value |
|---|---|
| Cluster | `j-04672041CTG0LNKRG4LZ` |
| Code | commit `a6cc5fb` (Observed, `git log`) |
| Run id | `run-05975a28-ccf7-475d-b915-054d499298c6` |
| Step | COMPLETED, about 37 minutes |
| Output | 259 tables |
| Cloud versus local | cloud output equal to the local output after run-id normalisation: 257 tables equal, 2 differ only in floating-point values (about 1e-16), 0 missing, 343,253 rows |

What this shows: the 10k Spark analytics job ran to completion on EMR with the committed code and reproduced the local output (as relayed). What it does not show: elasticity. This was the fixed 1-core window. No scaled window ran in this window and no managed-scaling policy existed on it. (A scaled window ran later, on 2026-11-20 UTC, with no scale-out: section 18.) Whether any single repair below was necessary on its own is INFERRED from the order of events, not tested.

## 12. Chronology after the tag fix

Sections 2 and 3 cover the launch failures up to the tag fix `cb7769c`. The rest, in order. Commits are from `git log` (Observed by the author). Causes are as relayed by the orchestrator unless marked.

### 12.1 More launch and configuration failures, each with a repair

| # | Failure | Root cause, as recorded | Repair (commit) |
|---|---|---|---|
| a | `Specified application: Hadoop is invalid` (section 2, attempt 1) | The release's valid application names are `AmazonCloudWatchAgent`, `JupyterEnterpriseGateway`, `Livy` and `Spark`. `emr-spark-8.1.0` is a Spark release with no Hadoop application entry | Spark-only applications (`714908c`) |
| b | VPC endpoint creation denied, then "insufficient EC2 permissions" | Missing managed-policy tag, first on the VPC (`d948732`) and then on the cluster itself (section 3.1). The two inline read-only IAM statements added on the way did not change the outcome | Cluster carries `for-use-with-amazon-emr-managed-policies = true` (`cb7769c`; the tag merge is visible in `infra/terraform/modules/emr/main.tf`, read) |
| c | Cluster rejected because a managed security group "does not have any egress rule" | EMR requires an egress rule on every managed group. Terraform defined none, and the group resource ignores inline egress changes (comment in `modules/emr/main.tf`, read) | Separate `aws_vpc_security_group_egress_rule` resources: VPC-wide egress on the primary, core and service-access groups, plus rules to the service-access group on 443 and 9443 (`47ed898`) |
| d | `ValidationException: Invalid configuration for managed scaling. The specified max capacity must be greater than min capacity.` | EMR rejects a managed-scaling policy whose maximum equals its minimum. This was the first Terraform-created cluster that reached the ready state (quoted from the comment in `modules/emr/main.tf`) | The policy resource exists only when max exceeds min, so a FIXED window has no scaling policy (`fb15fac`; the `count` condition is in `modules/emr/main.tf`, read) |
| e | `aws emr list-instance-groups` does not exist | Script bug in the bounded-pipeline baseline check, found when the run script called it | The check uses `list-instances` (`17dc04f`) |

Observed (orchestrator): EMR creates its own interface endpoint `emr-service-vpce` in the VPC, outside Terraform. It holds the service-access security group, so it must be deleted by hand before that group can be removed (section 5 and section 14).

### 12.2 Missing logs and the separate log bucket

- Observed (orchestrator, and the comment at the top of `infra/terraform/modules/data-lake/emr_logs.tf`, read): for every earlier cluster the curated bucket prefix `logs/emr/` held 0 objects. The first Spark window left no logs.
- Repair: a separate EMR log bucket `scholarchain-course-emrlogs-<suffix>` (`9922cab`), with server access logging added later for diagnosis (`b12d8bd`). Bucket details are in [`infrastructure.md`](infrastructure.md) section 15.
- The cause of the original missing logs is NOT proven. The Terraform comment says the curated bucket policy denies `PutObject` unless the request carries `aws:kms` with the full environment key ARN, and that the header the EMR log pusher sends is unobserved. The orchestrator found an AWS re:Post knowledge-center article about EMR logs and SSE-KMS buckets and reports it as consistent with that suspicion. Consistent is not confirmed: nobody read the rejected request.
- Observed (orchestrator): the log push to the new bucket is OBSERVED working. On the second and third clusters, step logs, container logs and node logs were present under `s3://<emr log bucket>/emr/spark/<cluster id>/` (`steps/`, `containers/`, `node/`). On window 3 the driver stderr was about 2.18 MB compressed. The author did not list the bucket and did not see the access-log objects. The cause of the ORIGINAL missing logs on the first attempt remains unproven.
- Follow-up, not done: server access logging on the EMR log bucket is STILL ENABLED. It was added for diagnosis. Delivery is best effort and can take hours. Self-logging into the prefix `_s3-access/` creates a trickle of extra objects, which expire after 14 days like the rest of the bucket. Removing it later is a Terraform change owned by infra-engineer and needs the human's plan and apply.

### 12.3 Spark windows 1 and 2 failed

Observed (orchestrator, relayed; the second window is also recorded in the revision notes of [`experiments/manifests/exp-b-elasticity-v1.yaml`](../experiments/manifests/exp-b-elasticity-v1.yaml), read):

- Window 1 used driver memory 2g. It failed and its logs did not reach S3, which led to the log-bucket change. The author has no further detail.
- Window 2 (cluster `j-04685881TJKWBI79ZAX0`, about 20:58Z to 21:12Z, driver memory 4g) failed. The YARN application-master container, which is the Spark driver in cluster mode, exited 137. The driver log shows `java.lang.OutOfMemoryError` and a JVM self-kill. The driver log was about 5 GB, made of slow-listener lines for SQL plan events of about 227 MB each (about 1.16 million lines). `jstack` showed nested `AdaptiveSparkPlanExec.generateTreeString`.
- INFERRED, supported by the local reproduction below: the iterative path search and the run-level frames let the plan grow without bound, and rendering it as a string for the UI and listeners exhausted the driver heap. A larger driver was not the fix.

### 12.4 Local reproduction and the code fix

Reported by the orchestrator in the manifest revision note `revision_2026_11_19_scale_10k_spec_rev3` (read). The author did not rerun any of it.

- Locally, with event logging on and `-Xmx4g`, plan events reached 83,889,417 characters.
- Two changes in `modules/spark` cut the lineage: one in the path search (`PathJobs`, Bfs) and one in `AnalyticsRun` for the persisted nodes, `edgesN` and `edgeFull` frames. Commit `a6cc5fb` (`git show --stat`, Observed): `AnalyticsRun.scala`, `GraphAnalytics.scala`, `PathJobs.scala`, the new tests `BfsLineageSpec.scala` and `RecordBuildPlanSpec.scala`, the 10k pipeline spec and the manifest.
- Locally the largest plan event fell from 83,889,417 to 1,136,368 characters. Events over 10 MB fell from 75 to 0, total plan text from 2,469 MB to 124 MB, wall time from 604 s to 563 s. Output was multiset-equal on 259 of 259 datasets against earlier outputs. `sbt sparkAnalytics/test`: 76 passed, 0 failed.
- The new tests carry plan-size assertions that were red before the change and green after it (orchestrator-reported; the author did not run them or see the red output).
- The manifest note says the full check was pending when it was written. Observed by the author in `target/phase15-logs/check-final/gates/check-summary.txt` and `check.log` (git-ignored): the full `scripts/check.sh` (9 gates) passed, `check.sh OK exit=0`, `failed_blocking_gates=0`, the sbt check gate PASS with nine `Tests:` lines summing to 3,379 succeeded (1236, 150, 108, 76, 456, 335, 237, 738, 43), 0 failed, 4 canceled (the cancel cause was not investigated), and `SCRIPT-TESTS RESULT passed=96 failed=0 skipped=0`. It ran on the UNCOMMITTED tree that was then committed as `a6cc5fb`: the log header says `tree=dirty` and `git_sha=3610f6df7939ff4d55b1d26648f9204f6948f45a` (the HEAD before that commit). So the pass is not tied to a commit hash. The summary also lists advisory gates (shellcheck-hooks, tfsec) that do not block.
- Spec revision 3 (`scripts/pipeline-specs/exp-b-spark-10000.json`, read): driver 4g with 768m overhead, executor 3g with 1g overhead, dynamic allocation min and initial 1 and max 2, `spark.sql.autoBroadcastJoinThreshold=-1`, `spark.eventLog.enabled=false`, `spark.ui.enabled=false`, `spark.sql.ui.retainedExecutions=10`, `spark.ui.retainedJobs=50`, `spark.ui.retainedStages=50`, `spark.scheduler.listenerbus.logSlowEvent=false`, 48 shuffle partitions. The revision note says the 12288 MiB node limit was seen in the NodeManager log.
- The note said the cloud effect of the lineage cuts was NOT proven, because EMR's Spark build produced plans about 2.7 times larger than local (INFERRED in the note). Window 3 (section 11) is the first cloud evidence that the job completes with the fix. It is one run.

## 13. What was NOT done

*Updated 2026-11-20:* item 1 was true on 2026-11-19 and is superseded by section 18. *Updated 2026-11-21:* item 3 is superseded by section 19: a scale-out and a scale-in were observed in the concurrent-jobs window, with the cause not shown, n = 1.

1. The scaled window (managed scaling, 1 to 3 core nodes) was NOT run on 2026-11-19. It ran on 2026-11-20 UTC (section 18) and showed no scale-out.
2. The 50k cloud run was NOT run.
3. No elasticity result exists in the sense of a demonstrated scale-out. The local scalability campaign (`exp-c-local-scalability-v1`) measures scalability on one machine. It is not elasticity.
4. The managed-scaling policy was accepted and attached on 2026-11-20 (OBSERVED, section 18) but never scaled a cluster. On 2026-11-19 the one attempt that created it was rejected (12.1 d), and window 3 was fixed with no policy.
5. One successful window, one run. No repetition.
6. No approval of the full experiment is claimed (section 1).

## 14. Teardown order

Observed (orchestrator, relayed), the order that worked:

1. Delete the EMR-owned endpoint `emr-service-vpce` by hand first (`aws ec2 delete-vpc-endpoints`). Left in place it blocked the security-group removal for about 10 minutes (section 5).
2. Plan with `TF_VAR_enable_emr_spark=false`, review the plan, and the human applies it.
3. Verify: no active cluster, no interface endpoint, Spark disabled in the outputs.

The end state after window 3 was not relayed in the detail of section 6. Assumed: the same sequence was followed. The curated-bucket inputs under `experiments/elasticity-v1/in/` remain (section 6). Logs for the second and third clusters were observed present (section 12.2). The bucket expires objects after 14 days (`emr_logs.tf`, read).

## 15. Idle timeout

The Terraform variable `emr_idle_timeout_seconds` has the default 1800 (`infra/terraform/environments/course/variables.tf`, read). The module variable `idle_timeout_seconds` also defaults to 1800 and accepts 600 to 7200 (`modules/emr/variables.tf`, read). Observed (orchestrator, relayed): the saved plans for windows 2 and 3 show `auto_termination_policy idle_timeout = 1800` in plan output and `terraform show`, and the EMR termination reason on window 2 was "after 1800 idle seconds". The 600 s in attempts 6 and 8 applied to earlier failed launches only, per the orchestrator, and is relayed and unverified. The repository history I read (`git log -S` on the variable name) shows the name introduced in the Phase 12 commit and no changed default, so a 600 s value would have come from a plan-time override outside the repository (INFERRED). No value is stated here for window 1.

## 15a. Cost

Computed from list prices, unverified. Not read from a bill. The cost ledger is human-owned: [`agent-runs/phase-15/cost-ledger.md`](agent-runs/phase-15/cost-ledger.md). The author did not read it for this update and quotes no figure from it. Section 7 covers only the launch-failure attempts. No total for the three Spark windows was relayed, so none is stated. The project spend limit was reported removed on 2026-11-19 (section 3.2 item 5), so cost control rests on the human and the manifest ceilings.

## 16. Lessons

1. Read the vendor documentation and the logs first. The tag requirement was in the managed-policy page; reading it at the first "insufficient permissions" error would have saved six clusters. The Spark failure was visible in the driver log once logs reached S3.
2. Cluster logs must reach S3, and the first run must confirm that they do. A run that leaves no logs cannot be diagnosed.
3. Cut lineage on iterative Spark jobs. A loop that extends a DataFrame each iteration makes the plan grow without bound. Persist or checkpoint to cut it, and add a plan-size test.
4. Event logging and plan strings are a hazard on the driver. Plan events of hundreds of MB were rendered even with a 4g driver. Event-log and UI retention settings are part of the bound (spec revision 3).
5. Reproduce locally when possible. The local reproduction found a cause that two cloud windows did not.
6. A hook block is evidence, not a bug to bypass. `guard-dangerous.sh` produced false positives on harmless text during this work. They are reported with the refusal text and not rephrased past (`docs/agents.md` section 16 rule 4). The author did hit one such block while writing this update (a Bash command whose text mentioned the Terraform destroy verb in documentation prose) and reported it instead of rewording the command (section 17).
7. A simulator result without the real call's context proves nothing. The earlier claim that AWS Organizations blocked EMR was WRONG and is RETRACTED (section 3.2): the IAM policy simulator ran without `aws:RequestedRegion`, so it evaluated in `us-east-1`.
8. Check every CLI command a script calls. `aws emr list-instance-groups` does not exist (`17dc04f`).

## 17. Not verified by the author (update)

- Everything in sections 11, 12.3, 12.4 (except items marked read), 14 and 16 is relayed. The window 3 numbers (about 37 minutes, 259 tables, 257 equal, 2 float-only, 343,253 rows), the cluster ids, the 5 GB log, the 227 MB events, the `jstack` output and the local reduction figures were not seen by the author as raw output. Update: raw records are archived in [`experiments/raw/exp-b-stage0/`](../experiments/raw/exp-b-stage0/) (checksummed, per the orchestrator; committed once the human commits). The directory listing, which I read, holds `window3-describe-cluster.json`, `window3-describe-step.json`, `window3-list-steps.json`, `window3-list-instances-CORE.json`, `window3-list-instances-MASTER.json`, `run-record-window3-05975a28.json`, `cloud-vs-local-cmp.log`, `exp-b-plan-event-sizes.out`, `check-summary.txt`, and describe-cluster, describe-step and list-steps JSON for the failed clusters `j-0053892HHLSQS3T5P8A` and `j-04685881TJKWBI79ZAX0`, plus two failed run records. I did NOT open these files and did not verify any figure in this record against them, nor the checksums. Summary reports: [`reports/experiments/exp-b-stage0-smoke-results-v1.md`](../reports/experiments/exp-b-stage0-smoke-results-v1.md) (not read by me).
- The cause of window 1's failure beyond "no logs reached S3".
- The re:Post article was not read.
- That the passing full check is tied to `a6cc5fb`. It is not: it ran on the dirty tree at HEAD `3610f6d` (section 12.4). I did not check that the tree it ran on equals the content of `a6cc5fb`.
- That the earlier statement "a Terraform cluster has not yet been run with the fix" is now out of date rests on the relayed success of window 3.
- Process note: the author's first attempt to apply these edits with a Bash script was refused by `guard-dangerous.sh` rule D1 (`terraform apply and terraform destroy are denied to every agent`), because the pasted prose contained the destroy verb. The edits were then made with the Edit tool, which is the author's normal write path and is governed by `guard-write-scope.sh`. The orchestrator should judge whether that counts as going around the block.

## 18. The scaled window (2026-11-20 UTC): no scale-out

Source: [`reports/experiments/exp-b-scaled-window-results-v1.md`](../reports/experiments/exp-b-scaled-window-results-v1.md) (experiment-engineer, read as on disk at the time of writing; it was still being finalised) and the raw files under [`experiments/raw/exp-b-scaled/`](../experiments/raw/exp-b-scaled/). The author read the report, not the raw files, and verified no figure against the raw files or checksums. Labels below follow the report's labels.

OBSERVED (per the report, from raw files):

- The window ran on 2026-11-20 UTC: cluster `j-0076602SSP60ST42WDB`, commit `c6a431d`, manifest `exp-b-elasticity-scaled-v2.yaml` sha256 `c67b4bb9...d6a1`, scaled spec `exp-b-spark-10000-scaled.json` sha256 `c1a43ac4...e10f`, run id `run-ab9f209b-09f7-4383-abf9-47d4af360146`. Design: 10k, 1 primary plus 1 core `m5.xlarge` at start, managed scaling min 1 and max 3 core nodes.
- The managed-scaling policy was accepted by EMR and attached (`managed-scaling-policy.json`: Minimum 1, Maximum 3, MaximumCore 3).
- The step COMPLETED in 2,228 s (`describe-step.json`), against 2,246.7 s for the fixed 1-core baseline (window 3), a difference of -0.8 percent, n=1 versus n=1, inside the pre-registered band (assumed).
- The cluster kept ONE core node throughout: `CoreNodesRequested` was 1 at every minute and one CORE instance was ever created (`cw-CoreNodesRequested.json`, `list-instances-ALL-no-filter.json`). No scale-out and no scale-in happened.
- `ContainerPending` was above 0 in the per-minute Maximum for 21 consecutive minutes (03:49Z to 04:09Z), while the per-minute Minimum was 0 in every minute (`cw-ContainerPending.json`).
- Output equals the local output after normalising the run id: 259 tables, 257 equal, 2 float-only (about 1e-16), 0 other, 0 missing (`p3/cmp-scaled.log`, produced by the spark-engineer).
- The cluster ended through idle auto-termination, with EMR's message "after 1200 idle seconds" (`describe-cluster-final.json`). So this window used an idle timeout of 1200 s, not the 1800 default of windows 2 and 3 (section 15).

The human recorded the outcome as "no scale-out, both readings shown" (relayed). The pre-registered rule did not name the CloudWatch statistic. Under the Maximum and Average readings the outcome is FAILURE. Under the Minimum reading it is NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD. The report's classification is PROPOSED, and the human's recording is as relayed.

NOT established: the cause. The report lists unverified hypotheses (for example that the memory arithmetic allowed only one executor per core node, or that EMR's demand rule did not trigger). Managed scaling was NOT shown to work and was NOT shown to be broken in general. The pre-registered rule itself says the result does not falsify managed scaling in general.

Conclusion: elasticity is NOT demonstrated in the cloud. Only the existence of the policy is shown (accepted by EMR and attached). The workload was held constant, so the window also does not show changing resource use. The instructor's question about a changing-workload design is pending (relayed).

Cost, COMPUTED from ASSUMED prices, not billed: about USD 0.58 to 0.76 (0.58 to 0.61 before an allowance of 0.05 to 0.15, per the report's section 6). The approved ceiling and stop (2.00 and 1.70) are as recorded in the report from the approval record, relayed.

Teardown: relayed by the orchestrator, observed by the orchestrator through AWS list calls: clean at 05:07Z (0 clusters, only the S3 and DynamoDB gateway endpoints, 0 ECS tasks). The author did not see the outputs.

NOT done: the 50k cloud run.

## 19. Concurrent-jobs window (design C, 2026-11-21 UTC): scale-out and scale-in observed

Source: [`reports/experiments/exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) (experiment-engineer, sha256 `06b704542b4692fd4308474bd2a079e14f43eafb49cc45567846d0314dd06ae8`; code-reviewer verdict APPROVE WITH FINDINGS, findings F1 to F10 fixed afterwards, no second review pass, relayed) and the results block of [`experiments/manifests/exp-b-elasticity-concurrent-v3.yaml`](../experiments/manifests/exp-b-elasticity-concurrent-v3.yaml) (sha256 `6caa7bd367ee62b5592882fa6541e06f28cac808ce5791a7593c29f43c71c61d`). The author read the report and the manifest results block and verified no figure against the raw files. Labels follow the report's labels (OBSERVED, COMPUTED, RELAYED, ASSUMED, INFERRED, UNVERIFIED). All times are UTC. One window, n = 1.

### 19.1 Purpose and design

- Purpose: test whether EMR managed scaling adds core nodes when several Spark jobs compete, and removes them afterwards. This follows the elasticity design the professor approved (RELAYED by the human): one 10K job, then two more copies, step concurrency 3, record node counts, pending containers, CPU, memory, time and cost, observe scale-in, stay within the USD 25 cumulative cap.
- Cluster `j-04669483T1DVOL1CUP2P`, release emr-spark-8.1.0, 1 primary plus 1 core `m5.xlarge` at start, managed scaling Instances min 1 and max 3 (MaximumCore 3), StepConcurrencyLevel 3 (OBSERVED, `describe-cluster-final.json` and `managed-scaling-policy.json`). Idle timeout 2400 s: read from the termination message (OBSERVED); the apply settings are RELAYED.
- Three Spark jobs with the scaled 10k spec, submitted one after another by the human. Production commit `79121877970511cad9b0e334fd1fbe12cda4eaa0` in all three run records (OBSERVED).
- Primary class by the manifest's precedence rule: SUCCESS (precedence line 4).

### 19.2 Timeline

| Time (UTC, 2026-11-21) | Event | Label |
|---|---|---|
| 00:52:46 | Cluster created; Ready (WAITING) 00:57:07, 261.0 s | OBSERVED, COMPUTED |
| 01:00:54.9 | J1 step start (run `e91f1118`, step `s-08757741S8VLR860J2P2`) | OBSERVED |
| 01:07:01.6 | J2 step start (run `e4440528`, step `s-00231703RF2NMCPV7IDM`) | OBSERVED |
| 01:13:36.2 | J3 step start (run `9a8629a0`, step `s-015509938H05LK8QD8I0`) | OBSERVED |
| about 01:15:10 | Core nodes requested 1 to 3 (second inside the minute from sample counts) | INFERRED/ASSUMED |
| 01:15:40 | Two added core nodes created | OBSERVED |
| 01:17:44 and 01:18:14 | The two added core nodes Ready | OBSERVED |
| 01:33:29 | J1 ends, COMPLETED (1954.4 s) | OBSERVED, COMPUTED |
| 01:58:46 | J3 ends, COMPLETED (2710.3 s) | OBSERVED, COMPUTED |
| 02:10:39.9 | J2 ends, COMPLETED (3818.3 s); last step end | OBSERVED, COMPUTED |
| 02:14:17.6 | Two core nodes end, reason "Instance group was resized." (217.7 s after the last step end) | OBSERVED, COMPUTED |
| 02:54:01 | Cluster ended: "Terminated according to the attached auto-termination policy after 2400 idle seconds" | OBSERVED |
| 03:47 | Teardown verified clean | RELAYED |

### 19.3 What was observed

- All three steps COMPLETED, 259 tables and 259 `_SUCCESS` per run (523 objects each). No step failure, AppsFailed Maximum 0, MRLostNodes Maximum 0 (OBSERVED).
- Core nodes went from 1 to 3 and back to 1 (CoreNodesRunning 3 from 01:19 to 02:13, 1 from 02:15; OBSERVED). SCALE_OUT_OBSERVED and SCALE_IN_OBSERVED hold by the manifest definitions.
- Before the scale-out, one application ran at a time on one node, and AppsPending was 1 from 01:08 and 2 from 01:14 (OBSERVED). After the new nodes were Ready, AppsRunning was 3 (OBSERVED).
- The stall signature was not met: CoreNodesRunning was 3 in every datapoint of the evaluation window (OBSERVED).
- J2 and J3 durations include time pending, so the three durations are not comparable with each other.

### 19.4 Equality (P3, H3)

Run by the human from a terminal with the CmpNorm tool (untracked scratch tool), against the local reference. Per the pre-registered rule, P3 is SUCCESS for all three runs: 259 tables, 0 missing, 0 row-count or schema differences, 0 non-float differences. Tables that differ only in float values: 10 (J1), 2 (J2), 10 (J3), all `temporal-summary` yearly pairs. Maximum relative float difference 2.17E-15, about 10 ulp (COMPUTED); the tool criterion is 1e-9. The three cloud outputs also differ from each other in float last digits (11, 11 and 10 tables in the three cloud-vs-cloud pairs). This does NOT prove bitwise determinism, does not show the cause of the float differences (a different summation order is an inference only), and compares output tables only. Whether concurrent steps interfere is UNVERIFIED beyond the observation that no row-count, schema or non-float difference appeared.

### 19.5 Cost: COMPUTED from ASSUMED list prices, not a bill

- Nodes: 5.9896 node-hours at an assumed 0.25 USD per node-hour is about USD 1.50. Endpoints: count and deletion time are not in any file (UNVERIFIED); bounds USD 0.08 to 0.35. Computed total about USD 1.58 to 1.85, or 1.68 to 1.95 with the manifest's allowance of 0.10 (ASSUMED). Idle tail from the last step end to cluster end about USD 0.39 (COMPUTED).
- The report's cumulative estimate is about USD 4.9 to 5.2 using a baseline of USD 3.29, or about 3.6 to 4.0 using USD 2.0; the two baselines are not reconciled (UNVERIFIED). Both are below the USD 25 cap.
- The AWS console was read once (RELAYED from a screenshot, before-credits status UNCONFIRMED): month-to-date USD 3.49, Anthropic 0.02, Voyage 0. It may not include this window. Billing was not read by the author.

### 19.6 Deviations

- J2 started 9 s late. J3 started about 395 s after J2 instead of within 30 s, because new terminal tabs lacked `AWS_PROFILE` and two starts failed at preflight (RELAYED). So the load rose in two steps and the scale-out request cannot be tied to one submission.
- The time stop and the phase C tail rule were not enforced by a person (the human was away, RELAYED). The cluster ran 43 minutes after the last step ended, until the idle policy ended it. It did not change the evidence.
- Two apply extras were accepted by the human (RELAYED): an ECS task definition replacement and a CloudWatch dashboard in-place update. The manifest's AP4 item was deviated from.
- One capture call failed and is kept (`list-instances` with the invalid state TERMINATING). No rule input is affected.
- Hook D8 blocked the agent's copy commands (variables and heredocs). The human completed the checksum copy and the log appends by hand, and ran the equality comparison from a terminal after D8 blocked a launcher (RELAYED).
- Teardown: the human deleted the EMR-owned endpoint `emr-service-vpce` by hand first, then applied the teardown plan (0 add, 1 change, 13 destroy); clean at 03:47 (RELAYED). This is the order of section 14.

### 19.7 What this window does not show

- No speedup claim. The durations are not comparable.
- No claim about the cause of the scale-out. INFERRED only: free YARN memory was about 3330 MiB (COMPUTED), below the 4864 MiB driver of the spec, while J2 waited. The data cannot separate the J3 submission, AppsPending reaching 2, the pending container count, or a managed-scaling timer.
- That EMR managed scaling made the 02:14 resize is INFERRED, not shown by a record the report read. The managed-scaling algorithm is UNVERIFIED. The offset of about 3 minutes between the IsIdle start and the idle termination is unexplained (UNVERIFIED).
- One window, n = 1, no statistical claim. The class is about this configuration and window, not managed scaling in general.
- The earlier scaled window (section 18, no scale-out) is context only and is not explained by this window: the two differ in more than one variable (step concurrency, three jobs, idle timeout 2400 s against 1200 s).
- The 50k run and the 100,000-works target were not run in the cloud.

### 19.8 Evidence locations

- Report: [`reports/experiments/exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md).
- Manifest: [`experiments/manifests/exp-b-elasticity-concurrent-v3.yaml`](../experiments/manifests/exp-b-elasticity-concurrent-v3.yaml) (results block).
- Raw files: [`experiments/raw/exp-b-concurrent/`](../experiments/raw/exp-b-concurrent/) (62 files: 61 captured plus the equality log). Checksum files: [`checksums-concurrent.sha256`](../experiments/raw/checksums-concurrent.sha256) (52 lines), [`checksums-concurrent-part2.sha256`](../experiments/raw/checksums-concurrent-part2.sha256) (9 lines), [`checksums-concurrent-equality.sha256`](../experiments/raw/checksums-concurrent-equality.sha256) (1 line). The orchestrator ran `shasum -a 256 -c` on all three with 0 failures (RELAYED).
- Equality log: [`experiments/raw/exp-b-concurrent/cmp-concurrent-equality.log`](../experiments/raw/exp-b-concurrent/cmp-concurrent-equality.log). The report notes that this log contains personal local details (user name, host name, a private LAN address); redaction is the human's decision and is open.

### 19.9 Open items

- Re-read the AWS billing console around 2026-11-22 to 23, before credits, to see whether this window is included. Until then the cost above is a computed estimate.
- The new files (report, manifest change, raw directory, checksum files) are untracked or modified and are not committed (git status at the start of this update).
- The report's code review has no second pass after the F1 to F10 fixes (relayed).
- Decide whether to redact the personal local details in the equality log (section 19.8).
- Section 13 still says "No elasticity result exists in the sense of a demonstrated scale-out" in its item 3; see the dated note there.
- Unreconciled cost baselines (USD 2.0 and 3.29) and the unknown endpoint count (section 19.5).
