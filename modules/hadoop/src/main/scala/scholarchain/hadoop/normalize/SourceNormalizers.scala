package scholarchain.hadoop.normalize

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{DblpRecordParser, OffsetMapLogic}

/** Per-record context handed to a normalizer. */
final class NormCtx(
    val cfg: RunConfig,
    val em: Emitter,
    val sink: RejectSink,
    val file: String,
    val offset: Long,
    val raw: String,
    val tx: String,
    val inputId: String = ""
) {
  def ref(recordId: String, source: SourceType): SourceRef =
    SourceRef(source, cfg.datasetId, cfg.datasetVersion, recordId)

  def prov(source: SourceType, recordId: String): Provenance =
    Build.provenance(cfg, tx, Seq(ref(recordId, source)))

  def reject(
      source: SourceType,
      recordId: String,
      reason: RejectReason,
      detail: String,
      key: Option[String]
  ): Unit = sink.reject(ref(recordId, source), reason, detail, file, Some(offset), key, raw)

  /**
   * The F4 year rule shared with DBLP ([[DblpRecordParser.asciiYear]]): an absent or null year is
   * no year and no problem; ASCII digits within [1000, 9999] (a JSON integer or a string) is the
   * year; anything else (fractional, non-numeric, non-ASCII digits, out of range) is no year plus
   * the offending text, to be reported by [[reportBadYear]] once the work is accepted.
   */
  def yearOf(v: Option[ujson.Value]): (Option[Int], Option[String]) = v match {
    case None | Some(ujson.Null) => (None, None)
    case Some(x) =>
      val text = x match {
        case ujson.Str(s) => s
        case ujson.Num(d) if d.isWhole && Math.abs(d) < 1e15 => d.toLong.toString
        case ujson.Num(d) => d.toString
        case other => ujson.write(other)
      }
      DblpRecordParser.asciiYear(text) match {
        case Some(y) => (Some(y), None)
        case _ => (None, Some(text))
      }
  }

  /** Field-level INVALID_VALUE line plus YEAR_UNPARSABLE; the work itself is not rejected. */
  def reportBadYear(
      source: SourceType,
      recordId: String,
      key: Option[String],
      bad: Option[String]
  ): Unit = bad.foreach { text =>
    em.count(Ctr.YearUnparsable, 1)
    sink.line(
      ref(recordId, source),
      RejectReason.InvalidValue,
      s"field year: unparsable or out-of-range value '${text.take(40)}' omitted from the work",
      file,
      Some(offset),
      key,
      raw
    )
  }

  def accept(source: SourceType, recordId: String, work: WorkRecord): Unit =
    WorkLine.encode(WorkLine(file, offset, work, inputId)) match {
      case Right(line) =>
        em.emit("works", work.workId, line)
        em.count(Ctr.Accepted, 1)
      case Left(msg) =>
        reject(source, recordId, RejectReason.SchemaFailure, msg, Some(recordId))
    }
}

/** JSON navigation helpers. */
private object J {
  def at(v: ujson.Value, path: String*): Option[ujson.Value] =
    path.foldLeft(Option(v)) { (cur, k) =>
      cur.flatMap {
        case o: ujson.Obj => o.value.get(k).filter(_ != ujson.Null)
        case _ => None
      }
    }
  def text(v: Option[ujson.Value]): Option[String] =
    v.collect { case ujson.Str(s) => s.trim }.filter(_.nonEmpty)
  def text(v: ujson.Value, path: String*): Option[String] = text(at(v, path*))
  def arr(v: Option[ujson.Value]): Vector[ujson.Value] =
    v.collect { case ujson.Arr(a) => a.toVector }.getOrElse(Vector.empty)
  def int(v: Option[ujson.Value]): Option[Int] = v.flatMap {
    case ujson.Num(d) if d.isWhole && d >= 0 && d <= Int.MaxValue => Some(d.toInt)
    case ujson.Str(s) => s.trim.toIntOption
    case _ => None
  }
  def lastSegment(url: String): String = url.substring(url.lastIndexOf('/') + 1)
}

/** Base for the three JSON normalizers (J02): parses, counts input, delegates. */
abstract class JsonNormalizeLogic(source: SourceType, val tx: String) extends OffsetMapLogic {

  /** Normalizes one parsed source record. Must not throw for data errors; reject instead. */
  protected def normalize(ctx: NormCtx, json: ujson.Value): Unit

