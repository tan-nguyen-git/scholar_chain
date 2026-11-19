# EMR elasticity experiment, Stage 0 smoke attempt (2026-11-19)

Status: the attempt FAILED. No EMR node ever started. Cloud elasticity was NOT evaluated.

Author: documentation-engineer (S19), 2026-11-19, branch `phase-13`, at HEAD `27e1c2b` plus uncommitted work. Not committed.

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
| 3, 4, 5 | Three more clusters ended `TERMINATED_WITH_ERRORS` within about 40 to 50 s, all with `VALIDATION_ERROR: Service role ... has insufficient EC2 permissions` | Not repaired (see section 3) | Commit `1ea38ea` (inline `ec2:DescribePrefixLists`, read-only) and commit `4cbc2a6` (inline `route53profiles:ListProfileAssociations`, read-only; the action name was checked in the AWS Service Authorization Reference). Neither changed the outcome |

Observed: no node ever existed. `list-instances` for the first cluster returned 0 instances, and every cluster terminated within a minute.

CloudTrail for the EMR session (Observed):

| Cluster | Result |
|---|---|
| First | Denied: `DescribePrefixLists`, `CreateVpcEndpoint`, `ListProfileAssociations` |
| Second | Denied: only `ListProfileAssociations` |
| Third | Eight EC2 `Describe` calls, all succeeded. No denial recorded |

## 3. Cause: NOT established (earlier explanation retracted)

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

Consequence: the cause of `VALIDATION_ERROR: Service role ... has insufficient EC2 permissions` is NOT established. The Organizations explanation is retracted, and no plan or account restriction is established. Remaining hypotheses, all Assumed:

- EMR's validation depends on IAM propagation timing (the policies were created in the same apply as the cluster in attempts 3 and 4);
- EMR runs its own context-dependent simulation;
- something else.

Proposed discriminating test (Assumed cheap): a cluster-only feasibility retry with all IAM policies already in place. It needs human approval, like any EMR run.

Decision status: the human chose "Document the limit" on 2026-11-19, BEFORE this finding. That choice rested on the retracted explanation. The decision is to be revisited.

## 4. Consequences

Observed (work order and commit list):

- The two read-only IAM statements (`DescribePrefixLists`, `ListProfileAssociations`) and the Spark-only default were added on a diagnosis that turned out incomplete. The VPC tag was a genuine fix.
- Assumed: the two IAM additions are harmless, because they are read-only. They may be removed in a later cleanup. The author did not read the IAM policy files.
- Observed (work order): `docs/agents.md` section 8 records the 2026-11-15 observation that an Organizations policy on the Free plan denied EMR. Given section 3, that explanation should be re-checked. The file is constitutional and not the author's, so it is reported to the orchestrator, not edited.

## 5. Teardown lessons

Observed:

- The `emr-service-vpce` endpoint is not Terraform-managed. It held the service-access security group and blocked the destroy for about 10 minutes, until the human deleted it (`aws ec2 delete-vpc-endpoints`, observed accepted).
- Delete that endpoint by hand before the VPC security groups can be destroyed.
- Interface endpoints bill hourly (Assumed: from general AWS pricing, not read from a bill).

## 6. End state

Observed (2026-11-19):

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

Computed from list prices, unverified: nodes 0 (none started); interface endpoints about USD 0.2. The billing console was not re-read after the attempts. Treat both numbers as Assumed.

## 8. What this means for the report

- Cloud elasticity (EMR managed scaling) was NOT evaluated (Observed).
- The substitute is the local scalability experiment, manifest `exp-c-local-scalability-v1` ([`<REPO>/experiments/manifests/exp-c-local-scalability-v1.yaml`](../experiments/manifests/exp-c-local-scalability-v1.yaml)). It measures scalability on one 14-core machine. It is not elasticity. Runs are in progress and results are pending (Observed, work order).
- The plan, manifest and specs for the cloud experiment exist and were validated offline (Observed, work order). See [`reports/experiments/elasticity-plan-v1.md`](../reports/experiments/elasticity-plan-v1.md).
- Next step (Assumed, needs human approval): re-run the smoke as a cluster-only apply with the IAM policies already in place. This tests the propagation-timing hypothesis (section 3). No plan or account restriction is established as the cause.

## 9. Process lessons

Observed, kept brief:

- Shell variables are per terminal tab. A value set in one tab was not present in another.
- A proxy setting in the shell broke plain-HTTP calls (the same cause as the 2026-11-18 curl timeout, [`infrastructure.md`](infrastructure.md) section 9.1).
- An IAM policy and the cluster were created in parallel, in one apply. The cluster could start before the policy existed.
- CloudTrail lags, so a denial may not appear for several minutes. Read it after the event has had time to land.
- Orchestrator sequencing mistake: Terraform files were edited while the check run was in progress.
- Orchestrator over-interpretation: a simulation run without a Region context was read as proof of an Organizations block. Run the simulator with the Region context of the real call (`aws:RequestedRegion`) before concluding from it.

## 10. Not verified by the author

- Every figure in sections 1 to 7 is relayed from the work order. The raw terminal output, CloudTrail records and simulator output were not seen.
- The manifest hash was not recomputed.
- Commits `714908c`, `d948732`, `1ea38ea` and `4cbc2a6`: the author did not read their diffs.
- The cost figures and the hourly billing of endpoints.
- Everything in section 3: the simulator results, the policy list and text, and the effect of activating advanced features. The remaining hypotheses are Assumed.
