# shellcheck shell=bash
# The fixed linked sample set (owner: dataset-engineer, stage S03). Sourced, never executed.
#
# Selection rule (deterministic, recorded in datasets/dataset-manifest.yaml):
#   1. DBLP: decompress the first 262144 bytes of the pinned release dblp-2026-11-01.xml.gz
#      (DBLP_RANGE_SHA256 below). Walk the complete records in document order.
#      Set E: the first 2 records of any type (edge cases: a record with no author, a
#      disambiguated author name).
#      Set L: the first 5 records of type article, inproceedings or incollection that have an
#      <ee> link starting https://doi.org/, at least 2 <author> elements, and at least one
#      <author orcid="..."> attribute.
#      The sample is E union L, in document order. The selected keys must equal DBLP_EXPECTED_KEYS.
#   2. Crossref and OpenAlex works: exactly the DOIs of set L, as written in the DBLP <ee> links.
#   3. ORCID and OpenAlex authors: exactly the ORCID iDs asserted by DBLP <author orcid=...> in
#      set L, one per record (each record in set L carries exactly one).
# The values below are the output of that rule on the pinned release, observed 2026-11-04.

DBLP_EXPECTED_KEYS="reference/vision/X14bd
reference/vision/Singh14
reference/vision/BertalmioCMS14
reference/vision/StelldingerL14
reference/vision/FlachH14
reference/cn/LimWB14
reference/cn/MorleyC14"

LINKED_DOIS="10.1007/978-0-387-31439-6_249
10.1007/978-0-387-31439-6_645
10.1007/978-0-387-31439-6_690
10.1007/978-1-4614-7320-6_3-2
10.1007/978-1-4614-7320-6_660-1"

LINKED_ORCIDS="0000-0002-1023-8325
0000-0001-8079-2797
0000-0002-8472-3147
0000-0002-2260-5532
0000-0002-2277-7035"

# File name of a DOI-keyed sample: the DOI with "/" replaced by "_".
sc_doi_file() {
  echo "$1" | tr '/' '_'
}
