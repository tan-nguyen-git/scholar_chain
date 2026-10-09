#!/bin/bash
# guard-write-scope.sh
# PreToolUse hook for Write, Edit, and MultiEdit.
#
# Enforces one writer per artifact. The OWNERS table below mirrors the owner assignments in docs/agents.md section 3.
# The two must agree. A change to either one is a constitutional change.
# The table is ordered. The first matching line wins, so specific carve-outs come first.
# A path that matches no line is unowned and passes this hook.
#
# Identity comes from the hook input field agent_type. This field name is UNVERIFIED until probe 7 confirms it.
# If agent_type is absent, the hook refuses only constitutional paths and the test marker.
# Exit 2 blocks the write and returns stderr to the agent. Exit 0 allows it.
set -u

deny() {
  echo "BLOCKED by guard-write-scope [$1]: $2" >&2
  echo "Route: $3" >&2
  echo "Next step: decline, return BLOCKED-ON with this message as evidence, and let the orchestrator route the change to the owner." >&2
  exit 2
}

if ! command -v jq >/dev/null 2>&1; then
  echo "BLOCKED by guard-write-scope: jq is not installed, so write ownership cannot be checked. Install jq and retry." >&2
  exit 2
fi

input=$(cat)
file=$(printf '%s' "$input" | jq -r '.tool_input.file_path // empty')
agent=$(printf '%s' "$input" | jq -r '.agent_type // empty')
[ -n "$file" ] || exit 0

# S1: secret-looking paths are refused for every agent, inside or outside the repository
SECRET_RE='(^|[^a-z0-9_])\.env([^a-z0-9_]|$)|\.env\.|\.tfstate|\.pem([^a-z0-9]|$)|\.p12([^a-z0-9]|$)|\.pfx([^a-z0-9]|$)|\.jks([^a-z0-9]|$)|\.key([^a-z0-9]|$)|id_rsa|id_ed25519|\.aws([^a-z0-9_]|$)|\.ssh([^a-z0-9_]|$)|(^|[^a-z0-9_])secrets/|\.netrc|(^|/)credentials([^a-z0-9]|$)|\.gnupg([^a-z0-9_]|$)|\.kube/config|\.docker/config'
flc=$(printf '%s' "$file" | tr '[:upper:]' '[:lower:]')
if printf '%s\n' "$flc" | grep -E -q -- "$SECRET_RE"; then
  deny "S1-secret-path" "$file looks like a secret, key, credential store, Terraform state, or secret directory" "No agent writes secret material. infra-engineer designs placeholders; the human architect handles secrets."
fi

project_dir="${CLAUDE_PROJECT_DIR:-$(pwd)}"
case "$file" in
  "$project_dir"/*) rel="${file#"$project_dir"/}" ;;
  /*) exit 0 ;;
  *) rel="$file" ;;
esac
rel="${rel#./}"

# Ordered ownership table. Format: owner|path-glob. First match wins.
owner=""
while IFS='|' read -r o p; do
  case "$rel" in
    $p) owner="$o"; break ;;
  esac
done <<'OWNERS'
sbt-markTestRun|.claude/.last-test-run
factory-engineer|CLAUDE.md
factory-engineer|docs/agents.md
factory-engineer|docs/agent-runs/README.md
human-architect|docs/agent-runs/*
factory-engineer|.claude/*
factory-engineer|.mcp.json
dependency-updater|project/dependency-ledger*
dependency-updater|reports/dependencies/*
build-engineer|build.sbt
build-engineer|project/*
build-engineer|.scalafmt.conf
build-engineer|.gitignore
build-engineer|packaging/*
build-engineer|Dockerfile*
build-engineer|docker-compose*
build-engineer|compose*
domain-engineer|modules/core/*
dataset-engineer|datasets/*
hadoop-engineer|modules/hadoop/*
entity-resolution-engineer|modules/entity-resolution/*
spark-engineer|modules/spark/*
storage-engineer|modules/storage/*
rag-engineer|modules/rag/*
rag-engineer|prompts/*
service-engineer|modules/services/*
test-engineer|tests/*
infra-engineer|infra/terraform/*
infra-engineer|scripts/*
infra-engineer|.github/workflows/*
deploy-engineer|reports/deployments/*
experiment-engineer|experiments/*
experiment-engineer|load-tests/*
experiment-engineer|reports/experiments/*
incident-responder|docs/incidents/*
documentation-engineer|README.md
documentation-engineer|docs/*
OWNERS

[ -n "$owner" ] || exit 0

# The test marker has no writer except sbt markTestRun.
if [ "$owner" = "sbt-markTestRun" ]; then
  deny "O3-test-marker" "$rel is written only by sbt markTestRun after tests pass" "build-engineer owns the markTestRun task. Run sbt check."
fi

if [ -n "$agent" ] && [ "$owner" = "$agent" ]; then
  exit 0
fi

if [ -z "$agent" ]; then
  # Identity absent: the orchestrator or an unidentified caller. Constitutional paths are refused.
  if [ "$owner" = "factory-engineer" ]; then
    deny "O2-constitutional" "$rel is constitutional and may be written only by factory-engineer after human ratification" "factory-engineer, through the orchestrator, after human ratification and a session restart."
  fi
  exit 0
fi

deny "O1-one-writer" "$rel is owned by $owner, and $agent must not write it" "$owner, through the orchestrator."
