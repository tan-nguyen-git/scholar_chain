# D20 cleanup evidence: before-state inventory (PARTIAL)

Stage S19, documentation-engineer, 2026-11-30. Inventory taken at UTC 2026-11-30T18:30:18Z, region `us-east-2`, git commit `e9817d06925e8e17118206d1534f861e34a1b481`. The account number is masked as `<account>` and stays masked.

## 1. Status, stated plainly

- This is a BEFORE-state inventory only.
- No cleanup was executed. No `terraform destroy`, no `scripts/cleanup.sh` run, and no other deletion took place for this record. Agents cannot run destroy; the human does (`docs/agents.md` section 7).
- There is NO after-cleanup inventory. Specification deliverable D20 ("before and after") is therefore PARTIALLY met: before-state DONE, after-state NOT DONE.
- This record states no cost figure. None was observed here. S3 bucket names carry a name suffix that is not a new claim; it appears in earlier documents.

## 2. How the inventory was taken (OBSERVED)

The human-run, read-only script in appendix B (list and describe calls only, no create, delete, put or secret-value call) was run with the read-only profile `scholarchain-readonly`. Its raw output is appendix A, copied verbatim and already masked. Separately, the orchestrator observed with `aws ecs describe-services` that the ECS service `scholarchain-course-services` has status ACTIVE, desiredCount 0, runningCount 0.

## 3. Summary of what the output shows (OBSERVED)

Counts below were made from the appendix A text.

| Group | Observed in the output |
|---|---|
| Tagged resources (`Project=scholarchain`), section 1 | 112 ARN lines in the file (the work order said 113; I counted 112 and report the difference, cause not known). By service: ec2 41 (of which 21 security-group rules), ecs 23 (1 cluster, 1 service, 21 task-definition revisions), elasticmapreduce 12, dynamodb 9, cloudwatch 6 (alarms), s3vectors 6 (1 bucket, 5 indexes), s3 5, secretsmanager 3, sqs 2, logs 2, ecr 1, kms 1, states 1 |
| S3 buckets | 5: curated, emrlogs, graph, rag, raw |
| DynamoDB tables | 9: analytics, artifact-registry, entity-link-cache, evidence-bundle, evidence-index, idempotency, query-job, query-session, run-ledger |
| ECS and ECR | 1 ECS cluster `scholarchain-course`; 1 ECR repository `scholarchain-course-services`; service desiredCount 0, runningCount 0 |
| EMR | Section 5 (active clusters) printed nothing: no active cluster. 12 cluster ids appear in the tag listing; the work order states they are terminated (the listing itself shows ids only, not states) |
| Neptune | Section 6 printed nothing: no Neptune cluster |
| Hourly-billing network items | Two gateway VPC endpoints, `dynamodb` and `s3`, state `available`. NAT gateway, Elastic IP and load balancer calls printed nothing |
| S3 Vectors | 1 vector bucket, 5 indexes in the tag listing (the vector bucket itself and 5 `index/` ARNs; 6 s3vectors lines in total) |
| Secrets Manager | 3 secret names (`services-query-token`, `voyage-api-key`, `anthropic-api-key`). Names only; no value was read |
| KMS | 1 alias, `alias/scholarchain-course` |
| CloudWatch log groups | 2: `/scholarchain/course/ecs/services`, `/scholarchain/course/states/bounded-pipeline` |

Not covered by this inventory (limits, OBSERVED from the script text): the tag listing only shows resources carrying the tag `Project=scholarchain`; untagged resources are visible only through the per-service sections that exist (sections 2 to 10). IAM roles, ECS tasks, Step Functions executions, SQS queue listings and EC2 instances were not listed by section; whether any exist beyond what the tag listing shows is NOT KNOWN.

## 4. Why each group still exists (retained-state explanation)

Observation and reason are kept apart. Every reason below is INFERRED unless it says OBSERVED.

| Resource group | Observation | Reason it still exists |
|---|---|---|
| Base environment (VPC, subnets, route tables, security groups, S3, DynamoDB, ECS cluster and service, ECR, KMS, secrets, SQS, alarms, state machine, log groups, vector bucket) | OBSERVED present | INFERRED: the environment was kept so that the deployed system and its evidence stay inspectable. No destroy or cleanup was run (OBSERVED in the record from the human work order: none executed) |
| ECS service | OBSERVED desiredCount 0, runningCount 0 | INFERRED: the service is parked at zero tasks so that no task runs; `docs/agents.md` section 8 says `services_desired_count` stays 0 until the human fills the secrets. Whether the 0 was set for that reason is not observed |
| EMR clusters (12 ids) | OBSERVED no active cluster | INFERRED: the clusters ended by termination, as earlier documents record (auto-termination policy, `docs/agents.md` section 8, and Phase 15 window teardown). The ids remain in the tag listing as terminated records; this inventory did not read their states |
| Neptune | OBSERVED none | INFERRED: the `enable_neptune` flag stays false unless the human approves a window (`docs/agents.md` section 8) |
| NAT gateway, Elastic IP, load balancer | OBSERVED none | INFERRED: not created by the course environment design, or already removed; which is not known |
| Gateway VPC endpoints (dynamodb, s3) | OBSERVED present | The work order calls these free gateway endpoints; this record does not verify the price. INFERRED: they are part of the base network |
| Secrets, KMS alias, log groups | OBSERVED present | INFERRED: part of the retained base environment |

