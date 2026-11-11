#!/bin/bash
# Checks how /bin/bash ends a quoted heredoc, using only harmless echo commands.
d=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-JxRhg3/a5e37d12-8fa5-4965-93cb-229fc22e5337/scratchpad/probes/hd
mkdir -p "$d"
run() { # $1 = name, $2 = script text
  printf '%s' "$2" > "$d/$1.sh"
  out=$(cd "$d" && /bin/bash "$d/$1.sh" 2>&1)
  printf '%-22s stdout/stderr=[%s] body=[%s]\n' "$1" "$(printf '%s' "$out" | tr '\n' '|')" "$(tr '\n\r' '|^' < "$d/$1.txt" 2>/dev/null)"
}
run cr-terminator   "$(printf "cat > $d/cr-terminator.txt <<'EOF'\nhi\nEOF\r\necho EXECUTED\nEOF\n")"
run space-terminator "$(printf "cat > $d/space-terminator.txt <<'EOF'\nhi\nEOF \necho EXECUTED\nEOF\n")"
run early-terminator "$(printf "cat > $d/early-terminator.txt <<'EOF'\nhi\nEOF\necho EXECUTED\nEOF\n")"
run quoted-no-expand "$(printf "cat > $d/quoted-no-expand.txt <<'EOF'\n\$(echo EXECUTED) \`echo EXECUTED\`\nEOF\n")"
run dquoted-no-expand "$(printf "cat > $d/dquoted-no-expand.txt <<\"EOF\"\n\$(echo EXECUTED)\nEOF\n")"
run no-terminator    "$(printf "cat > $d/no-terminator.txt <<'EOF'\nhi\necho EXECUTED\n")"
run tab-terminator   "$(printf "cat > $d/tab-terminator.txt <<'EOF'\nhi\n\tEOF\necho EXECUTED\nEOF\n")"
