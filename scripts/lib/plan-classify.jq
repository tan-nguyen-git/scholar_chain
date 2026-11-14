# ScholarChain plan classifier: the ONE definition of "stateful" and of the
# plan refusal rules, shared by scripts/plan.sh, scripts/deploy.sh and
# scripts/cleanup.sh (repair 1: S6-07, S3-9, P8-07; human decisions D3, D4,
# D5). Owner: infra-engineer. Read-only: it only reads JSON on stdin.
#
# Arguments (all required; pass "" when unused):
#   --arg mode            regex | summary
#   --arg neptune_token   Neptune cluster identifier the human approved for
#                         deletion (the Neptune off procedure), or ""
#   --arg vector_token    vector bucket name the human approved for an index
#                         or bucket rebuild, or ""
#
# mode regex   (use with jq -n): prints the alternation of stateful resource
#              types, for example to grep `terraform state list` addresses.
# mode summary (stdin: `terraform show -json <plan>`): prints one line per
#              fact:
#   COUNTS create=<n> update=<n> delete=<n> replace=<n> forget=<n>
#   TERRAFORM-STYLE Plan: <a> to add, <c> to change, <d> to destroy[, <f> to forget].
#                   (the ", to forget" part appears only when a removed block
#                   forgets a resource; whether Terraform prints the same
#                   wording is UNVERIFIED offline)
#   STATEFUL-APPROVED <address> actions=<a> category=<c>
#   STATEFUL-REFUSED <address> actions=<a> category=<c>
#   NEPTUNE-DELETION-PROTECTED <address>   (a delete of a cluster whose
#                                           deletion protection is still on:
#                                           the apply would fail part-way)
#   APPROVAL-UNUSED neptune|vectors        (a token was given but the plan
#                                           deletes nothing it covers)
#   PROTECTION-REMOVED <address> actions=<a>   (a CloudWatch alarm is deleted
#                                           without being recreated: a notice,
#                                           not a refusal, because alarms leave
#                                           with their feature switch; the human
#                                           reads it. Only alarms reach this
#                                           line: a budget or EBS encryption
#                                           default delete is STATEFUL-REFUSED,
#                                           category other; Phase 13, F3)
#   SECURITY-CHANGE <address> actions=<a>
#   HIGH-COST <address> actions=<a>
#   REFUSE-COUNT <n>                       (STATEFUL-REFUSED plus
#                                           NEPTUNE-DELETION-PROTECTED lines)
#
# Stateful: losing or replacing the resource loses data, evidence or a
# protection. The USD 25 budget and the account-wide EBS encryption default are
# listed because losing them removes a protection; CloudWatch alarms are
# handled as PROTECTION-REMOVED notices instead (round 4, B-04), because an
# alarm is legitimately deleted with its feature switch and there is no
# approval path for the "other" category. The S3 bucket sub-resources are included because destroying
# them strips the bucket's public-access block, policy, encryption,
# versioning or lifecycle (S3-3). Categories: "neptune" (module.neptune.*,
# allowed only with neptune_token equal to the cluster identifier in the
# plan), "vectors" (module.vectors.*, allowed only with vector_token equal to
# the vector bucket name in the plan), "other" (never allowed here; whole-
# environment deletion goes through scripts/cleanup.sh).

def stateful_types:
  "aws_(s3_bucket|s3_bucket_[a-z_]+|s3vectors_vector_bucket|s3vectors_index|s3vectors_vector_bucket_policy|dynamodb_table|neptune_cluster|neptune_cluster_instance|kms_key|ecr_repository|secretsmanager_secret|cloudwatch_log_group|sqs_queue|budgets_budget|ebs_encryption_by_default)";

