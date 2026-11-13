# Phase 12 review findings (step c, orchestrator index)

Status of this file: written by the orchestrator on 2026-11-12 after all eight read-only review passes returned. It GROUPS the findings by owner and by the decision they need. It does not restate the evidence: each finding's file, line, failing input and impact are in the verbatim reviewer report named in the Source column. Every finding below is a **reviewer claim from reading the code**. The orchestrator has not independently re-verified any of them, and no reviewer ran any command. AWS and Terraform behaviours inside them are largely UNVERIFIED offline (each report lists them). Status column: `open` for all rows at this point. Repair rounds will add rows to `repairs.md` and update this status. Verdicts: pass 4 APPROVE; passes 1, 2, 3, 5, 6, 7, 8 REQUEST_CHANGES.

Reports: pass 1 [reports/05](reports/05-code-reviewer-pass1-iam.md), pass 2 [06](reports/06-code-reviewer-pass2-network.md), pass 3 [07](reports/07-code-reviewer-pass3-stateful.md), pass 4 [08](reports/08-code-reviewer-pass4-encryption-secrets.md), pass 5 [09](reports/09-code-reviewer-pass5-cost.md), pass 6 [10](reports/10-code-reviewer-pass6-scripts.md), pass 7 [11](reports/11-code-reviewer-pass7-contracts.md), pass 8 [12](reports/12-code-reviewer-pass8-doc-claims.md).

## A. Human decisions needed before repair (they change what is built)

| # | Question | Findings | Reviewer's options |
|---|---|---|---|
| D1 | Accept that the deployment role can reach data and secrets indirectly through task definitions, once the loader PassRole is removed? | IAM-1 | remove loader PassRole (needed regardless), rewrite the false "no data-plane permission" comments, human accepts the runtime-role and secrets residual |
| D2 | Require an explicit trusted principal for the deployment role instead of the account-root default? | IAM-4 | add a validation requiring one principal ARN, or record acceptance |
| D3 | Neptune off-path: give Neptune its own protection and snapshot switch independent of `cleanup_mode`? | S3-1, S3-5, S3-6, C5-2, P8-02 | Neptune-only teardown switch plus unique snapshot name; document the procedure |
| D4 | S3 Vectors: keep the five indexes in Terraform (they are destroyed with the bucket regardless of `force_destroy`) or let the storage adapter create them? | S3-2, F7 | refuse index deletes in plan.sh without a rebuild token, or stop managing indexes in Terraform |
| D5 | Remote state before the first apply, or document a state-backup step? | S3-7 | decision 4 recorded "document only"; reviewer flags the orphan risk |
| D6 | Is the Neptune 8182 group-to-group rule inside the accepted "outbound HTTPS only" egress decision? | N5, P8-11 | human confirms; infra fixes the module header comment |
| D7 | How to read "Scripts must not contain apply" (docs/agents.md section 14)? The scripts only print the human's command and never run it. | S6-06 (also report 04 RISK 2) | accept as is, or reword printed text and comments |
| D8 | Analytics table name: Terraform default `scholarchain-course-analytics` vs the Spark literal `scholarchain-analytics`. | F8, F3 | human picks the name, then spark-engineer or storage-engineer make it settable |
| D9 | Is the Voyage model the baseline embedding label (so its vectors go to the base vector bucket at dimension 256)? | F7, P8-06 | rag-engineer and storage-engineer decide and record |
| D10 | Account-wide EBS default encryption: manage it in Terraform (destroy turns it off) or default to not managing it? | P4-F3 | default to false plus a read-only pre-check, or a mandatory cleanup warning |
| D11 | S3 Vectors indexing principal and KMS statement: the human confirms the principal name before apply. | IAM-5 | confirm against AWS documentation |

## B. infra-engineer (all Terraform and script findings; one repair round per prompt section 3.3)

