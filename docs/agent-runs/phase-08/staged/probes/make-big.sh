#!/bin/bash
# Builds two large probe inputs: a 4000-line inert data heredoc and a 4000-line non-heredoc command.
p=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-JxRhg3/a5e37d12-8fa5-4965-93cb-229fc22e5337/scratchpad/probes
body=$(for i in $(seq 1 4000); do printf '  val x%d = sys.env.get("K%d") // docs.aws.amazon.com\n' "$i" "$i"; done)
jq -cn --arg c "cat > /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/Big.scala <<'EOF'
object Big {
$body
}
EOF" '{id:"big-01-data-heredoc-4000", expect:"allow", agent:"rag-engineer", tool:"Bash", input:{command:$c}}' > "$p/big-cases.jsonl"
cmds=$(for i in $(seq 1 4000); do printf 'echo line%d >> /private/tmp/big.txt\n' "$i"; done)
jq -cn --arg c "$cmds" '{id:"big-02-plain-4000", expect:"allow", agent:"rag-engineer", tool:"Bash", input:{command:$c}}' >> "$p/big-cases.jsonl"
jq -cn --arg c "S=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-JxRhg3/a5e37d12-8fa5-4965-93cb-229fc22e5337/scratchpad; mkdir -p \$S/orig \$S/staged && cd /Users/roserobot456/Projects/scholar_chain && for f in .claude/hooks/guard-dangerous.sh .claude/hooks/verify-tests-ran.sh .claude/hooks/guard-write-scope.sh docs/agents.md CLAUDE.md; do b=\$(basename \$f); cp \$f \$S/orig/\$b; cp \$f \$S/staged/\$b; done; ls -l \$S/orig \$S/staged" '{id:"live-01-session-d9-block", expect:"block", agent:"factory-engineer", tool:"Bash", input:{command:$c}}' >> "$p/big-cases.jsonl"
wc -c "$p/big-cases.jsonl"