  final override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      offset: Long,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val file = Build.relativeInput(cfg, inputFile)
    val ctx = new NormCtx(
      cfg,
      em,
      new RejectSink(cfg, tx, em),
      file,
      offset,
      value,
      tx,
      Build.inputId(cfg, inputFile)
    )
    val base = file.substring(file.lastIndexOf('/') + 1)
    val parsed = try Right(ujson.read(value))
    catch { case e: Exception => Left(e) }
    parsed match {
      case Left(e) =>
        ctx.reject(
          source,
          base,
          RejectReason.MalformedRecord,
          s"${e.getClass.getSimpleName}: ${Option(e.getMessage).getOrElse("")}".take(300),
          None
        )
      case Right(json) =>
        try normalize(ctx, json)
        catch {
          case e: ClassCastException =>
            ctx.reject(
              source,
              base,
              RejectReason.MalformedRecord,
              s"unexpected shape: ${e.getMessage}".take(300),
              None
            )
        }
    }
  }
}

/** OpenAlex works (`/works/<id>` objects). Author search results are refused as unsupported. */
final class OpenAlexNormalizeLogic
    extends JsonNormalizeLogic(SourceType.OpenAlex, "hadoop.normalize-openalex") {
  private val AuthorLocal = "A[1-9][0-9]*".r

  override protected def normalize(ctx: NormCtx, json: ujson.Value): Unit = {
    val base = ctx.file.substring(ctx.file.lastIndexOf('/') + 1)
    json match {
      case ujson.Arr(items) =>
        ctx.reject(
          SourceType.OpenAlex,
          base,
          RejectReason.UnsupportedRecordType,
          s"array of ${items.size} objects (author search result); core has no author-profile record",
          None
        )
      case o: ujson.Obj if o.value.contains("authorships") => work(ctx, o)
      case _ =>
        ctx.reject(
          SourceType.OpenAlex,
          base,
          RejectReason.UnsupportedRecordType,
          "object without authorships (not an OpenAlex work)",
          None
        )
    }
  }

  private def work(ctx: NormCtx, o: ujson.Obj): Unit = {
    val base = ctx.file.substring(ctx.file.lastIndexOf('/') + 1)
    J.text(o, "id") match {
      case None =>
        ctx.reject(SourceType.OpenAlex, base, RejectReason.MissingKey, "work without id", None)
      case Some(idUrl) =>
        val local = J.lastSegment(idUrl)
        def rej(r: RejectReason, d: String): Unit =
          ctx.reject(SourceType.OpenAlex, local, r, d, Some(local))
        StableIds.openAlexWorkId(idUrl) match {
          case Left(msg) => rej(RejectReason.MalformedIdentifier, msg)
          case Right(workId) =>
            val doi = J.text(o, "doi").map(StableIds.normalizeDoi)
            val title = J.text(o, "title").orElse(J.text(o, "display_name")).map(Names.clean)
            if (doi.exists(_.isLeft))
              rej(RejectReason.MalformedIdentifier, doi.get.left.toOption.get)
            else if (title.isEmpty) rej(RejectReason.MissingRequiredField, "work without title")
            else {
              val prov = ctx.prov(SourceType.OpenAlex, local)
              val (year, badYear) = ctx.yearOf(J.at(o, "publication_year"))
              val built = authorships(ctx, o, workId, local, prov)
              built match {
                case Left(msg) => rej(RejectReason.MissingRequiredField, msg)
                case Right((mentions, institutions)) =>
                  val venue = J
                    .text(o, "primary_location", "source", "id")
                    .map(u => s"openalex:${J.lastSegment(u)}")
                    .filter(StableIds.isVenueId)
                  val work = WorkRecord(
                    WorkRecord.family.current,
                    workId,
                    SourceType.OpenAlex,
                    local,
                    title.get,
                    Names.normalizeTitle(title.get),
                    year,
                    venue,
                    doi.flatMap(_.toOption),
                    None,
                    mentions,
                    None,
                    prov
                  )
                  Validation.validate(work) match {
                    case Left(e) => rej(RejectReason.SchemaFailure, e.message)
                    case Right(valid) =>
                      ctx.accept(SourceType.OpenAlex, local, valid)
                      ctx.reportBadYear(SourceType.OpenAlex, local, Some(local), badYear)
                      topics(ctx, o, local, prov)
                      institutions.foreach { i =>
                        ctx.em.emit("institutions", i.institutionId, Build.json(i, "Institution"))
                        ctx.em.count("INSTITUTIONS_EMITTED", 1)
                      }
                  }
              }
            }
        }
    }
  }

  private def authorships(
      ctx: NormCtx,
      o: ujson.Obj,
      workId: String,
      local: String,
      prov: Provenance
  ): Either[String, (Vector[AuthorMention], Vector[Institution])] = {
    val institutions = scala.collection.mutable.LinkedHashMap.empty[String, Institution]
    val mentions = Vector.newBuilder[AuthorMention]
    var failure: Option[String] = None
    J.arr(J.at(o, "authorships")).zipWithIndex.foreach { case (a, i) =>
      if (failure.isEmpty) {
        val position = i + 1
        val name = J
          .text(a, "raw_author_name")
          .orElse(J.text(a, "author", "display_name"))
          .map(Names.clean)
          .filter(_.nonEmpty)
        val orcidRaw = J.text(a, "author", "orcid")
        val orcid = orcidRaw
          .flatMap(r => StableIds.orcidResearcherId(r).toOption)
          .map(_.stripPrefix("orcid:"))
        if (orcidRaw.nonEmpty && orcid.isEmpty) {
          ctx.em.count(Ctr.IdentifierAssertionsRejected, 1)
          ctx.sink.line(
            ctx.ref(local, SourceType.OpenAlex),
            RejectReason.MalformedIdentifier,
            s"authorship $position: invalid ORCID '${orcidRaw.get}' omitted from the mention",
            ctx.file,
            Some(ctx.offset),
            Some(local),
            ctx.raw
          )
        }
        val authorId = J.text(a, "author", "id").map(J.lastSegment).filter(AuthorLocal.matches)
        val affiliations = J
          .arr(J.at(a, "institutions"))
          .flatMap { inst =>
            J.text(inst, "id")
              .map(J.lastSegment)
              .map(l => s"openalex:$l")
              .filter(StableIds.isInstitutionId)
              .map { id =>
                if (!institutions.contains(id))
                  institution(ctx, inst, id, local).foreach(institutions.update(id, _))
                id
              }
          }
          .distinct
        name match {
          case None => failure = Some(s"authorship $position without a name")
          case Some(n) =>
            AuthorMention.create(
              workId,
              position,
              n,
              Names.normalize(n),
              orcid,
              authorId,
              affiliations,
              prov
            ) match {
              case Left(e) => failure = Some(e.message)
              case Right(m) => mentions += m
            }
        }
      }
    }
    failure.toLeft((mentions.result(), institutions.values.toVector))
  }

  private def institution(
      ctx: NormCtx,
      inst: ujson.Value,
      id: String,
      local: String
  ): Option[Institution] = {
    val name = J.text(inst, "display_name").map(Names.clean)
    val ror = J.text(inst, "ror").map(J.lastSegment).filter(r => StableIds.RorShape.matches(r))
    val country = J.text(inst, "country_code").map(_.toUpperCase(java.util.Locale.ROOT))
    name.flatMap { n =>
      val i = Institution(
        Institution.family.current,
        id,
        n,
        country.filter(_.matches("[A-Z]{2}")),
        ror,
        Map("openalex" -> id.stripPrefix("openalex:")),
        ctx.prov(SourceType.OpenAlex, local)
      )
      Validation.validate(i) match {
        case Right(v) => Some(v)
        case Left(e) =>
          ctx.em.count(Ctr.SchemaFailure, 1)
          ctx.sink.line(
            ctx.ref(local, SourceType.OpenAlex),
            RejectReason.SchemaFailure,
            s"institution $id: ${e.message}".take(300),
            ctx.file,
            Some(ctx.offset),
            Some(local),
            ctx.raw
          )
          None
      }
    }
  }

  private def topics(ctx: NormCtx, o: ujson.Obj, local: String, prov: Provenance): Unit = {
    val seen = scala.collection.mutable.LinkedHashSet.empty[String]
    J.arr(J.at(o, "topics")).foreach { t =>
      val id = J.text(t, "id").map(u => s"openalex:${J.lastSegment(u)}")
      val name = J.text(t, "display_name").map(Names.clean)
      (id, name) match {
        case (Some(i), Some(n)) if StableIds.isTopicId(i) && seen.add(i) =>
          val topic = Topic(
            Topic.family.current,
            i,
            n,
            "openalex-topics",
            ctx.cfg.datasetVersion,
            None,
            prov
          )
          Validation.validate(topic) match {
            case Right(v) =>
              ctx.em.emit("topics", i, Build.json(v, "Topic"))
              ctx.em.count("TOPICS_EMITTED", 1)
            case Left(e) =>
              ctx.em.count(Ctr.SchemaFailure, 1)
              ctx.sink.line(
                ctx.ref(local, SourceType.OpenAlex),
                RejectReason.SchemaFailure,
                s"topic $i: ${e.message}".take(300),
                ctx.file,
                Some(ctx.offset),
                Some(local),
                ctx.raw
              )
          }
        case _ => ()
      }
    }
  }
}

