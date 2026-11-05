# OpenAlex schema notes (observed)

Sources: `datasets/samples/openalex/work-*.json` (5 work objects) and `author-*.json` (5 arrays, 6 author objects). These are API responses, field-reduced. Every field below was observed in those files, and each example value is copied from them.

## Works

Observed keys, the union over the 5 work files: `apc_list`, `apc_paid`, `authorships`, `awards`, `best_oa_location`, `biblio`, `citation_normalized_percentile`, `cited_by_count`, `cited_by_percentile_year`, `concepts`, `content_urls`, `corresponding_author_ids`, `corresponding_institution_ids`, `countries_distinct_count`, `counts_by_year`, `created_date`, `display_name`, `doi`, `funders`, `fwci`, `has_content`, `has_fulltext`, `id`, `ids`, `indexed_in`, `institutions`, `institutions_distinct_count`, `is_paratext`, `is_retracted`, `is_xpac`, `keywords`, `language`, `locations`, `locations_count`, `mesh`, `open_access`, `primary_location`, `primary_topic`, `publication_date`, `publication_year`, `referenced_works_count`, `study_designs`, `sustainable_development_goals`, `title`, `topics`, `type`, `updated_date`, `volume`.

| Observed field | Example from the sample | Core contract field it feeds | Linkage key |
|---|---|---|---|
| `id` | `https://openalex.org/W4235103969` | `StableIds.openAlexWorkId(id)` = `openalex:W4235103969`; `SourceRef.recordId` | `openalex_work_id` |
| `doi` | `https://doi.org/10.1007/978-0-387-31439-6_249` | `WorkRecord.doi` after `normalizeDoi` | `doi` |
| `ids.mag` | `2289143378` (on W2289143378) | none | - |
| `title` / `display_name` | `Inpainting` | `WorkRecord.title`, `normalizedTitle` | `title` |
| `publication_year` | `2014` (2013 for W2289143378) | `WorkRecord.year` | `publication_year` |
| `type` | `book-chapter`; `reference-entry` (W2289143378) | none | - |
| `biblio.first_page` / `last_page` | `401` / `416` | none | - |
| `authorships[].author_position` | `first`, `middle`, `last` | `AuthorMention.position` (with array order) | - |
| `authorships[].author.id` | `https://openalex.org/A5010974959` | `AuthorMention.sourceAuthorId`; candidate for `CanonicalResearcher.externalIds` | `authorships.author.id` |
| `authorships[].author.display_name` | `Marcelo Bertalmı́o` (dotless i plus combining acute, as stored) | none (`raw_author_name` is the mention text) | - |
| `authorships[].raw_author_name` | `Marcelo Bertalmío` | `AuthorMention.rawName` | - |
| `authorships[].author.orcid` | `https://orcid.org/0000-0002-1023-8325` | `AuthorMention.orcid` (strip the `https://orcid.org/` prefix) | `authorships.author.orcid` |
| `authorships[].raw_orcid` | `null` (in all observed authorships) | none | - |
| `authorships[].institutions[].id` / `.ror` / `.display_name` / `.country_code` | `https://openalex.org/I170486558` / `https://ror.org/04n0g0b29` / `Universitat Pompeu Fabra` / `ES` | `AuthorMention.affiliationIds`; `Institution.rorId`, `Institution.name`, `Institution.countryCode` | `authorships.institutions.ror` |
| `authorships[].raw_affiliation_strings[]` | `Universitat Pompeu Fabra, Barcelona, Spain` | none | - |
| `primary_location.source.id` / `.display_name` / `.type` | `https://openalex.org/S4306463937` / `Springer eBooks` / `ebook platform` | `Venue.externalIds`, `Venue.name` | `venue` |
| `primary_topic.id` / `.display_name` | `https://openalex.org/T10775` / `Generative Adversarial Networks and Image Synthesis` | `Topic.topicId` source, `Topic.name` | - |
| `primary_topic.subfield/field/domain.display_name` | `Computer Vision and Pattern Recognition` / `Computer Science` / `Physical Sciences` | `Topic.parentTopicId` chain (candidate) | - |
| `updated_date` | `2026-11-04T10:54:05.112534` | none (volatile) | - |
| `cited_by_count` | `10` | none (volatile) | - |

## Authors

Each `author-<orcid>.json` file is an array. `author-0000-0001-8079-2797.json` has 2 elements, `A5057113537` and `A5106282233`. Both carry `orcid` `https://orcid.org/0000-0001-8079-2797`.

Observed author keys: `affiliations`, `block_key`, `cited_by_count`, `created_date`, `display_name`, `display_name_alternatives`, `full_name`, `id`, `ids`, `last_known_institutions`, `observed_orcids`, `orcid`, `raw_author_names`, `summary_stats`, `topic_share`, `topics`, `updated_date`, `works_api_url`, `works_count`.

| Observed field | Example from the sample | Core contract field it feeds | Linkage key |
|---|---|---|---|
| `id` | `https://openalex.org/A5010974959` | `CanonicalResearcher.externalIds` candidate; `SourceRef.recordId` | `openalex_author_id` |
| `orcid` | `https://orcid.org/0000-0002-1023-8325` | `CanonicalResearcher.orcid` evidence (via `StableIds.orcidResearcherId` once validated) | `orcid` |
| `display_name` | `Marcelo Bertalmío` | `CanonicalResearcher.displayName` candidate | - |
| `display_name_alternatives[]` | `Bertalmio, Marcelo`, `M. Bertalmío`, `Marcelo BertalmÃ­o` | `CanonicalResearcher.nameVariants` candidates | - |
| `last_known_institutions[].ror` | `https://ror.org/02gfc7t72` | `Institution.rorId` | - |
| `affiliations[].institution.display_name` / `.years` | `University of Minnesota` / `[2004, 2003, 2002, 2001, 2000, 1999]` | none (affiliation history) | - |
| `block_key` | `m bertalmio` | none (an OpenAlex internal blocking key; ScholarChain blocking keys belong to S05) | - |
| `works_count` | `221` | none (volatile) | - |

Observations that matter downstream:

- Name variants include mojibake (`Marcelo BertalmÃ­o`) and a dotless i with a combining accent (`Marcelo Bertalmı́o`). Name normalization must handle both.
- OpenAlex holds split author profiles for one ORCID (`0000-0001-8079-2797`).
- OpenAlex attaches ORCID iDs that dblp does not assert. Alan M. Brichta has `https://orcid.org/0000-0002-6903-2313` on W2289143378, and dblp gives no ORCID for that author.
