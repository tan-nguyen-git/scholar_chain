#!/usr/bin/env bash
# Bounded, idempotent Crossref sample fetch (owner: dataset-engineer, stage S03).
#
# Source: the public Crossref REST API, one request per DOI: https://api.crossref.org/works/<doi>.
# No sign-up or token. The optional polite-pool contact address comes from the environment
# variable SCHOLARCHAIN_CONTACT_MAILTO (no default) and is never printed.
# DOIs: the fixed LINKED_DOIS list in datasets/scripts/lib/linked-set.sh (DOIs of the DBLP sample).
#
# Field reduction (deny-list, native response shape kept, keys sorted for stable checksums):
#   removed .message.abstract  (abstracts may be subject to publisher or author copyright)
#   removed .message.reference (large reference lists; not needed by the sample)
#   removed every object key matching /e-?mail/i (privacy)
#
# Usage: fetch-crossref-sample.sh [--dry-run | --offline-check | --full | --help]
set -euo pipefail

# ---- Safety caps (this script's own guards) -----------------------------------------------------
MAX_RECORDS=10           # hard cap on DOIs fetched
MAX_FILE_BYTES=2000000   # curl --max-filesize per response
MAX_TOTAL_BYTES=4000000  # cap on all bytes downloaded in one run
MAX_TIME_SECONDS=60      # curl --max-time per request
MAX_REQUESTS=10          # cap on requests in one run

API_BASE="https://api.crossref.org/works"
SAMPLE_RIGHTS_BASIS="Crossref metadata rights statement (not a named license)"
FULL_SNAPSHOT_COMMAND="Crossref March 2026 Public Data File (223.05GB listed on Academic Torrents, 208 GB compressed per the Crossref release blog): BitTorrent via https://doi.org/10.13003/nggf-vt1j , or the Requester Pays bucket documented at https://www.crossref.org/documentation/retrieve-metadata/bulk-downloads/ (the 2026 object key was NOT_YET_OBSERVED)"

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib/sample-common.sh
. "$HERE/lib/sample-common.sh"
# shellcheck source=lib/linked-set.sh
. "$HERE/lib/linked-set.sh"
sc_init crossref
sc_parse_mode "$@"

url_for() {
  local u="$API_BASE/$1"
  if [ -n "${SCHOLARCHAIN_CONTACT_MAILTO:-}" ]; then
    u="$u?mailto=$SCHOLARCHAIN_CONTACT_MAILTO"
  fi
  echo "$u"
}

n_records="$(echo "$LINKED_DOIS" | grep -c .)"
[ "$n_records" -le "$MAX_RECORDS" ] || sc_die "$SC_EXIT_REFUSED" "$n_records DOIs exceed MAX_RECORDS=$MAX_RECORDS"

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
    for doi in $LINKED_DOIS; do
      sc_log "planned: GET $(sc_redact "$(url_for "$doi")") -> $(sc_doi_file "$doi").json"
    done
    exit 0
    ;;
  offline-check)
    sc_offline_check
    exit $?
    ;;
esac

command -v jq >/dev/null 2>&1 || sc_die 1 "jq is required"

for doi in $LINKED_DOIS; do
  name="$(sc_doi_file "$doi").json"
  if sc_needs_fetch "$name"; then
    raw="$(sc_tmpfile)"
    reduced="$(sc_tmpfile)"
    url="$(url_for "$doi")"
    sc_fetch "$url" "$raw" "$MAX_FILE_BYTES" -H "Accept: application/json"
    sc_expect_http 200 "$url"
    got="$(jq -r '.message.DOI | ascii_downcase' "$raw")"
    [ "$got" = "$(echo "$doi" | tr '[:upper:]' '[:lower:]')" ] || sc_die 1 "Crossref returned DOI '$got' for '$doi'"
    jq -S 'del(.message.abstract, .message.reference)
      | walk(if type == "object" then with_entries(select(.key | test("e-?mail"; "i") | not)) else . end)' \
      "$raw" >"$reduced"
    sc_install "$reduced" "$name" "$API_BASE/$doi" "$SAMPLE_RIGHTS_BASIS"
  fi
done

sc_log "done: $SC_FETCH_COUNT request(s), $SC_TOTAL_BYTES byte(s) downloaded"
