#!/usr/bin/env bash
# Bounded, idempotent OpenAlex sample fetch (owner: dataset-engineer, stage S03).
#
# Source: the public OpenAlex API, used without an API key (shared free daily budget, observed
# 2026-11-04). Two requests at most:
#   works:   https://api.openalex.org/works?filter=doi:<d1>|<d2>|...&per-page=10
#   authors: https://api.openalex.org/authors?filter=orcid:<o1>|<o2>|...&per-page=10
# IDs: the fixed LINKED_DOIS and LINKED_ORCIDS lists in datasets/scripts/lib/linked-set.sh.
# The optional polite contact address comes from SCHOLARCHAIN_CONTACT_MAILTO (no default) and is
# never printed. No API key is read, requested or stored.
#
# Output: one file per record, the native OpenAlex object of `results[]`, keys sorted.
#   work-<doi with / as _>.json   minus abstract_inverted_index, referenced_works, related_works
#   author-<orcid>.json           a JSON array of every native author object whose orcid is <orcid>,
#                                 sorted by id (more than one element means OpenAlex holds split
#                                 profiles for that ORCID), each minus counts_by_year, x_concepts
#   and minus every object key matching /e-?mail/i.
#
# Usage: fetch-openalex-sample.sh [--dry-run | --offline-check | --full | --help]
set -euo pipefail

# ---- Safety caps (this script's own guards) -----------------------------------------------------
MAX_RECORDS=10           # hard cap on records per request (also the per-page value)
MAX_FILE_BYTES=2000000   # curl --max-filesize per response
MAX_TOTAL_BYTES=4000000  # cap on all bytes downloaded in one run
MAX_TIME_SECONDS=60      # curl --max-time per request
MAX_REQUESTS=2           # cap on requests in one run

API_BASE="https://api.openalex.org"
SAMPLE_RIGHTS_BASIS="CC0-1.0"
FULL_SNAPSHOT_COMMAND="aws s3 sync \"s3://openalex/data/jsonl\" \"openalex-snapshot/data/jsonl\" --no-sign-request   # release 2026-10-14: 755513952946 bytes compressed, 586176148 records (data/jsonl/manifest.json meta, observed 2026-11-04)"

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib/sample-common.sh
. "$HERE/lib/sample-common.sh"
# shellcheck source=lib/linked-set.sh
. "$HERE/lib/linked-set.sh"
sc_init openalex
sc_parse_mode "$@"

join_pipe() {
  echo "$1" | grep . | paste -s -d '|' - | sed 's/|/%7C/g'
}

with_mailto() {
  if [ -n "${SCHOLARCHAIN_CONTACT_MAILTO:-}" ]; then
    echo "$1&mailto=$SCHOLARCHAIN_CONTACT_MAILTO"
  else
    echo "$1"
  fi
}

WORKS_URL="$API_BASE/works?filter=doi:$(join_pipe "$LINKED_DOIS")&per-page=$MAX_RECORDS"
AUTHORS_URL="$API_BASE/authors?filter=orcid:$(join_pipe "$LINKED_ORCIDS")&per-page=$MAX_RECORDS"

n_works="$(echo "$LINKED_DOIS" | grep -c .)"
n_authors="$(echo "$LINKED_ORCIDS" | grep -c .)"
[ "$n_works" -le "$MAX_RECORDS" ] || sc_die "$SC_EXIT_REFUSED" "$n_works DOIs exceed MAX_RECORDS"
[ "$n_authors" -le "$MAX_RECORDS" ] || sc_die "$SC_EXIT_REFUSED" "$n_authors ORCIDs exceed MAX_RECORDS"

case "$SC_MODE" in
  help)
    sc_usage
    exit 0
    ;;
  full)
    sc_print_full_snapshot "$FULL_SNAPSHOT_COMMAND"
    ;;
  dry-run)
    sc_log "dry-run: no network access"
    sc_log "planned: GET $(sc_redact "$(with_mailto "$WORKS_URL")") -> work-<doi>.json x $n_works"
    sc_log "planned: GET $(sc_redact "$(with_mailto "$AUTHORS_URL")") -> author-<orcid>.json x $n_authors"
    exit 0
    ;;
  offline-check)
    sc_offline_check
    exit $?
    ;;
esac

command -v jq >/dev/null 2>&1 || sc_die 1 "jq is required"

DENY_EMAIL='walk(if type == "object" then with_entries(select(.key | test("e-?mail"; "i") | not)) else . end)'

# ---- Works ------------------------------------------------------------------------------------------
missing=0
for doi in $LINKED_DOIS; do
  if sc_needs_fetch "work-$(sc_doi_file "$doi").json"; then missing=$((missing + 1)); fi
done
if [ "$missing" -gt 0 ]; then
  raw="$(sc_tmpfile)"
  sc_fetch "$(with_mailto "$WORKS_URL")" "$raw" "$MAX_FILE_BYTES" -H "Accept: application/json"
  sc_expect_http 200 "$WORKS_URL"
  for doi in $LINKED_DOIS; do
    name="work-$(sc_doi_file "$doi").json"
    [ -f "$SC_DIR/$name" ] && continue
    lower="$(echo "$doi" | tr '[:upper:]' '[:lower:]')"
    count="$(jq --arg d "https://doi.org/$lower" '[.results[] | select((.doi // "" | ascii_downcase) == $d)] | length' "$raw")"
    [ "$count" = "1" ] || sc_die 1 "OpenAlex returned $count works for DOI $doi (expected 1)"
    one="$(sc_tmpfile)"
    jq -S --arg d "https://doi.org/$lower" \
      ".results[] | select((.doi // \"\" | ascii_downcase) == \$d)
        | del(.abstract_inverted_index, .referenced_works, .related_works) | $DENY_EMAIL" \
      "$raw" >"$one"
    sc_install "$one" "$name" "$API_BASE/works?filter=doi:$doi" "$SAMPLE_RIGHTS_BASIS"
  done
fi

# ---- Authors ----------------------------------------------------------------------------------------
missing=0
for orcid in $LINKED_ORCIDS; do
  if sc_needs_fetch "author-$orcid.json"; then missing=$((missing + 1)); fi
done
if [ "$missing" -gt 0 ]; then
  raw="$(sc_tmpfile)"
  sc_fetch "$(with_mailto "$AUTHORS_URL")" "$raw" "$MAX_FILE_BYTES" -H "Accept: application/json"
  sc_expect_http 200 "$AUTHORS_URL"
  for orcid in $LINKED_ORCIDS; do
    name="author-$orcid.json"
    [ -f "$SC_DIR/$name" ] && continue
    count="$(jq --arg o "https://orcid.org/$orcid" '[.results[] | select(.orcid == $o)] | length' "$raw")"
    [ "$count" -ge 1 ] || sc_die 1 "OpenAlex returned no author for ORCID $orcid"
    if [ "$count" -gt 1 ]; then
      sc_log "note: OpenAlex returned $count author profiles for ORCID $orcid (split profiles); all are kept"
    fi
    one="$(sc_tmpfile)"
    jq -S --arg o "https://orcid.org/$orcid" \
      "[.results[] | select(.orcid == \$o) | del(.counts_by_year, .x_concepts) | $DENY_EMAIL]
        | sort_by(.id)" \
      "$raw" >"$one"
    sc_install "$one" "$name" "$API_BASE/authors?filter=orcid:$orcid" "$SAMPLE_RIGHTS_BASIS"
  done
fi

sc_log "done: $SC_FETCH_COUNT request(s), $SC_TOTAL_BYTES byte(s) downloaded"
