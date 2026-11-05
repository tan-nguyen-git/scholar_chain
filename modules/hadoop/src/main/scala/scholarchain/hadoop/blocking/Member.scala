package scholarchain.hadoop.blocking

import scholarchain.core.ids.ExactIdentifiers
import scholarchain.core.model.{
  BlockingKeyKind,
  IdentifierScheme,
  SourceRef,
  SourceType,
  WorkRecord
}

/**
 * Everything the blocking jobs know about one author mention: the fields the blocking keys and the
 * six policy-free raw features are defined on. Built only from the work record. It carries no
 * score, decision or label.
 *
 * @param co
 *   `surnameKey|firstInitial` of every other mention on the same work, sorted and distinct
 * @param orcid
 *   the normalized ORCID iD asserted for this mention, if valid
 * @param tag
 *   the input record tag (`WorkLine.tag`), kept so the lowest tag wins deterministically
 */
final case class Member(
    id: String,
    work: String,
    pos: Int,
    teamSize: Int,
    rawName: String,
    source: SourceType,
    datasetId: String,
    datasetVersion: String,
    recordId: String,
    year: Option[Int],
    venue: Option[String],
    orcid: Option[String],
    affiliations: Vector[String],
    co: Vector[String],
    tag: String
) {
  lazy val name: ParsedName = NameKeys.parseName(rawName)
  lazy val nameDe: ParsedName = NameKeys.parseName(rawName, germanExpand = true)

  def sourceRef: SourceRef = SourceRef(source, datasetId, datasetVersion, recordId)

  /**
   * Block keys of this mention for one key kind. Title kinds are not used for researcher blocking.
   */
  def keysFor(kind: BlockingKeyKind): Vector[String] = {
    val names = Vector(name, nameDe).distinct
    val keys: Vector[String] = kind match {
      case BlockingKeyKind.SurnameInitial =>
        names.map(n => s"${n.surnameKey}|${n.firstInitial}") ++
          names.flatMap(n =>
            n.givenNames.headOption
              .filter(_.length > 1)
              .map(g => s"$g|${n.surname.headOption.getOrElse(' ')}")
          )
      case BlockingKeyKind.SurnameInitials => names.map(n => s"${n.surnameKey}|${n.initials}")
      case BlockingKeyKind.FullNameNormalized => names.map(_.full)
      case BlockingKeyKind.SurnameCoauthor =>
        for {
          n <- names
          c <- co.sorted
        } yield s"${n.surnameKey}|${c.takeWhile(_ != '|')}"
      case BlockingKeyKind.SurnameVenueYear =>
        for {
          n <- names
          v <- venue.toVector
          y <- year.toVector
        } yield s"${n.surnameKey}|$v|$y"
      case BlockingKeyKind.SurnameAffiliation =>
        for {
          n <- names
          a <- affiliations.toSet.toVector.sorted
        } yield s"${n.surnameKey}|$a"
      case BlockingKeyKind.TitleSignature | BlockingKeyKind.TitleYear => Vector.empty
    }
    keys.filter(k => k.nonEmpty && !k.startsWith("|")).distinct.sorted
  }

  private def relPos: Double = if (teamSize <= 1) 0.0 else (pos - 1).toDouble / (teamSize - 1)

  /**
   * The policy-free raw features of a pair (feature set `er-features-v1`, `hadoopRaw` entries of
   * the feature catalog): `year_distance`, `same_venue`, `same_orcid`,
   * `relative_position_distance`, `shared_affiliation_count`, `same_dataset`. A feature whose
   * evidence is missing is omitted.
   */
  def rawFeatures(other: Member): Map[String, Double] = {
    val out = scala.collection.mutable.LinkedHashMap.empty[String, Double]
    for (ya <- year; yb <- other.year) out("year_distance") = math.abs(ya - yb).toDouble
    for (va <- venue; vb <- other.venue) out("same_venue") = if (va == vb) 1.0 else 0.0
    for (oa <- orcid; ob <- other.orcid) out("same_orcid") = if (oa == ob) 1.0 else 0.0
    out("relative_position_distance") = math.abs(relPos - other.relPos)
    out("shared_affiliation_count") =
      affiliations.toSet.intersect(other.affiliations.toSet).size.toDouble
    out("same_dataset") = if (datasetId == other.datasetId) 1.0 else 0.0
    out.toMap
  }
}

object Member {

  /** One member per author of `w`. `tag` is the `WorkLine.tag` of the input record. */
  def fromWork(w: WorkRecord, tag: String): Vector[Member] = {
    val ref = w.provenance.sources.head
    val venue =
      if (w.source == SourceType.Dblp) NameKeys.dblpVenueKey(w.sourceRecordId) else w.venueId
    w.authors.map { m =>
      Member(
        m.mentionId,
        w.workId,
        m.position,
        w.authors.size,
        m.rawName,
        w.source,
        ref.datasetId,
        ref.datasetVersion,
        w.sourceRecordId,
        w.year,
        venue,
        m.orcid.flatMap(o => ExactIdentifiers.normalize(IdentifierScheme.Orcid, o).toOption),
        m.affiliationIds.distinct.sorted,
        w.authors
          .filter(_.position != m.position)
          .map(o => NameKeys.coauthorKey(o.rawName))
          .distinct
          .sorted,
        tag
      )
    }
  }

  def encode(m: Member): String = {
    val o = ujson.Obj(
      "id" -> m.id,
      "work" -> m.work,
      "pos" -> m.pos,
      "n" -> m.teamSize,
      "name" -> m.rawName,
      "src" -> m.source.wire,
      "ds" -> m.datasetId,
      "ver" -> m.datasetVersion,
      "rec" -> m.recordId
    )
    m.year.foreach(y => o("year") = y)
    m.venue.foreach(v => o("venue") = v)
    m.orcid.foreach(v => o("orcid") = v)
    o("aff") = ujson.Arr.from(m.affiliations.map(ujson.Str(_)))
    o("co") = ujson.Arr.from(m.co.map(ujson.Str(_)))
    o("tag") = m.tag
    ujson.write(o)
  }

  def decode(s: String): Member =
    try fromJson(ujson.read(s))
    catch {
      case e: Exception =>
        throw new IllegalStateException(s"unreadable block member: ${e.getMessage}", e)
    }

  def fromJson(v: ujson.Value): Member = {
    val o = v.obj
    Member(
      o("id").str,
      o("work").str,
      o("pos").num.toInt,
      o("n").num.toInt,
      o("name").str,
      SourceType.values
        .find(_.wire == o("src").str)
        .getOrElse(throw new IllegalStateException(s"unknown source ${o("src").str}")),
      o("ds").str,
      o("ver").str,
      o("rec").str,
      o.get("year").map(_.num.toInt),
      o.get("venue").map(_.str),
      o.get("orcid").map(_.str),
      o("aff").arr.map(_.str).toVector,
      o("co").arr.map(_.str).toVector,
      o("tag").str
    )
  }

  def toJson(m: Member): ujson.Value = ujson.read(encode(m))
}
