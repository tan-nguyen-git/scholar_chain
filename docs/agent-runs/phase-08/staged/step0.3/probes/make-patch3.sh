#!/bin/bash
# Prints the step 0.3 patch to stdout (writes nothing). Four staged files diffed against HEAD
# (identical to the working tree for those four), then the working-tree change of
# .claude/hooks/format-scala.sh against HEAD, unchanged (R3).
st=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-JxRhg3/a5e37d12-8fa5-4965-93cb-229fc22e5337/scratchpad/v3/staged
repo=/Users/roserobot456/Projects/scholar_chain
cd "$repo" || exit 1
for pair in ".claude/hooks/guard-dangerous.sh:guard-dangerous.sh" ".claude/hooks/verify-tests-ran.sh:verify-tests-ran.sh" "docs/agents.md:agents.md" "CLAUDE.md:CLAUDE.md"; do
  rel="${pair%%:*}"; staged="${pair#*:}"
  git show "HEAD:$rel" | diff -u --label "a/$rel" --label "b/$rel" - "$st/$staged"
done
git diff --no-color HEAD -- .claude/hooks/format-scala.sh
exit 0
