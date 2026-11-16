# 05 deploy-engineer: post-release smoke test and release record

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: Phase 14, S16, post-release verification, environment course (us-east-2)
FILES CREATED: none
FILES MODIFIED: /Users/roserobot456/Projects/scholar_chain/reports/deployments/2026-11-16-plan-course-b0107b5.md (appended "Release (image push)" section with the Edit tool; not committed). I used Edit from the start, no heredoc.

COMMANDS RUN: git rev-parse HEAD; git status --porcelain; shasum -a 256 (smoke-test.sh and the record); ls target/releases; AWS_PROFILE=scholarchain-readonly ./scripts/smoke-test.sh --expect-sha b0107b54406217de8a3f2dd7011b48b22548dcab; Read of the release file; aws ecr list-images and describe-images; aws ecs describe-services (read-only). One ECS call used the wrong cluster name (scholarchain-course-services) and returned ClusterNotFoundException. I reran it with cluster scholarchain-course and it worked.

TEST RESULTS (smoke-test.sh, exit 0, verbatim CHECK lines and RESULT):
CHECK ecs-service PASS scholarchain-course-services ACTIVE
CHECK ecs-revision PASS scholarchain-course-services:1 image tag b0107b54406217de8a3f2dd7011b48b22548dcab
CHECK ecs-steady PASS desired 0, running 0, one deployment
NOTE: desired count 0: no task runs; only the revision is checked.
CHECK ecr-image PASS scholarchain-course-services:b0107b54406217de8a3f2dd7011b48b22548dcab present (scan status None)
CHECK dynamodb PASS (9 tables ACTIVE: analytics, artifact-registry, entity-link-cache, evidence-bundle, evidence-index, idempotency, query-job, query-session, run-ledger; prefix scholarchain-course-)
CHECK s3-bucket PASS x4 listable (curated, graph, rag, raw; suffix -tnguy387)
CHECK s3-vectors-index PASS x5 present (collaboration-community-v1, collaboration-path-v1, paper-abstract-v1, researcher-profile-v1, topic-institution-summary-v1)
CHECK state-machine PASS scholarchain-course-bounded-pipeline ACTIVE
CHECK sqs PASS scholarchain-course-run-events present
CHECK neptune SKIP enable_neptune=false
CHECK emr SKIP no EMR cluster enabled
CHECK http SKIP NOT RUN: no load balancer or ingress exists, and the ECS task has no export or configuration file (services_container_command is empty), so the deployed service is not reachable. This script does not claim any HTTP check passed. The HTTP checks run in --local mode only.
SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 failed_checks=0 http_check=NOT_RUN
(The script also warned: "TF_VAR_allowed_account_ids is not set; the caller account is not checked".)

VALIDATION RESULTS:
- HEAD = b0107b54406217de8a3f2dd7011b48b22548dcab. `git status --porcelain`: "?? reports/deployments/2026-11-16-plan-course-b0107b5.md" only.
- smoke-test.sh sha256 = 6b3d66c8220c6c4966d80dcf68d777468b4b09c3abb6688779e9968a36da62db, equal to the registry.
- The record's sha256 before my edit was 92eec22295fbbb56c037caabaa742d911569c87782aafab3d336fc09c4f187cf, equal to the value you gave. The file was unchanged. It already contained the earlier agent's Post-apply section, so the hash was taken with that section present.
- Release record target/releases/release-20261116T062914Z-b0107b54406217de8a3f2dd7011b48b22548dcab.txt: released_utc=20261116T062914Z; git_sha=b0107b54...; image=scholarchain-course-services:b0107b54406217de8a3f2dd7011b48b22548dcab; image_digest=sha256:1eae309a68458c5546668559bba4129fb3f6f2c04e4971bbb75bbc5d1822fc6a; revision=scholarchain-course-services:1 (source terraform); previous_revision=scholarchain-course-services:1; previous_release_sha=UNKNOWN; plan_sha256=acedd2c035c3eb52195da2ab03e411088e196f9980cef9590820696f9ecab64a; region=us-east-2; desired_count=0; running_count=0; http_check=NOT RUN. No account IDs appeared.
- ECR: the tag b0107b54... is present with digest sha256:1eae309a... (matches the release record). It is NOT "one image" in list-images: there are 3 entries. Two are untagged: sha256:661a0efc... (1683 bytes, attestation manifest) and sha256:7d06282d... (251502752 bytes). All were pushed 2026-11-16 00:29 (-06:00). There is exactly one tagged image. I assume the two untagged entries are buildx by-products of the same push. I did not verify that.
- ECS (cluster scholarchain-course): service ACTIVE, desired 0, running 0, pending 0, 1 deployment.

ASSUMPTIONS: The release stage output is as the human reported. I did not observe the run. The untagged ECR entries are buildx attestation or config artifacts.

RISKS: There is no rollback target (previous release SHA UNKNOWN, first release). The image has never run in ECS. No HTTP check has run. The smoke test did not check the caller account, because TF_VAR_allowed_account_ids was unset.

MANUAL ACTION REQUIRED: The human fills the three Secrets Manager records. services_desired_count stays 0 until then. The human decides whether the untagged ECR entries need attention (an ECR lifecycle policy or cleanup is a data-destruction escalation, so I did nothing).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook blocked anything.
NEXT GATE: The human fills the secrets, approves any scale-up with a cost estimate, and then an HTTP and runtime check is still needed. Nothing was committed.
