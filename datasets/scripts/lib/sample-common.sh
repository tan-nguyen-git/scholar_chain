# shellcheck shell=bash
# Shared helpers for datasets/scripts/fetch-*-sample.sh (owner: dataset-engineer, stage S03).
# This file is sourced, never executed. Compatible with bash 3.2 (macOS default).
#
# Safety contract of every fetch-*-sample.sh script:
#   - Default mode fetches at most the script's MAX_RECORDS records, each response at most
#     MAX_FILE_BYTES (curl --max-filesize plus a post-download size check), with a total cap of
#     MAX_TOTAL_BYTES and a per-request timeout (curl --max-time).
#   - A full snapshot is never fetched. `--full` only prints the official full-snapshot command and
#     exits 2.
#   - `--dry-run` prints the planned URLs and performs no network access.
#   - `--offline-check` verifies the existing samples against checksums.sha256 with no network
#     access.
#   - Idempotent: a sample file that exists and matches its recorded SHA-256 is skipped (no
#     request). A sample whose recorded SHA-256 differs from the local file or from a re-fetch is
#     FAILED (exit 3) and nothing is overwritten (role law 3).
#   - Writes go to a temporary file in the destination directory and are moved into place.
#   - Environment variable SCHOLARCHAIN_FORBID_NETWORK=1 makes any fetch attempt exit 97 before
#     curl runs. The validation tests set it.
#   - No credential is read or written. The only optional input is SCHOLARCHAIN_CONTACT_MAILTO,
#     a contact address for the polite pools of OpenAlex and Crossref. It has no default, and it is
#     redacted from every printed URL.

SC_EXIT_FAILED=3
SC_EXIT_NETWORK_FORBIDDEN=97
SC_EXIT_REFUSED=2

SC_USER_AGENT="ScholarChain-dataset-sampler/1.0 (bounded sample fetch)"
SC_CONNECT_TIMEOUT_SECONDS=15
SC_TOTAL_BYTES=0
SC_FETCH_COUNT=0
SC_TMP_FILES=""

# Largest sample file accepted in datasets/samples (the validation tests use the same cap).
SC_MAX_SAMPLE_FILE_BYTES=524288

sc_die() {
  local code="$1"
  shift
  echo "ERROR: $*" >&2
  exit "$code"
}

sc_log() {
  echo "[$SC_DATASET] $*"
}

# Prints a URL with the contact address replaced by a placeholder.
sc_redact() {
  echo "$1" | sed -E 's/(mailto=)[^&]*/\1<redacted>/g'
}

sc_sha256() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  elif command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    sc_die 1 "neither shasum nor sha256sum is available"
  fi
}

sc_md5() {
  if command -v md5 >/dev/null 2>&1; then
    md5 -q "$1"
  elif command -v md5sum >/dev/null 2>&1; then
    md5sum "$1" | awk '{print $1}'
  else
    sc_die 1 "neither md5 nor md5sum is available"
  fi
}

sc_size() {
  wc -c <"$1" | tr -d ' '
}

sc_now_utc() {
  date -u +%Y-%m-%dT%H:%M:%SZ
}

sc_tmpfile() {
  local f
  f="$(mktemp "${TMPDIR:-/tmp}/scholarchain-sample.XXXXXX")"
  SC_TMP_FILES="$SC_TMP_FILES $f"
  echo "$f"
}

sc_cleanup() {
  local f
  for f in $SC_TMP_FILES; do
    [ -f "$f" ] && rm -f "$f"
  done
  return 0
}

# sc_init <dataset-id>: sets paths and traps. Called by every script after its constants.
sc_init() {
  SC_DATASET="$1"
  SC_REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
  # SCHOLARCHAIN_SAMPLES_ROOT (optional, used by the validation tests) points the script at a
  # copy of datasets/samples, so failure paths are exercised without touching the repository.
  SC_DIR="${SCHOLARCHAIN_SAMPLES_ROOT:-$SC_REPO_ROOT/datasets/samples}/$SC_DATASET"
  SC_CHECKSUMS="$SC_DIR/checksums.sha256"
  SC_SOURCES="$SC_DIR/sources.tsv"
  trap sc_cleanup EXIT
}

sc_parse_mode() {
  SC_MODE="fetch"
  if [ "$#" -gt 1 ]; then
    sc_die "$SC_EXIT_REFUSED" "at most one mode flag is accepted, got: $*"
  fi
  case "${1:-}" in
    "") SC_MODE="fetch" ;;
    --dry-run) SC_MODE="dry-run" ;;
    --offline-check) SC_MODE="offline-check" ;;
    --full) SC_MODE="full" ;;
    -h | --help) SC_MODE="help" ;;
    *) sc_die "$SC_EXIT_REFUSED" "unknown argument: $1 (use --help)" ;;
  esac
}

