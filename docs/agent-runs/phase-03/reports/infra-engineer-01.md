```text
STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: Prepare a no-provisioning AWS run proposal and cost estimate for the bounded distributed Spark experiment.
FILES CREATED: None.
FILES MODIFIED: None.
COMMANDS RUN: None. No AWS, Terraform, or deployment commands were run.
TEST RESULTS: Not applicable; no infrastructure or scripts changed.
VALIDATION RESULTS: Proposed, not deployed: EMR Serverless in us-east-1; one application reused; no pre-initialized workers; at most three concurrent 1-vCPU/4-GB workers (3 vCPU/12 GB capacity); nine jobs (three cohort sizes × three runs each), each with a 60-minute timeout. Maximum modeled use is 27 vCPU-hours and 108 GB-hours. Estimated costs: EMR Serverless compute $1.421; memory $0.624; public IPv4 allowance $0.135; CloudWatch logs (up to 1 GB) $0.50; S3 storage (up to 2 GB for one month) $0.046; modeled subtotal $2.726; contingency $2.274; estimated incremental total $5.00. Reuse one application and retain only approved results; no NAT gateway or paid pre-initialized capacity.

Proposed AWS Budgets cost budget: $24, email alerts for actual spend at $12, $18, $20.40, and $22.08 plus an 80% forecast alert. Budgets monitor with delay and do not provide an enforced cap. Configure job timeouts and maximum capacity, inspect billed resource usage after every run, and delete the application and temporary resources after the experiment. The estimate leaves room below $25 only if verified prior ScholarChain AWS spend is less than $20.

Official pricing and control references: https://aws.amazon.com/emr/pricing/ ; https://aws.amazon.com/vpc/pricing/ ; https://aws.amazon.com/cloudwatch/pricing/ ; https://aws.amazon.com/s3/pricing/ ; https://docs.aws.amazon.com/emr/latest/EMR-Serverless-UserGuide/considerations.html ; https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html
TEST RESULTS: No paid resources were launched.
ASSUMPTIONS: The scale plan's 1,000, 10,000, and 50,000 publication cohorts will each be run three times. The estimate assumes each job reaches all three workers for its full 60-minute timeout, 1 GB of logs and 2 GB of S3 retention. Actual use may be lower; the estimate is not a cap.
RISKS: Prior account/project charges could not be verified: no read-only billing connector is available and inspected project reports contain no AWS charge totals. AWS Budgets data can lag and alerts are not a spending cap. The approved-script and environment registries are empty.
MANUAL ACTION REQUIRED: Before any paid run, provide verified ScholarChain spend to date from the Billing console or cost export, then review the configuration and cost estimate against that spend. Human approval and a registered script/environment are required before launch.
BLOCKED-ON OWNER: Human architect, for spend-to-date evidence and approval; infra-engineer for any later infrastructure/script work.
BLOCKED-ON EVIDENCE: Billing data is unavailable in this environment; `docs/agents.md` section 8 says the approved-script and environment registries are empty.
NEXT GATE: Finish local implementation, validation, and independent review. Then verify incurred spend and present an approval-ready paid-run plan; no resource may be launched before approval.
```