## 5. Human-run path for a later cleanup (NOT RUN)

Nothing below was run for this record. It is the documented path, taken from `docs/agents.md` sections 7 and 8, and no step may be run by an agent except where the registry names the executor.

1. Human sets `cleanup_mode` true (only the human may; `docs/agents.md` section 8).
2. `scripts/cleanup.sh` steps 1 and 2, executed under the approvals of `docs/agents.md` section 8 (the script runs `terraform plan -destroy`, read-only, and never destroys). Step contents are described in the script header; they were not replayed here.
3. The human reviews the saved plan and applies it outside agent sessions (`docs/agents.md` section 7).
4. Re-run the appendix B script and save the output as the after-state inventory. That output does not exist yet.

## 6. What is still needed to close D20

- The after-cleanup inventory (step 4 above), and the human decision whether cleanup is wanted at all. Owner: human architect for the apply; documentation-engineer records the after output once supplied.

## Appendix A. Raw inventory output (verbatim, masked)

Source file: `/private/tmp/claude-501/-Users-roserobot456-Projects-scholar-chain/99d22901-2824-4c81-96a5-035b02911ea0/scratchpad/d20-before.txt` (outside the repository; this appendix is the repository copy).

```text
ScholarChain D20 inventory (read-only)
UTC time: 2026-11-30T18:30:18Z
Region: us-east-2
Git commit: e9817d06925e8e17118206d1534f861e34a1b481

===== 1 Tagged resources, Project=scholarchain (resourcegroupstaggingapi) =====
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0cbc3e61bc8883e8e
arn:aws:ecs:us-east-2:<account>:cluster/scholarchain-course
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:3
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-0076602SSP60ST42WDB
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-04672041CTG0LNKRG4LZ
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-08ad7eca97b73a056
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:4
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:5
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-0053892HHLSQS3T5P8A
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-artifact-registry
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-entity-link-cache
arn:aws:ec2:us-east-2:<account>:security-group/sg-0238ea35140ef8965
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:19
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-0085314LETSRFYM0I3T
arn:aws:s3:::scholarchain-course-emrlogs-tnguy387
arn:aws:s3vectors:us-east-2:<account>:bucket/scholarchain-course-vectors-tnguy387/index/topic-institution-summary-v1
arn:aws:states:us-east-2:<account>:stateMachine:scholarchain-course-bounded-pipeline
arn:aws:ec2:us-east-2:<account>:route-table/rtb-02740ae883ef25911
arn:aws:ec2:us-east-2:<account>:security-group/sg-0dd2d9187ed6aab8d
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0d14687bb90cb9e2d
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-011011622FTLBZAF31BC
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-query-job
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-analytics
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-08823697f6ad04233
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-09e1b4950c902bdc9
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0db41baa4e782796b
arn:aws:ecr:us-east-2:<account>:repository/scholarchain-course-services
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:12
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:16
arn:aws:s3vectors:us-east-2:<account>:bucket/scholarchain-course-vectors-tnguy387/index/collaboration-path-v1
arn:aws:secretsmanager:us-east-2:<account>:secret:scholarchain-course/services-query-token-wXbjTe
arn:aws:cloudwatch:us-east-2:<account>:alarm:scholarchain-course-ecs-cpu
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0ec9e9cb02af92119
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:14
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:2
arn:aws:sqs:us-east-2:<account>:scholarchain-course-run-events
arn:aws:cloudwatch:us-east-2:<account>:alarm:scholarchain-course-run-events-dlq-depth
arn:aws:ec2:us-east-2:<account>:internet-gateway/igw-0abf07fa17b3733e5
arn:aws:ec2:us-east-2:<account>:security-group/sg-038f56c6a529fc133
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0df5efea5970afd1f
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0aca4266a015f9bf6
arn:aws:ec2:us-east-2:<account>:subnet/subnet-09683de83a8de9a8b
arn:aws:ec2:us-east-2:<account>:subnet/subnet-03b68619b5b1c10c8
arn:aws:kms:us-east-2:<account>:key/efded1b0-eaa3-4aab-bd3d-400014c88cb2
arn:aws:ec2:us-east-2:<account>:security-group/sg-0039112e27f7faa11
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-04685881TJKWBI79ZAX0
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-01356583JRWL82KMILMO
arn:aws:s3:::scholarchain-course-rag-tnguy387
arn:aws:cloudwatch:us-east-2:<account>:alarm:scholarchain-course-ecs-memory
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-run-ledger
arn:aws:ec2:us-east-2:<account>:route-table/rtb-0977fc3cf5567c25c
arn:aws:ec2:us-east-2:<account>:security-group/sg-0749def97c3e9c6ca
arn:aws:ec2:us-east-2:<account>:subnet/subnet-023cb58311652bde9
arn:aws:ec2:us-east-2:<account>:vpc-endpoint/vpce-03b80c7fa7f0ce45f
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:21
arn:aws:ec2:us-east-2:<account>:route-table/rtb-0cc8560961c3da413
arn:aws:ec2:us-east-2:<account>:security-group/sg-0928a7684b0d779b2
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0789619410abe514c
arn:aws:ec2:us-east-2:<account>:subnet/subnet-05d7f9b08c276d63f
arn:aws:ec2:us-east-2:<account>:vpc/vpc-0dca8627a80129695
arn:aws:ecs:us-east-2:<account>:service/scholarchain-course/scholarchain-course-services
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:20
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-04931023JMLL06VIHIIY
arn:aws:s3:::scholarchain-course-curated-tnguy387
arn:aws:secretsmanager:us-east-2:<account>:secret:scholarchain-course/voyage-api-key-x87E7j
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-query-session
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-04737f6a270b91879
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0ec8ca64d3d1e8195
arn:aws:ec2:us-east-2:<account>:subnet/subnet-0fe762d67a64ffe09
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:17
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:18
arn:aws:logs:us-east-2:<account>:log-group:/scholarchain/course/ecs/services
arn:aws:cloudwatch:us-east-2:<account>:alarm:scholarchain-course-dynamodb-write-throttles
arn:aws:cloudwatch:us-east-2:<account>:alarm:scholarchain-course-pipeline-not-succeeded
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-idempotency
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-evidence-bundle
arn:aws:dynamodb:us-east-2:<account>:table/scholarchain-course-evidence-index
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-02414c354a8a75cb2
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:7
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:10
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:9
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-00850062D6L5GZ70WUM9
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-0492987LTCEYPBGM3ZZ
arn:aws:s3vectors:us-east-2:<account>:bucket/scholarchain-course-vectors-tnguy387/index/paper-abstract-v1
arn:aws:s3vectors:us-east-2:<account>:bucket/scholarchain-course-vectors-tnguy387/index/collaboration-community-v1
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-07028c0f3ee5697e7
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0822e85ace67f650f
arn:aws:ec2:us-east-2:<account>:subnet/subnet-0f98b97f33f566847
arn:aws:ec2:us-east-2:<account>:vpc-endpoint/vpce-05923759a548b12a0
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:1
arn:aws:s3:::scholarchain-course-graph-tnguy387
arn:aws:s3:::scholarchain-course-raw-tnguy387
arn:aws:s3vectors:us-east-2:<account>:bucket/scholarchain-course-vectors-tnguy387/index/researcher-profile-v1
arn:aws:secretsmanager:us-east-2:<account>:secret:scholarchain-course/anthropic-api-key-H6z62e
arn:aws:cloudwatch:us-east-2:<account>:alarm:scholarchain-course-dynamodb-read-throttles
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0edf128ddd7c7a2ff
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0c78d4fa5cd1a56b6
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0a9f7c4b43e6cd41d
arn:aws:s3vectors:us-east-2:<account>:bucket/scholarchain-course-vectors-tnguy387
arn:aws:sqs:us-east-2:<account>:scholarchain-course-run-events-dlq
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0a087f829f3e3f24e
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:6
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:11
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:15
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-04669483T1DVOL1CUP2P
arn:aws:ec2:us-east-2:<account>:security-group/sg-001091f7e396251b0
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-07423f503cc460f0e
arn:aws:ec2:us-east-2:<account>:security-group-rule/sgr-0cfbaaa450e76cd6e
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:8
arn:aws:ecs:us-east-2:<account>:task-definition/scholarchain-course-services:13
arn:aws:elasticmapreduce:us-east-2:<account>:cluster/j-050855112D883IXN38LU
arn:aws:logs:us-east-2:<account>:log-group:/scholarchain/course/states/bounded-pipeline

===== 2 S3 buckets whose name contains scholarchain =====
scholarchain-course-curated-tnguy387
scholarchain-course-emrlogs-tnguy387
scholarchain-course-graph-tnguy387
scholarchain-course-rag-tnguy387
scholarchain-course-raw-tnguy387

===== 3 DynamoDB tables =====
scholarchain-course-analytics	scholarchain-course-artifact-registry	scholarchain-course-entity-link-cache	scholarchain-course-evidence-bundle	scholarchain-course-evidence-index	scholarchain-course-idempotency	scholarchain-course-query-job	scholarchain-course-query-session	scholarchain-course-run-ledger

===== 4 ECS clusters and ECR repositories =====
arn:aws:ecs:us-east-2:<account>:cluster/scholarchain-course
scholarchain-course-services

===== 5 EMR clusters not terminated (ACTIVE states) =====
(empty above means no active cluster)

===== 6 Neptune clusters =====

===== 7 S3 Vectors buckets =====
scholarchain-course-vectors-tnguy387

===== 8 Network items that bill by the hour: VPC endpoints, NAT gateways, Elastic IPs, load balancers =====
vpce-03b80c7fa7f0ce45f	Gateway	com.amazonaws.us-east-2.dynamodb	available
vpce-05923759a548b12a0	Gateway	com.amazonaws.us-east-2.s3	available

===== 9 Secrets Manager secret NAMES (no values) =====
scholarchain-course/services-query-token	scholarchain-course/voyage-api-key	scholarchain-course/anthropic-api-key

===== 10 KMS aliases and CloudWatch log groups containing scholarchain =====
alias/scholarchain-course
/scholarchain/course/ecs/services	/scholarchain/course/states/bounded-pipeline

END OF INVENTORY
```