def is_stateful: test("^" + stateful_types + "$");
# Round 4 (B-05): also default security groups, routes, subnets, VPC endpoints,
# ECS task definitions and services (roles, secret ARNs, public IP), S3 ACL
# ownership controls, EMR clusters and Neptune clusters (attached roles).
def is_security: test("^aws_(iam_|kms_|secretsmanager_|security_group|vpc_security_group|default_security_group|route|subnet|vpc_endpoint|ecs_task_definition|ecs_service|s3_bucket_policy|s3_bucket_public_access_block|s3_bucket_ownership_controls|ecr_repository_policy|s3vectors_vector_bucket_policy|emr_cluster|neptune_cluster)");
def is_protection: test("^aws_cloudwatch_metric_alarm$");
def is_costly: test("^aws_(emr_cluster|emr_instance_group|neptune_cluster|neptune_cluster_instance|vpc_endpoint|ecs_service|nat_gateway|eip)$");
def has_delete: (.change.actions | index("delete")) != null;
def is_replace: (.change.actions | index("delete")) != null and (.change.actions | index("create")) != null;
def category:
  if (.address | startswith("module.neptune.")) then "neptune"
  elif (.address | startswith("module.vectors.")) then "vectors"
  else "other" end;
def acts: .change.actions | join("+");

if $mode == "regex" then
  stateful_types
else
  ([.resource_changes[]?]) as $rc
  | ([$rc[] | select(has_delete and (.type == "aws_neptune_cluster" or .type == "aws_neptune_cluster_instance"))
      | .change.before.cluster_identifier // ""]) as $nids
  | ([$rc[] | select(has_delete and (.type == "aws_s3vectors_vector_bucket" or .type == "aws_s3vectors_index"))
      | .change.before.vector_bucket_name // ""]) as $vids
  | ($neptune_token != "" and ($nids | length) > 0 and all($nids[]; . == $neptune_token)) as $nep_ok
  | ($vector_token != "" and ($vids | length) > 0 and all($vids[]; . == $vector_token)) as $vec_ok
  | ([$rc[] | select(.change.actions == ["create"])] | length) as $add
  | ([$rc[] | select(.change.actions == ["update"])] | length) as $chg
  | ([$rc[] | select(.change.actions == ["delete"])] | length) as $del
  | ([$rc[] | select(is_replace)] | length) as $rep
  | ([$rc[] | select((.change.actions | index("forget")) != null)] | length) as $fgt
  | ([$rc[] | select(has_delete and (.type | is_stateful))
      | . + {allowed: ((category == "neptune" and $nep_ok) or (category == "vectors" and $vec_ok))}]) as $st
  | ([$rc[] | select(has_delete and .type == "aws_neptune_cluster" and (.change.before.deletion_protection // false) == true)]) as $prot
  | "COUNTS create=\($add) update=\($chg) delete=\($del) replace=\($rep) forget=\($fgt)",
    "TERRAFORM-STYLE Plan: \($add + $rep) to add, \($chg) to change, \($del + $rep) to destroy\(if $fgt > 0 then ", \($fgt) to forget" else "" end).",
    ($st[] | if .allowed then "STATEFUL-APPROVED \(.address) actions=\(acts) category=\(category)"
             else "STATEFUL-REFUSED \(.address) actions=\(acts) category=\(category)" end),
    ($prot[] | "NEPTUNE-DELETION-PROTECTED \(.address)"),
    (if $neptune_token != "" and ($nids | length) == 0 then "APPROVAL-UNUSED neptune" else empty end),
    (if $vector_token != "" and ($vids | length) == 0 then "APPROVAL-UNUSED vectors" else empty end),
    ($rc[] | select(.change.actions == ["delete"] and (.type | is_protection))
      | "PROTECTION-REMOVED \(.address) actions=\(acts)"),
    ($rc[] | select(.change.actions != ["no-op"] and .change.actions != ["read"] and (.type | is_security))
      | "SECURITY-CHANGE \(.address) actions=\(acts)"),
    ($rc[] | select(.change.actions != ["no-op"] and .change.actions != ["read"] and (.type | is_costly))
      | "HIGH-COST \(.address) actions=\(acts)"),
    "REFUSE-COUNT \(([$st[] | select(.allowed | not)] | length) + ($prot | length))"
end
