package scholarchain.hadoop.team

import scholarchain.core.ids.StableIds
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{KvMapLogic, ReduceLogic}

/**
 * Provisional researcher identity ("exact-v1"), used until entity resolution (Phase 5) replaces it.
 * It makes no match decision: the cluster key is whatever the source itself states.
 *
 *   1. an ORCID iD asserted by the source: `orcid:<iD>`
 *   2. a source author id: `<datasetId>:author:<id>`
 *   3. otherwise the exact normalized name string in the source: `<datasetId>:name:<name>`. DBLP
 *      writes homonyms with a number suffix, so for DBLP this string is the source's person label.
 *
 * Inside one work, a mention that has only a name joins the mention of the same normalized name
 * that carries an id, when exactly one such id cluster exists. The researcher id is
 * `StableIds.scholarChainResearcherId(identityPolicyVersion, clusterKey)`.
 */
object ProvisionalIdentity {
  def clusterKeys(datasetId: String, mentions: Vector[AuthorMention]): Vector[String] = {
    val idKeys = mentions.map { m =>
      m.orcid
        .map(o => s"orcid:$o")
        .orElse(m.sourceAuthorId.map(a => s"$datasetId:author:$a"))
    }
    val byName: Map[String, Vector[String]] = mentions
      .zip(idKeys)
      .collect { case (m, Some(k)) => m.normalizedName -> k }
      .groupBy(_._1)
      .view
      .mapValues(_.map(_._2).distinct)
      .toMap
    mentions.zip(idKeys).map {
      case (_, Some(k)) => k
      case (m, None) =>
        byName.get(m.normalizedName) match {
          case Some(Vector(only)) => only
          case _ => s"$datasetId:name:${m.normalizedName}"
        }
    }
  }

  def researcherId(policy: String, clusterKey: String): String =
    StableIds
      .scholarChainResearcherId(policy, clusterKey)
      .fold(m => throw new IllegalStateException(m), identity)
}

/** Team envelope: the PublicationTeam plus the byline position of each member's first mention. */
final case class TeamLine(positions: Vector[Int], team: PublicationTeam)

object TeamLine {
  def encode(t: TeamLine): String =
    "{\"positions\":" + ujson.write(ujson.Arr.from(t.positions.map(p => ujson.Num(p.toDouble)))) +
      ",\"team\":" + Build.json(t.team, "PublicationTeam") + "}"

  def decode(s: String): Either[String, TeamLine] =
    try {
      val o = ujson.read(s).obj
      Json
        .decode[PublicationTeam](ujson.write(o("team")))
        .left
        .map(_.message)
        .map(t => TeamLine(o("positions").arr.map(_.num.toInt).toVector, t))
    } catch { case e: Exception => Left(s"unreadable team line: ${e.getMessage}") }

  def decodeOrFail(s: String): TeamLine =
    decode(s).fold(m => throw new IllegalStateException(m), identity)
}

/**
 * J07 PublicationTeam, mapper. Input: `works` lines. Emits one row per author mention keyed by
 * workId, so the reducer sees a whole byline. Works of sources outside `scholarchain.team.sources`
 * (default DBLP) are counted and skipped; works without authors or year are rejected.
 */
final class TeamMapper extends KvMapLogic {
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
    val sink = new RejectSink(cfg, TeamReducer.Tx, em)
    val ref = w.provenance.sources.head
    def rej(r: RejectReason, d: String): Unit =
      sink.reject(ref, r, d, line.inputFile, Some(line.offset), Some(w.sourceRecordId), value)
    if (!cfg.teamSources.contains(w.source.wire)) em.count(Ctr.SkippedOtherSource, 1)
    else if (w.authors.isEmpty) rej(RejectReason.MissingRequiredField, "work without authors")
    else if (w.year.isEmpty) rej(RejectReason.MissingRequiredField, "work without year")
    else {
      val tag = line.tag
      val digest = WorkLine.digest(w)
      w.authors.foreach { m =>
        em.emit(
          "",
          w.workId,
          "{\"tag\":" + ujson.write(ujson.Str(tag)) + ",\"digest\":\"" + digest + "\",\"year\":" +
            w.year.get +
            ",\"datasetId\":" + ujson.write(ujson.Str(ref.datasetId)) +
            ",\"mention\":" + Build.json(m, "AuthorMention") + "}"
        )
      }
    }
  }
}

/**
 * J07 reducer. Key = workId. Rows of one input record (same tag) form the byline. When the same
 * workId comes from several input records, the lowest tag (UTF-8 order) wins deterministically.
 * Every other record is either an identical copy of the winner (same content digest: counted as
 * DUPLICATE_RECORDS) or a conflicting version (different content: counted as CONFLICT_RECORDS and
 * REJECTED_RECORDS, with an INVALID_VALUE RejectedRecord naming the winner). Nothing is merged.
 */