sc_usage() {
  cat <<EOF
Usage: $(basename "$0") [--dry-run | --offline-check | --full | --help]
  (no flag)        bounded sample fetch: at most $MAX_RECORDS records, $MAX_FILE_BYTES bytes per
                   response, $MAX_TOTAL_BYTES bytes in total, $MAX_TIME_SECONDS s per request
  --dry-run        print planned URLs; no network access
  --offline-check  verify datasets/samples/$SC_DATASET against checksums.sha256; no network access
  --full           print the official full-snapshot command and exit 2; never downloads it
EOF
}

# sc_fetch <url> <out-file> <max-bytes> [extra curl args...]
# The only function in datasets/scripts that performs network access.
sc_fetch() {
  local url="$1" out="$2" max_bytes="$3"
  shift 3
  if [ "${SCHOLARCHAIN_FORBID_NETWORK:-0}" = "1" ]; then
    echo "NETWORK FORBIDDEN: refusing to fetch $(sc_redact "$url")" >&2
    exit "$SC_EXIT_NETWORK_FORBIDDEN"
  fi
  case "$url" in
    https://*) ;;
    *) sc_die "$SC_EXIT_REFUSED" "refusing non-https URL: $(sc_redact "$url")" ;;
  esac
  if [ "$SC_FETCH_COUNT" -ge "$MAX_REQUESTS" ]; then
    sc_die "$SC_EXIT_REFUSED" "request cap MAX_REQUESTS=$MAX_REQUESTS reached"
  fi
  SC_FETCH_COUNT=$((SC_FETCH_COUNT + 1))
  local code
  if ! code="$(curl -sS --proto '=https' --max-filesize "$max_bytes" \
    --max-time "$MAX_TIME_SECONDS" --connect-timeout "$SC_CONNECT_TIMEOUT_SECONDS" \
    -A "$SC_USER_AGENT" -o "$out" -w '%{http_code}' "$@" "$url")"; then
    sc_die 1 "curl failed for $(sc_redact "$url")"
  fi
  SC_LAST_HTTP_CODE="$code"
  local size
  size="$(sc_size "$out")"
  if [ "$size" -gt "$max_bytes" ]; then
    sc_die "$SC_EXIT_REFUSED" "response of $size bytes exceeds cap $max_bytes: $(sc_redact "$url")"
  fi
  SC_TOTAL_BYTES=$((SC_TOTAL_BYTES + size))
  if [ "$SC_TOTAL_BYTES" -gt "$MAX_TOTAL_BYTES" ]; then
    sc_die "$SC_EXIT_REFUSED" "total downloaded bytes $SC_TOTAL_BYTES exceed MAX_TOTAL_BYTES=$MAX_TOTAL_BYTES"
  fi
  sc_log "fetched $size bytes, HTTP $code: $(sc_redact "$url")"
}

# sc_expect_http <expected-code> <url>: fails unless the last response had the expected status.
# A bot-protection challenge (for example HTTP 202 with an HTML page) is a failure, not a sample.
sc_expect_http() {
  if [ "$SC_LAST_HTTP_CODE" != "$1" ]; then
    sc_die 1 "expected HTTP $1, got HTTP $SC_LAST_HTTP_CODE: $(sc_redact "$2"). Not saved. If this is a bot challenge, record it as unresolved; do not work around it."
  fi
}

sc_recorded_sha() {
  [ -f "$SC_CHECKSUMS" ] || return 0
  awk -v f="$1" '$2 == f { print $1 }' "$SC_CHECKSUMS"
}

# sc_needs_fetch <file-name>: returns 0 when the file is missing (fetch it), 1 when it exists and
# matches its recorded SHA-256 (skip). Exits FAILED when it exists but is unrecorded or differs.
sc_needs_fetch() {
  local name="$1" path="$SC_DIR/$1" recorded actual
  recorded="$(sc_recorded_sha "$name")"
  if [ ! -f "$path" ]; then
    return 0
  fi
  if [ -z "$recorded" ]; then
    sc_die "$SC_EXIT_FAILED" "FAILED: $name exists but has no entry in checksums.sha256; not overwritten"
  fi
  actual="$(sc_sha256 "$path")"
  if [ "$actual" != "$recorded" ]; then
    sc_die "$SC_EXIT_FAILED" "FAILED: $name has SHA-256 $actual, recorded $recorded; not overwritten"
  fi
  sc_log "skip $name (present, SHA-256 matches)"
  return 1
}

