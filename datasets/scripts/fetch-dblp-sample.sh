#!/usr/bin/env bash
# Bounded, idempotent DBLP sample fetch (owner: dataset-engineer, stage S03).
#
# Source: the pinned monthly DBLP release dblp-2026-11-01.xml.gz on drops.dagstuhl.de (Schloss
# Dagstuhl). The dblp.org per-record and search endpoints (https://dblp.org/rec/<key>.xml,
# https://dblp.org/search/publ/api) answered HTTP 202 with a bot-protection challenge on
# 2026-11-04, so they are not used. Instead this script requests only the first RANGE_BYTES bytes
# of the pinned release (an HTTP Range request), decompresses that prefix, and keeps the records
# chosen by the rule in datasets/scripts/lib/linked-set.sh. It never downloads the full release.
#
# Usage: fetch-dblp-sample.sh [--dry-run | --offline-check | --full | --help]
set -euo pipefail

# ---- Safety caps (this script's own guards) -----------------------------------------------------
MAX_RECORDS=10          # hard cap on records kept in the sample
RANGE_BYTES=262144      # bytes requested from the 1116142729-byte release (Range: 0-262143)
MAX_FILE_BYTES=300000   # curl --max-filesize per response
MAX_TOTAL_BYTES=400000  # cap on all bytes downloaded in one run
MAX_TIME_SECONDS=60     # curl --max-time per request
MAX_REQUESTS=4          # cap on requests in one run

# ---- Pinned source --------------------------------------------------------------------------------
RELEASE="2026-11-01"
RELEASE_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz"
RELEASE_MD5_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz.md5"
RELEASE_PUBLISHED_MD5="18ad5db59592406ec74289975c4b44cb"
# SHA-256 of bytes 0-262143 of the release, observed 2026-11-04. A different value means the
# pinned object changed: FAILED.
DBLP_RANGE_SHA256="6b6615c81b9839dab446e0f16ae82128bd740e3760820e34fe931a3efe19c678"
DTD_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd"
DTD_MD5_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd.md5"
SAMPLE_RIGHTS_BASIS="CC0-1.0"

SAMPLE_FILE="dblp-$RELEASE-sample.xml"
DTD_FILE="dblp-2023-06-28.dtd"

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib/sample-common.sh
. "$HERE/lib/sample-common.sh"
# shellcheck source=lib/linked-set.sh
. "$HERE/lib/linked-set.sh"
sc_init dblp
sc_parse_mode "$@"

case "$SC_MODE" in
  help)
    sc_usage
    exit 0
    ;;
  full)
    sc_print_full_snapshot "curl -fL -o dblp-$RELEASE.xml.gz $RELEASE_URL && curl -fL -o dblp-$RELEASE.xml.gz.md5 $RELEASE_MD5_URL && md5sum -c dblp-$RELEASE.xml.gz.md5   # 1116142729 bytes (Content-Length observed 2026-11-04), published MD5 $RELEASE_PUBLISHED_MD5"
    ;;
  dry-run)
    sc_log "dry-run: no network access"
    sc_log "planned: GET $RELEASE_URL with Range: bytes=0-$((RANGE_BYTES - 1)) (cap $MAX_FILE_BYTES bytes) -> $SAMPLE_FILE (<= $MAX_RECORDS records)"
    sc_log "planned: GET $DTD_URL -> $DTD_FILE"
    sc_log "planned: GET $DTD_MD5_URL (published MD5 of the DTD)"
    sc_log "expected keys:"
    echo "$DBLP_EXPECTED_KEYS" | sed 's/^/  /'
    exit 0
    ;;
  offline-check)
    sc_offline_check
    exit $?
    ;;
esac

# ---- Bounded fetch ----------------------------------------------------------------------------------
command -v python3 >/dev/null 2>&1 || sc_die 1 "python3 is required for record selection"

if sc_needs_fetch "$SAMPLE_FILE"; then
  range_tmp="$(sc_tmpfile)"
  sc_fetch "$RELEASE_URL" "$range_tmp" "$MAX_FILE_BYTES" -r "0-$((RANGE_BYTES - 1))"
  sc_expect_http 206 "$RELEASE_URL"
  [ "$(sc_size "$range_tmp")" -eq "$RANGE_BYTES" ] || sc_die 1 "range response is not $RANGE_BYTES bytes"
  range_sha="$(sc_sha256 "$range_tmp")"
  if [ "$range_sha" != "$DBLP_RANGE_SHA256" ]; then
    sc_die "$SC_EXIT_FAILED" "FAILED: release prefix SHA-256 $range_sha, pinned $DBLP_RANGE_SHA256; the pinned release changed"
  fi
  xml_tmp="$(sc_tmpfile)"
  keys="$(python3 -I -B "$HERE/lib/dblp_select.py" "$range_tmp" "$xml_tmp" "$MAX_RECORDS")"
  if [ "$keys" != "$DBLP_EXPECTED_KEYS" ]; then
    printf 'selected keys:\n%s\n' "$keys" >&2
    sc_die "$SC_EXIT_FAILED" "FAILED: selected keys differ from DBLP_EXPECTED_KEYS"
  fi
  sc_install "$xml_tmp" "$SAMPLE_FILE" "$RELEASE_URL#bytes=0-$((RANGE_BYTES - 1))" "$SAMPLE_RIGHTS_BASIS"
fi

if sc_needs_fetch "$DTD_FILE"; then
  dtd_tmp="$(sc_tmpfile)"
  md5_tmp="$(sc_tmpfile)"
  sc_fetch "$DTD_URL" "$dtd_tmp" 65536
  sc_expect_http 200 "$DTD_URL"
  sc_fetch "$DTD_MD5_URL" "$md5_tmp" 1024
  sc_expect_http 200 "$DTD_MD5_URL"
  published="$(awk '{print $1}' "$md5_tmp")"
  actual="$(sc_md5 "$dtd_tmp")"
  [ "$published" = "$actual" ] || sc_die "$SC_EXIT_FAILED" "FAILED: DTD MD5 $actual, published $published"
  sc_install "$dtd_tmp" "$DTD_FILE" "$DTD_URL" "$SAMPLE_RIGHTS_BASIS"
fi

sc_log "done: $SC_FETCH_COUNT request(s), $SC_TOTAL_BYTES byte(s) downloaded"