final class TeamReducer extends ReduceLogic {
  override def trackGroups: Boolean = true
  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit = {
    final case class Row(
        tag: String,
        digest: String,
        year: Int,
        datasetId: String,
        mention: AuthorMention
    )
    val rows = values.map { v =>
      val o = ujson.read(v).obj
      val m = Json
        .decode[AuthorMention](ujson.write(o("mention")))
        .fold(e => throw new IllegalStateException(e.message), identity)
      Row(
        o("tag").str,
        o.get("digest").map(_.str).getOrElse(""),
        o("year").num.toInt,
        o("datasetId").str,
        m
      )
    }
    val tags = rows.map(_.tag).distinct.sorted(using Utf8Order.ordering)
    val winnerDigest = rows.find(_.tag == tags.head).get.digest
    val losers = tags.tail
    val conflicting = losers.filter(t => rows.find(_.tag == t).get.digest != winnerDigest)
    em.count(Ctr.Duplicate, (losers.size - conflicting.size).toLong)
    val sinkC = new RejectSink(cfg, TeamReducer.Tx, em)
    conflicting.foreach { t =>
      val first = rows.filter(_.tag == t).minBy(_.mention.position)
      val (file, offset) = WorkLine.locationOfTag(t)
      em.count(Ctr.Conflict, 1)
      sinkC.reject(
        first.mention.provenance.sources.head,
        RejectReason.InvalidValue,
        s"CONFLICT: $key was already read from ${tags.head} with different content; kept that version"
          .take(300),
        file,
        Some(offset),
        Some(first.mention.provenance.sources.head.recordId),
        values.find(_.contains(ujson.write(ujson.Str(t)))).getOrElse("")
      )
    }
    val chosen = rows.filter(_.tag == tags.head).sortBy(_.mention.position)
    val mentions = chosen.map(_.mention)
    val datasetId = chosen.head.datasetId
    val sink = new RejectSink(cfg, TeamReducer.Tx, em)
    val clusters = ProvisionalIdentity.clusterKeys(datasetId, mentions)
    val ids = clusters.map(ProvisionalIdentity.researcherId(cfg.identityPolicyVersion, _))
    val distinctIds = ids.distinct
    val firstPositions = distinctIds.map(id => mentions(ids.indexOf(id)).position)
    val sources = Build.sources(mentions.flatMap(_.provenance.sources))
    val team = PublicationTeam(
      PublicationTeam.family.current,
      key,
      chosen.head.year,
      distinctIds,
      distinctIds.size,
      mentions.size,
      cfg.identityPolicyVersion,
      Build.provenance(cfg, TeamReducer.Tx, sources)
    )
    scholarchain.core.validation.Validation.validate(team) match {
      case Right(t) =>
        em.emit("teams", key, TeamLine.encode(TeamLine(firstPositions, t)))
        em.count(Ctr.Accepted, 1)
      case Left(e) =>
        sink.reject(
          sources.head,
          RejectReason.SchemaFailure,
          e.message.take(300),
          tags.head,
          None,
          Some(key),
          values.head
        )
    }
  }
}

object TeamReducer {
  val Tx = "hadoop.publication-team"
}

/**
 * J08 CoauthorPairExpansion, mapper. Input: `teams` lines. Policy for large teams:
 *   - teamSize <= largeTeamThreshold: expand normally;
 *   - largeTeamThreshold < teamSize <= maxTeamSize: count OVERSIZE_AUTHOR_TEAMS and still expand;
 *   - teamSize > maxTeamSize: count OVERSIZE_AUTHOR_TEAMS, write an OVERSIZE_TEAM RejectedRecord,
 *     emit no pairs.
 * A team of one member has no pair. A team of n members yields n*(n-1)/2 pairs, each keyed
 * `<workId>\u0001<researcherA>\u0001<researcherB>`.
 */
final class PairMapper extends KvMapLogic {
  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val line = TeamLine.decodeOrFail(value)
    val t = line.team
    if (t.teamSize > cfg.largeTeamThreshold) em.count(Ctr.OversizeTeam, 1)
    if (t.teamSize > cfg.maxTeamSize) {
      new RejectSink(cfg, PairReducer.Tx, em).reject(
        t.provenance.sources.head,
        RejectReason.OversizeTeam,
        s"team of ${t.teamSize} exceeds maxTeamSize ${cfg.maxTeamSize}; no pairs emitted",
        Build.relativeInput(cfg, inputFile),
        None,
        Some(t.workId),
        value
      )
    } else {
      em.count(Ctr.Accepted, 1)
      if (t.teamSize < 2) em.count(Ctr.TeamsWithoutPairs, 1)
      else {
        val prov = Build.provenance(cfg, PairReducer.Tx, t.provenance.sources)
        val n = t.teamSize
        em.count(Ctr.ExpectedPairs, n.toLong * (n - 1) / 2)
        for (i <- 0 until n; j <- (i + 1) until n) {
          CoauthorPairCandidate.create(
            t.researcherIds(i),
            t.researcherIds(j),
            line.positions(i),
            line.positions(j),
            t.workId,
            t.year,
            n,
            t.identityPolicyVersion,
            prov
          ) match {
            case Right(p) =>
              em.emit(
                "",
                t.workId + Keys.Sep + p.researcherA + Keys.Sep + p.researcherB,
                Build.json(p, "CoauthorPairCandidate")
              )
            case Left(e) => throw new IllegalStateException(s"invalid pair: ${e.message}")
          }
        }
      }
    }
  }
}

/** J08 reducer. Collapses repeated identical pairs (counted) and writes `pairs` sorted by key. */
final class PairReducer extends ReduceLogic {
  override def trackGroups: Boolean = true
  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit = {
    em.count(Ctr.Duplicate, (values.size - 1).toLong)
    em.emit("pairs", Keys.partitionKeyOf(key), values.min(using Utf8Order.ordering))
    em.count(Ctr.EmittedPair, 1)
  }
}

object PairReducer {
  val Tx = "hadoop.coauthor-pair-expansion"
}
