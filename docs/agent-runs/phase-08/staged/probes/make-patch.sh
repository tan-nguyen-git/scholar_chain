#!/bin/bash
# Builds the step 0.1 patch: four staged files diffed against the tree. The installed
# format-scala.sh change is already in the working tree (git diff shows it) and is not repeated.
st=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-JxRhg3/a5e37d12-8fa5-4965-93cb-229fc22e5337/scratchpad/staged
repo=/Users/roserobot456/Projects/scholar_chain
out="$st/phase-08-step0.1.patch"
: > "$out"
for pair in ".claude/hooks/guard-dangerous.sh:guard-dangerous.sh" ".claude/hooks/verify-tests-ran.sh:verify-tests-ran.sh" "docs/agents.md:agents.md" "CLAUDE.md:CLAUDE.md"; do
  rel="${pair%%:*}"; staged="${pair#*:}"
  diff -u --label "a/$rel" --label "b/$rel" "$repo/$rel" "$st/$staged" >> "$out"
done
wc -l "$out"
cd "$repo" && git apply --check --verbose "$out" && echo "git apply --check: OK"
diff -u --label a/.claude/hooks/guard-dangerous.sh --label b/.claude/hooks/guard-dangerous.sh "$repo/.claude/hooks/guard-dangerous.sh" "$st/guard-dangerous.sh" | diffstat 2>/dev/null || true
shasum -a 256 "$out" "$st"/guard-dangerous.sh "$st"/verify-tests-ran.sh "$st"/agents.md "$st"/CLAUDE.md
