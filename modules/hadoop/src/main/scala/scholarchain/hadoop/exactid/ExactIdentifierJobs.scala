package scholarchain.hadoop.exactid

import scholarchain.core.ids.ExactIdentifiers
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{KvMapLogic, ReduceLogic}

/**
 * An index entry with the other index keys asserted by the same owner in the same record
 * (`siblings`). Siblings let J04 detect cross-scheme disagreement without a second join.
 */
final case class IndexRow(entry: ExactIdentifierIndexEntry, siblings: Vector[String])

object IndexRow {
  def encode(r: IndexRow): String =
    "{\"entry\":" + Build.json(r.entry, "ExactIdentifierIndexEntry") + ",\"siblings\":" +
      ujson.write(ujson.Arr.from(r.siblings.map(ujson.Str(_)))) + "}"

  def decode(s: String): Either[String, IndexRow] =
    try {
      val o = ujson.read(s).obj
      Json
        .decode[ExactIdentifierIndexEntry](ujson.write(o("entry")))
        .left
        .map(_.message)
        .map(e => IndexRow(e, o("siblings").arr.map(_.str).toVector))
    } catch { case e: Exception => Left(s"unreadable index row: ${e.getMessage}") }

  def decodeOrFail(s: String): IndexRow =
    decode(s).fold(m => throw new IllegalStateException(m), identity)
}

/**
 * J03 ExactIdentifierIndex, mapper. Input: `works` lines (key = workId, value = WorkLine). Emits
 * one index row per exact identifier of the work and of its author mentions, keyed by the index
 * key.
 */
final class ExactIndexMapper extends KvMapLogic {
  import ExactIndexMapper.*

  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val line = WorkLine
      .decode(value)
      .fold(m => throw new IllegalStateException(s"work $key: $m"), identity)
    val w = line.work
    val sink = new RejectSink(cfg, Tx, em)
    val prov = Build.provenance(cfg, Tx, w.provenance.sources)

    val workIds: Vector[(IdentifierScheme, String)] =
      w.doi.map(IdentifierScheme.Doi -> _).toVector ++
        w.arxivId.map(IdentifierScheme.Arxiv -> _) ++
        (if (w.workId.startsWith("openalex:"))
           Some(IdentifierScheme.OpenAlex -> w.workId.stripPrefix("openalex:"))
         else None)
    if (workIds.isEmpty) em.count(Ctr.WorksWithoutExactId, 1)

    def emitAll(owner: String, ids: Vector[(IdentifierScheme, String)]): Unit = {
      val entries = ids.flatMap { case (scheme, raw) =>
        ExactIdentifierIndexEntry.create(scheme, raw, owner, prov) match {
          case Right(e) => Some(e)
          case Left(err) =>
            sink.reject(
              w.provenance.sources.head,
              RejectReason.SchemaFailure,
              s"${scheme.wire} '$raw' of $owner: ${err.message}".take(300),
              line.inputFile,
              Some(line.offset),
              Some(w.sourceRecordId),
              value
            )
            None
        }
      }
      entries.foreach { e =>
        val siblings =
          entries.filter(_.indexKey != e.indexKey).map(_.indexKey).sorted(using Utf8Order.ordering)
        em.emit("", e.indexKey, IndexRow.encode(IndexRow(e, siblings)))
      }
    }

    emitAll(w.workId, workIds)
    w.authors.foreach { m =>
      val ids =
        m.orcid.map(IdentifierScheme.Orcid -> _).toVector ++
          (if (w.source == SourceType.OpenAlex)
             m.sourceAuthorId.map(IdentifierScheme.OpenAlex -> _)
           else None)
      emitAll(m.mentionId, ids)
    }
  }
}

object ExactIndexMapper {
  val Tx = "hadoop.exact-identifier-index"
}

/**
 * J03 reducer. Key = index key. Collapses repeated assertions of one key by one owner (counted as
 * duplicates), merges their provenance sources and siblings, and writes the rows sorted by owner to
 * output `index`.
 */
final class ExactIndexReducer extends ReduceLogic {
  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit = {
    val rows = values.map(IndexRow.decodeOrFail)
    val byOwner = rows.groupBy(_.entry.ownerId)
    byOwner.keys.toVector.sorted(using Utf8Order.ordering).foreach { owner =>
      val same = byOwner(owner)
      em.count(Ctr.Duplicate, (same.size - 1).toLong)
      val first = same.minBy(r => IndexRow.encode(r))
      val sources = Build.sources(same.flatMap(_.entry.provenance.sources))
      val prov = Build.provenance(cfg, ExactIndexMapper.Tx, sources)
      val merged = IndexRow(
        first.entry.copy(provenance = prov),
        Build.sortUtf8(same.flatMap(_.siblings).distinct)
      )
      em.emit("index", key, IndexRow.encode(merged))
      em.count(Ctr.Accepted, 1)
    }
  }
}

/**
 * J04 ExactIdentifierJoin, mapper. Input: J03 `index` lines. Emits every row twice: under
 * `<indexKey>\u0001K` (join by identifier) and `<ownerId>\u0001O` (group by owner).
 */
final class ExactJoinMapper extends KvMapLogic {
  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val row = IndexRow.decodeOrFail(value)
    em.emit("", row.entry.indexKey + Keys.Sep + "K", value)
    em.emit("", row.entry.ownerId + Keys.Sep + "O", value)
  }
}