/** Crossref works (`{"message": {...}}` as returned by `/works/<doi>`). */
final class CrossrefNormalizeLogic
    extends JsonNormalizeLogic(SourceType.Crossref, "hadoop.normalize-crossref") {
  override protected def normalize(ctx: NormCtx, json: ujson.Value): Unit = {
    val base = ctx.file.substring(ctx.file.lastIndexOf('/') + 1)
    J.at(json, "message") match {
      case None =>
        ctx.reject(
          SourceType.Crossref,
          base,
          RejectReason.UnsupportedRecordType,
          "no message object",
          None
        )
      case Some(m) =>
        J.text(m, "DOI") match {
          case None =>
            ctx.reject(
              SourceType.Crossref,
              base,
              RejectReason.MissingKey,
              "message without DOI",
              None
            )
          case Some(rawDoi) =>
            StableIds.normalizeDoi(rawDoi) match {
              case Left(msg) =>
                ctx.reject(SourceType.Crossref, rawDoi, RejectReason.MalformedIdentifier, msg, None)
              case Right(doi) =>
                def rej(r: RejectReason, d: String): Unit =
                  ctx.reject(SourceType.Crossref, doi, r, d, Some(doi))
                val title =
                  J.arr(J.at(m, "title")).headOption.flatMap(t => J.text(Some(t))).map(Names.clean)
                if (title.isEmpty) rej(RejectReason.MissingRequiredField, "work without title")
                else {
                  val prov = ctx.prov(SourceType.Crossref, doi)
                  val workId = s"doi:$doi"
                  val (year, badYear) = ctx.yearOf(
                    J.arr(J.at(m, "issued", "date-parts"))
                      .headOption
                      .flatMap(p => J.arr(Some(p)).headOption)
                  )
                  val authors = J.arr(J.at(m, "author")).zipWithIndex.map { case (a, i) =>
                    val givenName = J.text(a, "given").getOrElse("")
                    val familyName = J.text(a, "family").getOrElse("")
                    val name = Names.clean(
                      if (givenName.isEmpty && familyName.isEmpty) J.text(a, "name").getOrElse("")
                      else s"$givenName $familyName"
                    )
                    val orcidRaw = J.text(a, "ORCID")
                    val orcid = orcidRaw
                      .flatMap(r => StableIds.orcidResearcherId(r).toOption)
                      .map(_.stripPrefix("orcid:"))
                    if (orcidRaw.nonEmpty && orcid.isEmpty) {
                      ctx.em.count(Ctr.IdentifierAssertionsRejected, 1)
                      ctx.sink.line(
                        ctx.ref(doi, SourceType.Crossref),
                        RejectReason.MalformedIdentifier,
                        s"author ${i + 1}: invalid ORCID '${orcidRaw.get}' omitted",
                        ctx.file,
                        Some(ctx.offset),
                        Some(doi),
                        ctx.raw
                      )
                    }
                    if (name.isEmpty) Left(s"author ${i + 1} without a name")
                    else
                      AuthorMention
                        .create(
                          workId,
                          i + 1,
                          name,
                          Names.normalize(name),
                          orcid,
                          None,
                          Vector.empty,
                          prov
                        )
                        .left
                        .map(_.message)
                  }
                  authors.collectFirst { case Left(msg) => msg } match {
                    case Some(msg) => rej(RejectReason.MissingRequiredField, msg)
                    case None =>
                      val work = WorkRecord(
                        WorkRecord.family.current,
                        workId,
                        SourceType.Crossref,
                        doi,
                        title.get,
                        Names.normalizeTitle(title.get),
                        year,
                        None,
                        Some(doi),
                        None,
                        authors.collect { case Right(a) => a },
                        None,
                        prov
                      )
                      Validation.validate(work) match {
                        case Left(e) => rej(RejectReason.SchemaFailure, e.message)
                        case Right(valid) =>
                          ctx.accept(SourceType.Crossref, doi, valid)
                          ctx.reportBadYear(SourceType.Crossref, doi, Some(doi), badYear)
                      }
                  }
                }
            }
        }
    }
  }
}

