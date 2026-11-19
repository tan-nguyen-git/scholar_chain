# EMR elasticity experiment, Stage 0 smoke attempt (2026-11-19)

Status: the Stage 0 attempt FAILED. Six Terraform-created clusters, no EMR node ever started. Cloud elasticity was NOT evaluated. ROOT CAUSE, found 2026-11-19, STRONGLY SUPPORTED but not proven: with the v2 managed policies, the cluster itself must carry the user tag `for-use-with-amazon-emr-managed-policies = true`, and our Terraform cluster did not (section 3). A fix is committed (`cb7769c`). A cluster created with the AWS CLI and that tag passed validation (an eighth attempt). A Terraform-created cluster has not yet been run with the fix. The cloud elasticity experiment is feasible again, pending that confirmation test.

Author: documentation-engineer (S19), 2026-11-19, branch `phase-13`, at HEAD `cb7769c` plus uncommitted work (earlier text written at `27e1c2b` and `807cdd5`). Not committed.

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

| 6 | Cluster-only feasibility retry, late morning 2026-11-19, from commit `807cdd5`: no step, idle timeout 600 s, release `emr-spark-8.1.0`, Spark-only applications, 1 primary + 1 core `m5.xlarge`. All IAM changes had been in place for hours: the two read-only inline policies, the VPC tag and the managed policy. Plan: 9 to add, 1 to change, 1 to destroy (plan sha256 `52c473b2f96015658c7b96d311c6db626ed1edf4cf616c1ca6a5b2339158432e`). Terraform created the `elasticmapreduce` interface endpoint, the three EMR security groups and then cluster `j-04931023...` (id truncated here), which ended `TERMINATED_WITH_ERRORS` in about 50 s with the same `VALIDATION_ERROR: Service role ... has insufficient EC2 permissions` | Not established at the time. IAM propagation timing is ruled out: the policies had existed for hours (Observed logic). Root cause found afterwards (section 3): the Terraform cluster carried only `Name` and `Runtime` tags plus provider default tags | None at the time. Teardown in section 5 |
| 7 | AWS CLI cluster using `EMR_DefaultRole`, created that day at 17:05Z by `aws emr create-default-roles` (with `EMR_EC2_DefaultRole` and `EMR_AutoScaling_DefaultRole`), no managed-policy tag | Failed earlier, at `createVPCEndpoint`. The default role carries the older policy. INCONCLUSIVE for the tag question. 0 instances | None |
| 8 | AWS CLI cluster `j-0135296327WSDCGARG71` using OUR service role `scholarchain-course-emr-service`, instance profile `scholarchain-course-emr-instance`, the private app subnet, `--tags for-use-with-amazon-emr-managed-policies=true` and idle timeout 600 s. Before this test the human tagged the two leftover EMR default security groups (`ElasticMapReduce-Master-Private`, `-Slave-Private`) with the same tag; the ServiceAccess group had been deleted | At the first status check the cluster was `STARTING` with the message "Provisioning Amazon EC2 capacity", so validation passed. 0 instances at that moment. The human terminated it within minutes. Final state and any instance count before termination were NOT observed by the orchestrator | Commit `cb7769c`: the shared cluster resource merges the managed-policy tag into its tags |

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

- Cloud elasticity (EMR managed scaling) was NOT evaluated (Observed).
- The cloud elasticity experiment is feasible again, pending the confirmation test in section 3.1 (a Terraform-created cluster passing validation and reaching `WAITING`). It stays unevaluated until it runs (Assumed: feasibility is inferred from attempt 8).
- The local scalability experiment continues as an additional result, not only a substitute. Manifest `exp-c-local-scalability-v1` ([`<REPO>/experiments/manifests/exp-c-local-scalability-v1.yaml`](../experiments/manifests/exp-c-local-scalability-v1.yaml)). It measures scalability on one 14-core machine. It is not elasticity. Runs are in progress and results are pending (Observed, work order).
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
