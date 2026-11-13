# Constraints carried into Phases 12 to 17 (single reference for later phases)

Recorded by the orchestrator on 2026-11-12 from what the human typed or pasted in the Phase 12 session. The instructor messages below are the human's pasted text, not verified by any agent. Where the repository disagrees with the human's wording, the disagreement is stated. Detail and decision wording: [STATE.md](STATE.md).

## 1. Money and accounts (instructor, pasted by the human)
- Every student uses their OWN AWS account. No university account, credits or reimbursement.
- **USD 25 cumulative ceiling for the whole project** (AWS + Anthropic + Voyage + any other paid service). A ceiling, not a target, and not an AWS-enforced cap.
- AWS Budgets alerts at **USD 10, 15 and 20**. Alerts do not stop charges. Delete or stop paid resources when an experiment ends.
- The final report lists AWS, Anthropic and Voyage charges as separate items, then the combined total. A free service is recorded as USD 0 with its usage.

## 2. Approved scale reductions (instructor, conditional)
| Item | Original | Approved | Conditions |
|---|---|---|---|
| ER gold set | 200 pairs | 168 manually reviewed pairs | explain selection, show meaningful positives and negatives, discuss the reliability cost |
| S3 Vectors | spec size | up to 10,000 vectors, fewer if the real subset yields fewer meaningful units | report actual count and how generated; demonstrate ingestion AND retrieval work |
| Integrated run | full DBLP | bounded DBLP subset, target 100,000 works, smaller only if justified by actual cost or time | must run on REAL data; the report separates fixture-data from real-data results |
The report must give original requirements, actual sizes, reasons, AWS costs, execution times and limitations, with measurements at several sizes where possible. Reduction does not remove a requirement or guarantee credit.
**Repository fact (2026-11-12):** no gold labels exist yet (Phase 5), so the 168 pairs are work still to do.

## 3. Model providers (instructor approval after Bedrock quotas were 0)
- Synthesis: Anthropic API, Claude Haiku 4.5. Embeddings: Voyage AI, `voyage-4-lite`, 256 dimensions. Everything else stays on AWS.
- Keep the Bedrock client behind a switch; use Bedrock if quotas are approved in time.
- Report and README must give providers, exact model identifiers, dimensions, and instructions for selecting and running each configuration, and document the restriction.
- If the embedding model changes: regenerate stored embeddings and rebuild the affected vector index so stored and query vectors use the same model and configuration. (Phase 7 manifest and `local-hash` use 1024; 256 needs a variable. Owners: rag-engineer for embeddings, storage-engineer for the index.)

## 4. Phase 12 decisions (human, 2026-11-12)
Terraform installed by the human; offline authoring (no account or profile in Phase 12; plan and signed-plan gate lines stay OPEN until Phase 14); one bounded ephemeral environment `course` plus a documented persistent variant; Neptune Serverless minimum capacity behind `enable_neptune` default false; no standing NAT, gateway endpoints for S3 and DynamoDB; one Fargate service, loopback-bind problem is a Phase 13 BLOCKED-ON for service-engineer; remote state documented only; OpenSearch not deployed; six scripts authored, registry stays EMPTY; no new `sbt check`; tfsec + shellcheck (NOT RUN if missing); eight review passes, two repair rounds.

## 5. Decided after the first draft (human, 2026-11-12) and still open
- **Region: us-east-2** ("us-east-2, public IP", option chosen in chat). Replaces decision 3's us-east-1. One Region variable.
- **Egress for Anthropic and Voyage calls: public-subnet Fargate task with a public IP**, security group with no inbound rules and outbound HTTPS only; no NAT. Supersedes the "no NAT, private only" shape for that one task; data stores stay in private subnets with gateway endpoints. The infra-engineer must state the exposure trade-off in its report and the reviewer must examine it in pass 2.
- OPEN: the human said Terraform is installed, but the orchestrator could not find `terraform`, `tfsec`, `shellcheck` or `aws` on its PATH (observed 2026-11-12). Not recorded as installed until `terraform version` is observed.
- Secrets: the two API keys go in Secrets Manager by ARN only, never values in source, plans or logs.

## 6. Honesty rule for the report
The human's email to the instructor described Terraform as implemented and a smoke deployment as passed. At `d2a5f8c` neither existed. Do not claim any step in the report that is not observed in a log.