## Appendix B. Inventory script (verbatim)

Source file: `/private/tmp/claude-501/-Users-roserobot456-Projects-scholar-chain/99d22901-2824-4c81-96a5-035b02911ea0/scratchpad/d20-inventory.sh` (outside the repository).

```bash
#!/usr/bin/env bash
# D20 resource inventory: READ-ONLY aws list/describe calls only. No create,
# delete, put or secret-value call. Account numbers are masked in the output.
# Usage (in a terminal where AWS_PROFILE is already exported):
#   bash <this file> > <output file>
R=us-east-2
mask() { sed -E 's/[0-9]{12}/<account>/g'; }
sec() { printf '\n===== %s =====\n' "$1"; }
run() { "$@" 2>&1 | mask || true; }

echo "ScholarChain D20 inventory (read-only)"
echo "UTC time: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
echo "Region: $R"
echo "Git commit: $(git rev-parse HEAD 2>/dev/null)"

sec "1 Tagged resources, Project=scholarchain (resourcegroupstaggingapi)"
run aws resourcegroupstaggingapi get-resources --region $R --tag-filters Key=Project,Values=scholarchain --query 'ResourceTagMappingList[].ResourceARN' --output text | tr '\t' '\n'

sec "2 S3 buckets whose name contains scholarchain"
run aws s3api list-buckets --query "Buckets[?contains(Name,'scholarchain')].Name" --output text | tr '\t' '\n'

sec "3 DynamoDB tables"
run aws dynamodb list-tables --region $R --output text --query 'TableNames'

sec "4 ECS clusters and ECR repositories"
run aws ecs list-clusters --region $R --output text --query 'clusterArns'
run aws ecr describe-repositories --region $R --query 'repositories[].repositoryName' --output text

sec "5 EMR clusters not terminated (ACTIVE states)"
run aws emr list-clusters --region $R --active --query 'Clusters[].[Id,Name,Status.State]' --output text
echo "(empty above means no active cluster)"

sec "6 Neptune clusters"
run aws neptune describe-db-clusters --region $R --query 'DBClusters[].[DBClusterIdentifier,Status]' --output text

sec "7 S3 Vectors buckets"
run aws s3vectors list-vector-buckets --region $R --query 'vectorBuckets[].vectorBucketName' --output text

sec "8 Network items that bill by the hour: VPC endpoints, NAT gateways, Elastic IPs, load balancers"
run aws ec2 describe-vpc-endpoints --region $R --query 'VpcEndpoints[].[VpcEndpointId,VpcEndpointType,ServiceName,State]' --output text
run aws ec2 describe-nat-gateways --region $R --filter Name=state,Values=pending,available --query 'NatGateways[].[NatGatewayId,State]' --output text
run aws ec2 describe-addresses --region $R --query 'Addresses[].[AllocationId,AssociationId]' --output text
run aws elbv2 describe-load-balancers --region $R --query 'LoadBalancers[].[LoadBalancerName,State.Code]' --output text

sec "9 Secrets Manager secret NAMES (no values)"
run aws secretsmanager list-secrets --region $R --query 'SecretList[].Name' --output text

sec "10 KMS aliases and CloudWatch log groups containing scholarchain"
run aws kms list-aliases --region $R --query "Aliases[?contains(AliasName,'scholarchain')].AliasName" --output text
run aws logs describe-log-groups --region $R --query "logGroups[?contains(logGroupName,'scholarchain')].logGroupName" --output text

echo
echo "END OF INVENTORY"
```
