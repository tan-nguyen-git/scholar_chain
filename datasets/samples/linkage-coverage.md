# DOI-driven enrichment coverage (observed sample)

This report measures the bounded DBLP/OpenAlex/Crossref/ORCID sample present on 2026-11-04. It does not claim full-dataset coverage. Selection is deterministic: the first five DBLP records in the pinned release prefix that have at least two authors, a DOI, and at least one DBLP `<author orcid="...">` assertion. OpenAlex and Crossref are queried by those five DOI values. ORCID profiles are queried by the distinct ORCID IDs asserted by DBLP on those works.

## Matching procedure

1. Normalize each DBLP DOI by removing the `https://doi.org/` prefix and lowercasing it. Retrieve the one corresponding OpenAlex work and Crossref work record. A DOI match establishes a work-level join only.
2. Use DBLP's explicit ORCID author attribute as the person identifier assertion. Retrieve that ORCID public record by ORCID iD. Never infer a person from a DOI alone.
3. Compare author sequence and normalized names across DBLP, OpenAlex, Crossref and ORCID. OpenAlex author ORCID assertions and ORCID record work DOI lists are corroborating signals. A name disagreement, absent ORCID, duplicate profile, or inconsistent source assertion is retained as missing, ambiguous or conflicting evidence; it is not silently resolved by fuzzy name equality.
4. Preserve source-level values and provenance. Do not replace DBLP fields with enrichment values when they conflict; carry the discrepancy for downstream review.

## Actual counts

| Source / measure | Observed count | Interpretation |
|---|---:|---|
| DBLP selected DOI publications | 5 | All have one OpenAlex work file and one Crossref work file. |
| DBLP author occurrences | 13 | Ordered authors across the five works; 5 carry a DBLP-asserted ORCID. |
| Unique DBLP-asserted ORCID identities | 5 | Five person-level lookups; not inferred from DOIs. |
| Theoretical coauthor pairs from DBLP author lists | 12 | Sum of n(n−1)/2 per publication; these are publication-level pairs before any canonical identity resolution. |
| OpenAlex work records | 5/5 | Every selected DOI has one returned work record. |
| OpenAlex authorship entries | 13/13 | Author counts agree with DBLP on this bounded sample. |
| OpenAlex work-author ORCID corroboration | 4/5 | Four DBLP-asserted ORCIDs also appear on the corresponding OpenAlex authorship. On DOI `_690`, OpenAlex leaves Hlaváč without an ORCID and assigns a different ORCID to Boris Flach; this is missing corroboration, not a direct contradiction. |
| Crossref work records | 5/5 | Every selected DOI has one returned work record. |
| Crossref author entries | 13/13 | Author counts agree with DBLP; no author ORCID is supplied in these records (0/13). |
| ORCID public API profiles | 5/5 | Every distinct DBLP-asserted ORCID returned a profile in the stored sample. |
| ORCID profile work-list corroboration | 3/5 | Three profiles list their selected DOI among retained works; two do not. A missing DOI is absence of corroboration, not proof against the DBLP identity assertion. |

## Per-publication coverage and exceptions

| DOI | DBLP authors | DBLP ORCID assertion | OpenAlex authors / matching asserted ID | Crossref authors / ORCID | ORCID profile lists DOI |
|---|---:|---|---|---|---|
| `10.1007/978-0-387-31439-6_249` | 4 | `0000-0002-1023-8325` (Marcelo Bertalmío) | 4 / yes; name variant differs in Unicode normalization | 4 / none | yes |
| `10.1007/978-0-387-31439-6_645` | 2 | `0000-0001-8079-2797` (Peer Stelldinger) | 2 / yes; author profile lookup by ORCID returns two OpenAlex profiles with the same name (ambiguous profile identity) | 2 / none | no |
| `10.1007/978-0-387-31439-6_690` | 2 | `0000-0002-8472-3147` (Václav Hlaváč) | 2 / no; OpenAlex lists `0000-0002-4988-7541` on Boris Flach and leaves Hlaváč without an ORCID. This is missing corroboration for the DBLP assertion, not a direct contradiction. The fetched ORCID profile lists the selected DOI. Keep the separate source assertions without merging or overwriting. | 2 / none | yes |
| `10.1007/978-1-4614-7320-6_3-2` | 3 | `0000-0002-2260-5532` (Rebecca Lim) | 3 / yes; OpenAlex also supplies an ORCID for Alan M. Brichta that DBLP does not assert | 3 / none | no |
| `10.1007/978-1-4614-7320-6_660-1` | 2 | `0000-0002-2277-7035` (Morven A. Cameron) | 2 / yes; OpenAlex supplies a separate ORCID for John W. Morley that DBLP does not assert | 2 / none | yes |

## Limits

The 12 pairs are uncanonicalized pairs computed from these DBLP publication authorships. They are not a claim that all 12 represent distinct researcher pairs, and they are not a distributed-scale result. This small sample demonstrates DOI-based enrichment and handling of missing or inconsistent source assertions. ORCID work groups are field-reduced and truncated by `fetch-orcid-sample.sh`, so “not listed” means absent from the retained response, not necessarily absent from the full ORCID record. API data remain distinguished from ORCID's CC0 Public Data File; no bulk archive was accessed.
