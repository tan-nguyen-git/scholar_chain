#!/usr/bin/env bash
# Bounded, idempotent ORCID sample fetch (owner: dataset-engineer, stage S03).
#
# Source: the ORCID public API, read without a token (anonymous access, observed working
# 2026-11-04): https://pub.orcid.org/v3.0/<orcid>/record with Accept: application/json.
# No token or client credential is requested, read or stored.
# iDs: the fixed LINKED_ORCIDS list in datasets/scripts/lib/linked-set.sh, which holds only iDs
# that DBLP itself asserts (<author orcid="...">) in the DBLP sample.
#
# Field reduction (privacy minimization; native v3.0 shape kept; keys sorted for stable checksums):
#   removed person.emails, person.addresses, person.biography, person.researcher-urls,
#           person.keywords, history, preferences
#   removed activities-summary sections other than employments, educations and works
#   works.group kept: every group with a DOI in LINKED_DOIS, plus the first WORK_GROUPS_KEPT groups
#           in API order (the record lists more works than the sample keeps)
#   removed every object key matching /e-?mail/i
#
# Usage: fetch-orcid-sample.sh [--dry-run | --offline-check | --full | --help]
set -euo pipefail

# ---- Safety caps (this script's own guards) -----------------------------------------------------
MAX_RECORDS=10           # hard cap on ORCID records fetched
MAX_FILE_BYTES=2000000   # curl --max-filesize per response
MAX_TOTAL_BYTES=4000000  # cap on all bytes downloaded in one run
MAX_TIME_SECONDS=60      # curl --max-time per request
MAX_REQUESTS=10          # cap on requests in one run
WORK_GROUPS_KEPT=5       # works groups kept per record, besides the linked-set DOIs

API_BASE="https://pub.orcid.org/v3.0"
SAMPLE_RIGHTS_BASIS="ORCID Public APIs Terms of Service (API access; not CC0; repository redistribution unresolved)"
FULL_SNAPSHOT_COMMAND="ORCID Public Data File 2026 (figshare article 34697766, DOI 10.23640/07243.34697766.v1, CC0): curl -fL -o ORCID_2026_10_summaries.tar.gz https://ndownloader.figshare.com/files/70342863   # 57290954546 bytes, published MD5 a55a16fe0b292bda03cc6016546c8984; 11 activities archives listed in datasets/dataset-manifest.yaml"

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib/sample-common.sh
. "$HERE/lib/sample-common.sh"
# shellcheck source=lib/linked-set.sh
. "$HERE/lib/linked-set.sh"
sc_init orcid
sc_parse_mode "$@"

n_records="$(echo "$LINKED_ORCIDS" | grep -c .)"
[ "$n_records" -le "$MAX_RECORDS" ] || sc_die "$SC_EXIT_REFUSED" "$n_records iDs exceed MAX_RECORDS=$MAX_RECORDS"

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
    for orcid in $LINKED_ORCIDS; do
      sc_log "planned: GET $API_BASE/$orcid/record -> $orcid.json"
    done
    exit 0
    ;;
  offline-check)
    sc_offline_check
    exit $?
    ;;
esac

command -v jq >/dev/null 2>&1 || sc_die 1 "jq is required"

linked_json="$(echo "$LINKED_DOIS" | grep . | tr '[:upper:]' '[:lower:]' | jq -R . | jq -s -c .)"

for orcid in $LINKED_ORCIDS; do
  name="$orcid.json"
  if sc_needs_fetch "$name"; then
    raw="$(sc_tmpfile)"
    reduced="$(sc_tmpfile)"
    url="$API_BASE/$orcid/record"
    sc_fetch "$url" "$raw" "$MAX_FILE_BYTES" -H "Accept: application/json"
    sc_expect_http 200 "$url"
    got="$(jq -r '."orcid-identifier".path' "$raw")"
    [ "$got" = "$orcid" ] || sc_die 1 "ORCID returned record '$got' for '$orcid'"
    jq -S --argjson linked "$linked_json" --argjson keep "$WORK_GROUPS_KEPT" '
      del(.person.emails, .person.addresses, .person.biography, .person["researcher-urls"],
          .person.keywords, .history, .preferences)
      | .["activities-summary"] |= with_entries(
          select(.key == "employments" or .key == "educations" or .key == "works"
                 or .key == "last-modified-date" or .key == "path"))
      | .["activities-summary"].works.group |= (
          to_entries
          | map(select(.key < $keep
                or ([.value["external-ids"]["external-id"][]?
                     | select(.["external-id-type"] == "doi")
                     | .["external-id-value"] | ascii_downcase]
                    | any(. as $d | $linked | index($d) != null))))
          | map(.value))
      | walk(if type == "object" then with_entries(select(.key | test("e-?mail"; "i") | not)) else . end)
    ' "$raw" >"$reduced"
    sc_install "$reduced" "$name" "$url" "$SAMPLE_RIGHTS_BASIS"
  fi
done

sc_log "done: $SC_FETCH_COUNT request(s), $SC_TOTAL_BYTES byte(s) downloaded"
