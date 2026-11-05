# ORCID schema notes (observed)

Source: `datasets/samples/orcid/*.json`. These are 5 public API v3.0 `/<orcid>/record` responses, field-reduced for privacy. Every field below was observed in those files, and each example value is copied from them.

Fields removed by the reduction are not described: emails, addresses, biography, researcher-urls, keywords, history, preferences, and the activity sections other than employments, educations, and works. The Public Data File format was not opened and is not described here. It is released under CC0 1.0, but these API-derived samples are not claimed to be CC0.

- Top-level keys: `activities-summary`, `orcid-identifier`, `path`, `person`.
- `person` keys: `external-identifiers`, `last-modified-date`, `name`, `other-names`, `path`.
- `activities-summary` keys: `educations`, `employments`, `last-modified-date`, `path`, `works`.

| Observed field | Example from the sample | Core contract field it feeds | Linkage key |
|---|---|---|---|
| `orcid-identifier.path` | `0000-0002-1023-8325` | `CanonicalResearcher.orcid`; `StableIds.orcidResearcherId`; `SourceRef.recordId` | `orcid` |
| `orcid-identifier.uri` | `https://orcid.org/0000-0001-8079-2797` | none | - |
| `person.name.given-names.value` | `Marcelo` | `CanonicalResearcher.displayName` / `nameVariants` evidence | `given_names` |
| `person.name.family-name.value` | `Bertalmío` | as above | `family_name` |
| `person.name.credit-name` | `null` | none | - |
| `person.other-names.other-name[]` | empty in 0000-0002-1023-8325 and 0000-0002-2277-7035 | `CanonicalResearcher.nameVariants` when present | - |
| `person.external-identifiers.external-identifier[].external-id-type` / `-value` | `Scopus Author ID` / `6603861921`; `Loop profile` / `1087742` | `CanonicalResearcher.externalIds` candidates | - |
| `activities-summary.employments.affiliation-group[].summaries[].employment-summary.organization.name` | `Hamburg University of Applied Sciences` | `Institution.name` evidence | - |
| `...employment-summary.organization.disambiguated-organization` | `{"disambiguated-organization-identifier": "https://ror.org/00fkqwx76", "disambiguation-source": "ROR"}`; `{"...identifier": "16379", "disambiguation-source": "RINGGOLD"}` | `Institution.rorId` (ROR only) or `Institution.externalIds` | `employment_organization_disambiguated_id` |
| `...employment-summary.organization.address.country` | `DE` | `Institution.countryCode` evidence | - |
| `...employment-summary.start-date.year.value` / `end-date` | `2020` / `null` | none (affiliation time window) | - |
| `...employment-summary.department-name` / `role-title` | `Computer Science` / `Professor` | none | - |
| `...educations...education-summary.organization.name` / `role-title` | `University of Minnesota System` / `Ph.D.` | none | - |
| `activities-summary.works.group[].external-ids.external-id[].external-id-type` / `-value` | `doi` / `10.1007/978-0-387-31439-6_249` | match evidence for `WorkRecord.doi` | `doi` |
| `...works.group[].work-summary[0].title.title.value` | `Inpainting` | match evidence for `WorkRecord.normalizedTitle` | `title` |
| `...work-summary[0].type` | `other` (for the Inpainting entry); `journal-article` | none | - |
| `...work-summary[0].publication-date.year.value` | `2014` | match evidence for `WorkRecord.year` | - |
| `...work-summary[0].source.source-name.value` | `Crossref Metadata Search`; `Crossref` | none (who asserted the work: self or member source) | - |

Observations that matter downstream:

- 3 of 5 records list their DBLP-linked DOI among the kept works. 0000-0001-8079-2797 and 0000-0002-2260-5532 do not, within the kept groups.
- Organization disambiguation varies: ROR, RINGGOLD, or none.
- A works list is truncated by the reduction rule, so it cannot be used to count publications.