Major (block approval):
- IAM-1 deployment role reaches data and secrets indirectly; remove loader PassRole; fix claims. (D1)
- IAM-2 states role: `AddTags` on `*` bypasses the tag boundary; remove unused statements (RunJobFlow, AddTags, PassEmrRoles, loader tasks, three managed rules).
- N1 interface endpoints with private DNS break the public runtime task (endpoints group lacks `runtime_egress` ingress).
- N2 Neptune group has no egress for the bulk loader (UNVERIFIED AWS behaviour).
- N3 S3 endpoint policy may miss EMR repository buckets (UNVERIFIED; verify before the first EMR enable).
- N4 loader and embedding placement cannot reach their services (no route, no endpoints). Decide placement. Also storage-engineer and rag-engineer.
- S3-1 / C5-2 / P8-02 Neptune cannot be turned off without `cleanup_mode`. (D3)
- S3-2 S3 Vectors indexes in Terraform have no effective deletion safeguard; comments claim one. (D4)
- S3-3 a changed `name_suffix` strips bucket protections and fails partway; make the suffix sticky and refuse stateful replacements.
- C5-1 EMR endpoint keeps billing after the cluster idles out; README says otherwise.
- C5-3 no hard EMR lifetime bound; Step Functions timeout behaviour UNVERIFIED.
- C5-4 / DynamoDB ceilings allow about USD 2.70 per hour per table, about USD 24.30 per hour for nine; lower defaults; fix README.
- P8-01 README "worst case" cost is understated (about USD 11.8 by the reviewers' recomputation, not 10.3).
- S6-01 deploy.sh clones the service's current task definition; Terraform-side changes never reach the service.
- S6-02 run-bounded-pipeline.sh can upload a stale jar under the HEAD sha (provenance).
- F1 runtime role writes `audit/*`; the code writes `query-audit/v1/`, `query-answer/v1/`, `query-resolutions/v1/`.
- F2 loader role S3 write grants miss `curated/v1/`, `reports/v1/load/`, `graph/v1/opencypher/`, `graph/v1/vector-index/`, `embedding-text/`, `embedding-identity/v1/`.

Minor (fix in the same round unless the human says otherwise): IAM-3, IAM-5 (single source for the principal), N5, N6, S3-4, S3-5, S3-6, S3-8, S3-9, C5-5, C5-6, C5-7, C5-8, P4-F2, P4-F3 (D10), S6-03, S6-04 (mask corrupts about 2 to 3 percent of printed SHAs), S6-05, S6-07, S6-08, S6-09, F5 (jar path), F6 (reserved `SCHOLARCHAIN_` prefix in script variables), F9 (add validation to `analytics_table_name`), F10 (`logs/` expiry deletes rejected-record files), P8-03 to P8-13.

Info (record, fix when cheap): N7, N8, N9, IAM-6, IAM-7, IAM-8, S3-10, S3-11, C5-9, C5-10, P4-F4 to P4-F9, S6-10 to S6-14, P8-14 to P8-17.

## C. Other owners (infra-engineer may not edit these)

| Owner | Finding | Summary |
|---|---|---|
| build-engineer | P4-F1 | `.gitignore` lacks `*.tfvars`, `*.auto.tfvars`, `crash.log`: a filled-in vars file could be committed (account id, emails) |
| build-engineer | S6-03 (optional) | Dockerfile revision label so `--skip-build` can be checked |
| spark-engineer | F3, F8 | `LoadNames.bucket` and `LoadNames.dynamoTable` are placeholders that cannot be set from the command line; the loader refuses a manifest whose names differ from Terraform |
| hadoop-engineer | F4 | the state machine runs `scholarchain.hadoop.runtime.JobMain`, a local-runner CLI; no cluster entry point; `requireFresh` does not see S3 outputs |
| rag-engineer, storage-engineer | F7, P8-06 | baseline embedding label, vector bucket per model, manifest dimension 1024 vs index 256 |
| service-engineer | (carried) | loopback-only bind; `Main` needs `--export-dir` and `--spark-run`, so a started task exits 2; secret variable names for provider keys |
| factory-engineer | (later, with human ratification) | script registry stays EMPTY; any section 14 wording change |

## D. Orchestrator and final-report cautions

- S6-10: approval tokens prove file identity, not human identity. The real gates are the ask list for `./scripts/` and the empty registry.
- S6-14: `--sample-size` is validated but never passed to the execution, so it is not an enforced bound. The report must not call it one.
- Report 03's tfsec result: only lines 37 and 309-311 were observed by the orchestrator (whole-tree scan failed on the `check` block; modules-only scan 216 passed, 46 potential problems, not triaged). The final report must not present the agent's triage as observed.
- All prices and every AWS behaviour flagged UNVERIFIED stay UNVERIFIED until a read-only profile exists (Phase 14).
- The plan and human-signed-plan gate lines remain OPEN (decision 2).
- Hook blocks in this phase: a2 (D8, `cp` loop with `$d`, handled by the Write tool; accepted by the human), a4 (D1, a grep pattern containing the apply/destroy text; the agent stopped and cited step names). Details in STATE.md.
