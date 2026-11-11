#!/bin/bash
# Step 0.2 probe (finding F2): how a quoted heredoc ends, and whether its body is expanded or
# executed, under /bin/bash and /bin/zsh. Only harmless echo commands are used. Output files are
# written to a probe directory in the scratchpad.
# Three runners per case:
#   bash-file : /bin/bash <case>.sh
#   zsh-file  : /bin/zsh <case>.sh
#   zsh-tool  : the Bash tool's observed wrapper shape, /bin/zsh -c 'source <snapshot>;
#               setopt NO_EXTENDED_GLOB NO_BARE_GLOB_QUAL; eval "<case text>" < /dev/null'
# A case "executed" when the word EXECUTED appears on stdout or stderr.
d="$1"
[ -n "$d" ] || { echo "usage: $0 <probe-dir>"; exit 64; }
mkdir -p "$d"
snap=$(ls -t "$HOME"/.claude/shell-snapshots/snapshot-zsh-*.sh 2>/dev/null | head -1)
echo "zsh snapshot used for zsh-tool: ${snap:-none}"
echo "bash: $(/bin/bash --version | head -1)"
echo "zsh:  $(/bin/zsh --version)"

run_one() { # $1 runner $2 case-file
  case "$1" in
    bash-file) (cd "$d" && /bin/bash "$2" 2>&1) ;;
    zsh-file) (cd "$d" && /bin/zsh "$2" 2>&1) ;;
    zsh-tool) (cd "$d" && /bin/zsh -c 'source "$1" 2>/dev/null || true; setopt NO_EXTENDED_GLOB NO_BARE_GLOB_QUAL 2>/dev/null || true; eval "$(cat "$2")" < /dev/null' _ "$snap" "$2" 2>&1) ;;
  esac
}

case_() { # $1 name, $2 printf format for the script text (OUT is replaced by the body file)
  local name="$1" f="$d/$1.sh" out="$d/$1.txt" r o ex body
  printf "$2" | sed "s#OUT#$out#g" > "$f"
  for r in bash-file zsh-file zsh-tool; do
    rm -f "$out"
    o=$(run_one "$r" "$f")
    case "$o" in *EXECUTED*) ex=EXECUTED ;; *) ex=inert ;; esac
    body=$(tr '\n\r\t\v\000' '|^>~@' < "$out" 2>/dev/null || echo "<no file>")
    printf '%-28s %-9s %-8s body=[%s] out=[%s]\n' "$name" "$r" "$ex" "$body" "$(printf '%s' "$o" | tr '\n\r' '|^' | cut -c1-120)"
  done
}

case_ cr-terminator          "cat > OUT <<'EOF'\nhi\nEOF\r\necho EXECUTED\nEOF\n"
case_ space-terminator       "cat > OUT <<'EOF'\nhi\nEOF \necho EXECUTED\nEOF\n"
case_ tab-terminator         "cat > OUT <<'EOF'\nhi\n\tEOF\necho EXECUTED\nEOF\n"
case_ lead-space-terminator  "cat > OUT <<'EOF'\nhi\n EOF\necho EXECUTED\nEOF\n"
case_ early-terminator       "cat > OUT <<'EOF'\nhi\nEOF\necho EXECUTED\nEOF\n"
case_ quoted-no-expand       "cat > OUT <<'EOF'\n\$(echo EXECUTED) \`echo EXECUTED\` \${PATH:+EXP}\nEOF\n"
case_ dquoted-no-expand      "cat > OUT <<\"EOF\"\n\$(echo EXECUTED) \`echo EXECUTED\`\nEOF\n"
case_ no-terminator          "cat > OUT <<'EOF'\nhi\necho EXECUTED\n"
case_ trailing-form2         "cat <<'EOF' > OUT\nhi\nEOF\necho EXECUTED\n"
case_ form2-inert            "cat <<'EOF' > OUT\nhi \$(echo EXECUTED)\nEOF\n"
case_ bsnl-quoted            "cat > OUT <<'EOF'\nhi \\\\\nEOF\necho EXECUTED\nEOF\n"
case_ cr-after-header-quote  "cat > OUT <<'EOF'\r\nhi\nEOF\r\necho EXECUTED\nEOF\n"
case_ cr-before-header-quote "cat > OUT <<\r'EOF'\nhi\n\rEOF\necho EXECUTED\nEOF\n"
case_ vt-after-header-quote  "cat > OUT <<'EOF'\v\nhi\nEOF\v\necho EXECUTED\nEOF\n"
case_ nul-terminator         "cat > OUT <<'EOF'\nhi\nEOF\000\necho EXECUTED\nEOF\n"
case_ here-string            "cat > OUT <<<'EOF'\necho EXECUTED\n"
case_ dash-tab-terminator    "cat > OUT <<-'EOF'\nhi\n\tEOF\necho EXECUTED\n"
case_ space-before-quote     "cat > OUT << 'EOF'\nhi \$(echo EXECUTED)\nEOF\n"
case_ terminator-no-newline  "cat > OUT <<'EOF'\nhi \$(echo EXECUTED)\nEOF"
case_ append-form            "cat >> OUT <<'EOF'\nhi \`echo EXECUTED\`\nEOF\n"
case_ trailing-blank-lines   "cat > OUT <<'EOF'\nhi\nEOF\n\n \t\n"