/**
 * ORCID public-API records. Each work group with a DOI becomes a WorkRecord with no author list:
 * ORCID states that the iD claims the work, not a byline, so no author position is invented. The
 * ORCID iD survives in `sourceRecordId` and in the provenance record id (`<iD>/work/<put-code>`).
 * Profile fields (names, employment, external ids) have no core record and are not mapped.
 */
final class OrcidNormalizeLogic
    extends JsonNormalizeLogic(SourceType.Orcid, "hadoop.normalize-orcid") {
  override protected def normalize(ctx: NormCtx, json: ujson.Value): Unit = {
    val base = ctx.file.substring(ctx.file.lastIndexOf('/') + 1)
    val idRaw =
      J.text(json, "orcid-identifier", "path").orElse(J.text(json, "path").map(_.stripPrefix("/")))
    idRaw match {
      case None =>
        ctx.reject(
          SourceType.Orcid,
          base,
          RejectReason.MissingKey,
          "profile without orcid-identifier.path",
          None
        )
      case Some(raw) =>
        StableIds.orcidResearcherId(raw) match {
          case Left(msg) =>
            ctx.reject(SourceType.Orcid, base, RejectReason.MalformedIdentifier, msg, None)
          case Right(rid) =>
            val orcid = rid.stripPrefix("orcid:")
            J.arr(J.at(json, "activities-summary", "works", "group")).zipWithIndex.foreach {
              case (group, gi) => work(ctx, orcid, group, gi)
            }
        }
    }
  }

  private def work(ctx: NormCtx, orcid: String, group: ujson.Value, gi: Int): Unit = {
    val summary = J.arr(J.at(group, "work-summary")).headOption
    val put = summary.flatMap(s => J.at(s, "put-code")).map {
      case ujson.Num(d) => d.toLong.toString
      case other => other.toString
    }
    val recordId = s"$orcid/work/${put.getOrElse(s"group-$gi")}"
    def rej(r: RejectReason, d: String): Unit =
      ctx.reject(SourceType.Orcid, recordId, r, d, Some(recordId))
    summary match {
      case None => rej(RejectReason.MissingRequiredField, "work group without work-summary")
      case Some(s) =>
        val ids = J.arr(J.at(group, "external-ids", "external-id")) ++ J.arr(
          J.at(s, "external-ids", "external-id")
        )
        val doiRaw = ids
          .filter(e => J.text(e, "external-id-type").exists(_.equalsIgnoreCase("doi")))
          .flatMap(e =>
            J.text(e, "external-id-normalized", "value").orElse(J.text(e, "external-id-value"))
          )
          .headOption
        val title = J.text(s, "title", "title", "value").map(Names.clean)
        doiRaw match {
          case None => rej(RejectReason.MissingKey, "ORCID work without a DOI external id")
          case Some(d) =>
            StableIds.normalizeDoi(d) match {
              case Left(msg) => rej(RejectReason.MalformedIdentifier, msg)
              case Right(doi) =>
                if (title.isEmpty) rej(RejectReason.MissingRequiredField, "work without title")
                else {
                  val prov = ctx.prov(SourceType.Orcid, recordId)
                  val (year, badYear) = ctx.yearOf(J.at(s, "publication-date", "year", "value"))
                  val work = WorkRecord(
                    WorkRecord.family.current,
                    s"doi:$doi",
                    SourceType.Orcid,
                    recordId,
                    title.get,
                    Names.normalizeTitle(title.get),
                    year,
                    None,
                    Some(doi),
                    None,
                    Vector.empty,
                    None,
                    prov
                  )
                  Validation.validate(work) match {
                    case Left(e) => rej(RejectReason.SchemaFailure, e.message)
                    case Right(valid) =>
                      ctx.accept(SourceType.Orcid, recordId, valid)
                      ctx.reportBadYear(SourceType.Orcid, recordId, Some(recordId), badYear)
                  }
                }
            }
        }
    }
  }
}