# Rewrites a metadata file atomically: copies it, appends one line, sorts, moves into place.
sc_append_sorted() {
  local file="$1" line="$2" header="${3:-}" tmp
  tmp="$SC_DIR/.$(basename "$file").tmp.$$"
  SC_TMP_FILES="$SC_TMP_FILES $tmp"
  {
    if [ -n "$header" ]; then echo "$header"; fi
    if [ -f "$file" ]; then
      if [ -n "$header" ]; then tail -n +2 "$file"; else cat "$file"; fi
    fi
    echo "$line"
  } >"$tmp.body"
  SC_TMP_FILES="$SC_TMP_FILES $tmp.body"
  if [ -n "$header" ]; then
    { head -n 1 "$tmp.body"; tail -n +2 "$tmp.body" | LC_ALL=C sort; } >"$tmp"
  else
    LC_ALL=C sort "$tmp.body" >"$tmp"
  fi
  mv -f "$tmp" "$file"
}

# sc_install <tmp-file> <file-name> <source-url> <license-or-terms-basis>
# Moves a fetched sample into place, then records its SHA-256 and source. FAILED on a mismatch with
# an existing record.
sc_install() {
  local tmp="$1" name="$2" url="$3" basis="$4" sha recorded size staged
  size="$(sc_size "$tmp")"
  if [ "$size" -gt "$SC_MAX_SAMPLE_FILE_BYTES" ]; then
    sc_die "$SC_EXIT_REFUSED" "$name is $size bytes, above the sample cap $SC_MAX_SAMPLE_FILE_BYTES"
  fi
  sha="$(sc_sha256 "$tmp")"
  recorded="$(sc_recorded_sha "$name")"
  if [ -n "$recorded" ] && [ "$recorded" != "$sha" ]; then
    sc_die "$SC_EXIT_FAILED" "FAILED: re-fetched $name has SHA-256 $sha, recorded $recorded; not installed"
  fi
  mkdir -p "$SC_DIR"
  staged="$SC_DIR/.$name.tmp.$$"
  SC_TMP_FILES="$SC_TMP_FILES $staged"
  cp "$tmp" "$staged"
  chmod 0644 "$staged"
  mv -f "$staged" "$SC_DIR/$name"
  if [ -z "$recorded" ]; then
    sc_append_sorted "$SC_CHECKSUMS" "$sha  $name"
    sc_append_sorted "$SC_SOURCES" \
      "$(printf '%s\t%s\t%s\t%s\t%s' "$name" "$(sc_redact "$url")" "$(sc_now_utc)" "$basis" "REAL_SOURCE_SAMPLE")" \
      "$(printf 'file\tsource_url\tretrieved_utc\tlicense_or_terms\tclassification')"
  fi
  sc_log "installed $name ($size bytes, sha256 $sha)"
}

# sc_offline_check: verifies every recorded sample, every file's record, and the size cap.
sc_offline_check() {
  local failures=0 name recorded actual f base count=0
  if [ ! -f "$SC_CHECKSUMS" ]; then
    sc_die 1 "offline-check: $SC_CHECKSUMS is missing"
  fi
  while read -r recorded name; do
    [ -n "$name" ] || continue
    count=$((count + 1))
    if [ ! -f "$SC_DIR/$name" ]; then
      echo "MISSING $name" >&2
      failures=$((failures + 1))
      continue
    fi
    actual="$(sc_sha256 "$SC_DIR/$name")"
    if [ "$actual" != "$recorded" ]; then
      echo "MISMATCH $name sha256 $actual recorded $recorded" >&2
      failures=$((failures + 1))
    fi
    if [ "$(sc_size "$SC_DIR/$name")" -gt "$SC_MAX_SAMPLE_FILE_BYTES" ]; then
      echo "OVERSIZE $name" >&2
      failures=$((failures + 1))
    fi
    if ! awk -F '\t' -v f="$name" 'NR > 1 && $1 == f && $5 == "REAL_SOURCE_SAMPLE" { found = 1 } END { exit !found }' "$SC_SOURCES"; then
      echo "NO-SOURCE-ROW $name" >&2
      failures=$((failures + 1))
    fi
  done <"$SC_CHECKSUMS"
  for f in "$SC_DIR"/*; do
    base="$(basename "$f")"
    case "$base" in
      checksums.sha256 | sources.tsv | SAMPLES.md) continue ;;
    esac
    if [ -z "$(sc_recorded_sha "$base")" ]; then
      echo "UNRECORDED $base" >&2
      failures=$((failures + 1))
    fi
  done
  if [ "$count" -eq 0 ]; then
    echo "EMPTY checksums.sha256" >&2
    failures=$((failures + 1))
  fi
  if [ "$failures" -gt 0 ]; then
    echo "offline-check FAILED for $SC_DATASET: $failures problem(s)" >&2
    return 1
  fi
  echo "offline-check OK for $SC_DATASET: $count file(s) match checksums.sha256"
}

# sc_print_full_snapshot <command...>: prints the full-snapshot command. Never runs it.
sc_print_full_snapshot() {
  echo "REFUSED: this script never downloads a full snapshot."
  echo "The official full-snapshot command, for a human to run after cost and storage approval:"
  echo "  $*"
  exit "$SC_EXIT_REFUSED"
}