/**
 * J04 reducer. A `K` group yields an ExactIdentifierMatch (two or more owners), a
 * SAME_SOURCE_DUPLICATE_KEY conflict (two or more owners from one dataset), and
 * CROSS_SCHEME_DISAGREEMENT conflicts. An `O` group yields OWNER_MULTIPLE_VALUES conflicts. No
 * identity decision is made here.
 */
final class ExactJoinReducer extends ReduceLogic {
  import ExactJoinReducer.*

  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit = {
    val rows = values
      .map(IndexRow.decodeOrFail)
      .sortBy(r => (r.entry.ownerId, IndexRow.encode(r)))(using
        Ordering.Tuple2(Utf8Order.ordering, Utf8Order.ordering)
      )
    if (key.endsWith(Keys.Sep.toString + "K")) keyGroup(cfg, em, rows)
    else ownerGroup(cfg, em, rows)
  }

  private def prov(cfg: RunConfig, rows: Seq[IndexRow]): Provenance =
    Build.provenance(cfg, Tx, rows.flatMap(_.entry.provenance.sources))

  private def conflict(
      cfg: RunConfig,
      em: Emitter,
      kind: ConflictKind,
      scheme: IdentifierScheme,
      ownerKind: IdentifierOwnerKind,
      keys: Seq[String],
      owners: Seq[String],
      detail: String,
      rows: Seq[IndexRow]
  ): Unit =
    ExactIdentifierConflict.create(
      kind,
      scheme,
      ownerKind,
      keys,
      owners,
      detail,
      prov(cfg, rows)
    ) match {
      case Right(c) =>
        em.emit("conflicts", null, Build.json(c, "ExactIdentifierConflict"))
        em.count(Ctr.Conflict, 1)
      case Left(e) => throw new IllegalStateException(s"invalid conflict: ${e.message}")
    }

  private def keyGroup(cfg: RunConfig, em: Emitter, rows: Vector[IndexRow]): Unit = {
    val head = rows.head.entry
    val owners = rows.map(_.entry.ownerId).distinct
    if (owners.size >= 2) {
      ExactIdentifierMatch.create(
        head.scheme,
        head.value,
        head.ownerKind,
        owners,
        prov(cfg, rows)
      ) match {
        case Right(m) =>
          em.emit("matches", null, Build.json(m, "ExactIdentifierMatch"))
          em.count(Ctr.Accepted, 1)
        case Left(e) => throw new IllegalStateException(s"invalid match: ${e.message}")
      }
      // Same dataset gives one identifier to two or more owners.
      val byDataset =
        rows.flatMap(r => r.entry.provenance.sources.map(_.datasetId -> r.entry.ownerId))
      byDataset.map(_._1).distinct.sorted(using Utf8Order.ordering).foreach { ds =>
        val os = byDataset.filter(_._1 == ds).map(_._2).distinct
        // One person's works repeat the same ORCID or author id inside one dataset. That is normal
        // for AUTHOR_MENTION owners, so it is counted and not reported as a conflict. Work owners
        // still conflict: one dataset giving one DOI to two works is contradictory evidence.
        if (os.size >= 2 && head.ownerKind == IdentifierOwnerKind.AuthorMention)
          em.count(Ctr.SameSourceMentionKeyGroups, 1)
        else if (os.size >= 2)
          conflict(
            cfg,
            em,
            ConflictKind.SameSourceDuplicateKey,
            head.scheme,
            head.ownerKind,
            Seq(head.indexKey),
            os,
            s"dataset=$ds",
            rows
          )
      }
      // Owners joined here carry disjoint values of another scheme.
      IdentifierScheme.values.filter(_ != head.scheme).foreach { other =>
        val valuesByOwner = owners
          .map { o =>
            o -> rows.filter(_.entry.ownerId == o).flatMap(_.siblings).distinct.filter { k =>
              ExactIdentifiers.parseKey(k).exists(_._1 == other)
            }
          }
          .filter(_._2.nonEmpty)
        val disagree =
          valuesByOwner.combinations(2).exists(pair => pair.head._2.intersect(pair.last._2).isEmpty)
        if (valuesByOwner.size >= 2 && disagree)
          conflict(
            cfg,
            em,
            ConflictKind.CrossSchemeDisagreement,
            other,
            head.ownerKind,
            valuesByOwner.flatMap(_._2).distinct,
            valuesByOwner.map(_._1),
            s"joined by ${head.indexKey}",
            rows
          )
      }
    }
  }

  private def ownerGroup(cfg: RunConfig, em: Emitter, rows: Vector[IndexRow]): Unit =
    IdentifierScheme.values.foreach { scheme =>
      val keys = rows.filter(_.entry.scheme == scheme).map(_.entry.indexKey).distinct
      if (keys.size >= 2) {
        val head = rows.head.entry
        conflict(
          cfg,
          em,
          ConflictKind.OwnerMultipleValues,
          scheme,
          head.ownerKind,
          keys,
          Seq(head.ownerId),
          s"owner ${head.ownerId} asserts ${keys.size} ${scheme.wire} values",
          rows
        )
      }
    }
}

object ExactJoinReducer {
  val Tx = "hadoop.exact-identifier-join"
}
