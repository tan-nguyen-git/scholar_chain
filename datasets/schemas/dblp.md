# DBLP schema notes (observed)

Source: `datasets/samples/dblp/dblp-2026-11-01-sample.xml`. That is 7 records taken verbatim from release `dblp-2026-11-01.xml.gz` and validated by `dblp-2023-06-28.dtd`.

Every field below was observed in that file, and each example value is copied from it. Fields that the DTD defines but the sample does not contain are not described here. Examples: `journal`, `volume`, `number`, `editor`, `school`, `note`, `cdrom`, and the record types `article` and `inproceedings`.

- Document: `<?xml version="1.0" encoding="ISO-8859-1"?>`, `<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">`, root `<dblp>`.
- Record types observed: `incollection` (7 of 7).
- Encoding: ISO-8859-1, with named character entities from the DTD. For example, `Bertalm&iacute;o` decodes to "Bertalmío". A parser must load the DTD, or an equivalent entity table.

| Observed field | Example from the sample | Core contract field it feeds | Linkage key |
|---|---|---|---|
| `incollection/@key` | `reference/vision/BertalmioCMS14` | `WorkRecord.sourceRecordId`; `WorkRecord.workId = StableIds.dblpWorkId(key)` = `dblp:reference/vision/BertalmioCMS14`; `SourceRef.recordId` | `dblp_key` |
| `incollection/@mdate` | `2017-07-12` | none (record modification date, used for incremental diffs) | - |
| `incollection/@publtype` | `encyclopedia` | none | - |
| `author` (text, in document order) | `Marcelo Bertalm&iacute;o`, `Manish Singh 0001` | `AuthorMention.rawName`; byline order gives `AuthorMention.position` (1-based) | `normalized_author_sequence` |
| `author/@orcid` | `0000-0002-1023-8325` | `AuthorMention.orcid` (source-asserted, not yet an accepted identity) | `author_orcid` |
| `title` | `Inpainting.` (trailing period as published by dblp) | `WorkRecord.title`; `WorkRecord.normalizedTitle` | `normalized_title` |
| `year` | `2014` | `WorkRecord.year` | `year` |
| `booktitle` | `Computer Vision, A Reference Guide` | `Venue.name`, referenced by `WorkRecord.venueId` | `venue` |
| `ee` | `https://doi.org/10.1007/978-0-387-31439-6_249` | `WorkRecord.doi` after `StableIds.normalizeDoi`, which gives `10.1007/978-0-387-31439-6_249` | `doi` |
| `pages` | `401-416` | none | - |
| `url` | `db/reference/vision/vision2014.html#BertalmioCMS14` | none | - |
| `crossref` | `reference/cn/2014` (key of the parent collection record) | none in core; links to a `proceedings`/`book` record that is not in the sample | - |

Observations that matter downstream:

- `reference/vision/X14bd` has no `author` element, so it yields a WorkRecord with no AuthorMention.
- `Manish Singh 0001`: dblp appends a 4-digit disambiguation number to a name. It is part of the raw name. The dblp person key itself does not appear in these XML records. Whether the suffixed name is used as `AuthorMention.sourceAuthorId` is a decision for the hadoop-engineer (S04) and the entity-resolution-engineer (S05). It is not made here.
- Each record in set L carries exactly one `author/@orcid`. The other authors have none.
- Years can disagree with other sources. `reference/cn/LimWB14` has `<year>2014</year>`, while Crossref `issued` and OpenAlex `publication_year` both give 2013.
