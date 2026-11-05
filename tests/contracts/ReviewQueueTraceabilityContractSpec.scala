package scholarchain.contracts

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.adversarial.AdvSupport
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.entityresolution.normalize.Normalize
import scholarchain.entityresolution.review.Split

/**
 * Cross-module contract on the DELIVERED review queue (er-researcher-v1): it decodes completely,
 * every item resolves to real source records, it is label-free, and its split can be recomputed. No
 * label is read or created here.
 */
final class ReviewQueueTraceabilityContractSpec extends AnyFunSuite {

  private val dir: Path =
    AdvSupport.repo.resolve("modules/entity-resolution/review-queue/er-researcher-v1")
  private val queueFile = dir.resolve("review-queue.jsonl")
  private val contextFile = dir.resolve("review-context.jsonl")
  private val reportFile = dir.resolve("review-queue-report.json")
  private val cohortFile =
    AdvSupport.repo.resolve("datasets/scale-cohorts/dblp-2026-11-01/dblp-50000.jsonl.gz")
  private val samples = AdvSupport.repo.resolve("datasets/samples")

  private def lines(p: Path): Vector[String] =
    Files.readAllLines(p, UTF_8).asScala.toVector.filter(_.trim.nonEmpty)

  private val rawLines = lines(queueFile)
  private val decoded: Vector[Either[String, ReviewItem]] =
    rawLines.map(l => Json.decode[ReviewItem](l).left.map(_.message))
  private lazy val items: Vector[ReviewItem] = decoded.collect { case Right(i) => i }

  test("the delivered queue has 420 lines and every line decodes as a valid core ReviewItem") {
    assert(rawLines.size == 420, s"lines: ${rawLines.size}")
    val bad = decoded.zipWithIndex.collect { case (Left(m), i) => s"line ${i + 1}: ${m.take(160)}" }
    assert(bad.isEmpty, bad.take(5).mkString("; "))
    assert(items.size == 420)
  }

  test("item and candidate ids are unique and derived (item id = f(candidate id))") {
    assert(items.map(_.itemId).distinct.size == items.size)
    assert(items.map(_.candidateId).distinct.size == items.size)
    items.foreach { i =>
      assert(Right(i.itemId) == StableIds.reviewItemId(i.candidateId), i.itemId)
      assert(
        Right(i.candidateId) == StableIds.candidateId(i.linkKind, i.sourceRecordId, i.targetId),
        i.candidateId
      )
      assert(i.policyVersion == "er-researcher-v1")
    }
  }

  test("sourceRef and targetRef are distinct records and both appear in provenance.sources") {
    items.foreach { i =>
      assert(i.sourceRef != i.targetRef, s"${i.itemId} pairs a record with itself")
      assert(i.provenance.sources.contains(i.sourceRef), i.itemId)
      assert(i.provenance.sources.contains(i.targetRef), i.itemId)
      assert(
        i.provenance.sources.toSet == Set(i.sourceRef, i.targetRef),
        s"${i.itemId} extra sources"
      )
      assert(i.provenance.pipelineRunId.startsWith("run-"))
      assert(i.provenance.transformationId == "er.review-queue")
    }
  }

  test("the queue file is label-free: exact key set, no label/score/decision-like key anywhere") {
    val allowed = Set(
      "candidateId",
      "itemId",
      "linkKind",
      "matchPath",
      "policyVersion",
      "provenance",
      "schemaVersion",
      "sourceRecordId",
      "sourceRef",
      "split",
      "targetId",
      "targetRef"
    )
    val forbidden =
      "(?i).*(label|score|decision|verdict|confidence|outcome|gold|feature|weight|probab|similar|match(ed|decision)).*".r

    def keysOf(v: ujson.Value): Vector[String] = v match {
      case o: ujson.Obj => o.value.toVector.flatMap((k, x) => k +: keysOf(x))
      case a: ujson.Arr => a.value.toVector.flatMap(keysOf)
      case _ => Vector.empty
    }
    rawLines.foreach { l =>
      val o = ujson.read(l).obj
      assert(
        o.keySet == allowed,
        s"keys: ${o.keySet.diff(allowed)} / missing ${allowed.diff(o.keySet.toSet)}"
      )
      keysOf(ujson.read(l)).foreach { k =>
        // matchPath is the sampling path, a permitted system field; nothing else may look like a result
        if (k != "matchPath")
          assert(!forbidden.pattern.matcher(k).matches(), s"result-like key '$k' in the queue")
      }
    }
  }

  test("the review-context file is label-free and consistent with the queue") {
    val ctx = lines(contextFile).map(ujson.read(_).obj)
    assert(ctx.size == 420)
    val side = Set(
      "coauthors",
      "mentionId",
      "name",
      "position",
      "sourceRef",
      "teamSize",
      "title",
      "venueKey",
      "year"
    )
    val byItem = items.map(i => i.itemId -> i).toMap
    ctx.foreach { c =>
      assert(c.keySet == Set("itemId", "source", "target"), c.keySet.toString)
      val item = byItem(c("itemId").str)
      Seq("source", "target").foreach { s =>
        assert(c(s).obj.keySet.subsetOf(side), s"${c(s).obj.keySet.diff(side)}")
        assert(c(s).obj.keySet.contains("mentionId") && c(s).obj.keySet.contains("sourceRef"))
      }
      assert(c("source")("mentionId").str == item.sourceRecordId)
      assert(c("target")("mentionId").str == item.targetId)
      assert(
        Json
          .decode[SourceRef](ujson.write(c("source")("sourceRef")))
          .toOption
          .contains(item.sourceRef)
      )
      assert(
        Json
          .decode[SourceRef](ujson.write(c("target")("sourceRef")))
          .toOption
          .contains(item.targetRef)
      )
    }
    assert(ctx.map(_("itemId").str).toSet == byItem.keySet)
  }

  test(
    "the split is recomputable from the candidate id and the recorded seed (30 percent tuning)"
  ) {
    val report = ujson.read(Files.readString(reportFile, UTF_8)).obj
    val seed = report("seed").str
    val pct = report("tuningPercent").num.toInt
    val wrong = items.filter(i => Split.of(i.candidateId, seed, pct) != i.split)
    assert(wrong.isEmpty, s"${wrong.size} items differ from the deterministic split")
    val bySplit = items.groupBy(_.split).view.mapValues(_.size).toMap
    assert(bySplit(SplitTag.Evaluation) == 289 && bySplit(SplitTag.Tuning) == 131, bySplit.toString)
    // tuning and evaluation never share a pair
    val t = items.filter(_.split == SplitTag.Tuning).map(_.candidateId).toSet
    val e = items.filter(_.split == SplitTag.Evaluation).map(_.candidateId).toSet
    assert(t.intersect(e).isEmpty)
  }

  test("claimed composition: paths 178/140/80/22; 398 DBLP-DBLP and 22 cross-source pairs") {
    val paths = items.groupBy(_.matchPath).view.mapValues(_.size).toMap
    assert(
      paths == Map(
        MatchPath.ExactId -> 178,
        MatchPath.Probabilistic -> 140,
        MatchPath.LlmAdjudicated -> 80,
        MatchPath.DeterministicBibliographic -> 22
      ),
      paths.toString
    )
    val dblpOnly = items.count(i =>
      i.sourceRef.source == SourceType.Dblp && i.targetRef.source == SourceType.Dblp
    )
    assert(dblpOnly == 398 && items.size - dblpOnly == 22, s"dblp-dblp $dblpOnly")
  }

  // ---- resolution to the real source records ----------------------------------------------------

  private final case class CohortRow(authors: Vector[String])

  private lazy val cohort: Map[String, CohortRow] = {
    val needed = items
      .flatMap(i => Vector(i.sourceRef, i.targetRef))
      .filter(r => r.source == SourceType.Dblp)
      .map(_.recordId)
      .toSet
    val r = new BufferedReader(
      new InputStreamReader(new GZIPInputStream(Files.newInputStream(cohortFile)), UTF_8)
    )
    try
      Iterator
        .continually(r.readLine())
        .takeWhile(_ != null)
        .flatMap { l =>
          val key = "\"dblp_key\": \""
          val s = l.indexOf(key)
          if (s < 0) None
          else {
            val id = l.substring(s + key.length, l.indexOf('"', s + key.length))
            if (!needed.contains(id)) None
            else {
              val o = ujson.read(l).obj
              Some(id -> CohortRow(o("authors").arr.toVector.map(_.obj("name").str)))
            }
          }
        }
        .toMap
    finally r.close()
  }

  test("every DBLP source reference exists in the 50k cohort file (traceable to a source record)") {
    assume(Files.isRegularFile(cohortFile), s"cohort file absent: $cohortFile")
    val missing = items
      .flatMap(i => Vector(i.sourceRef, i.targetRef))
      .filter(_.source == SourceType.Dblp)
      .map(_.recordId)
      .distinct
      .filterNot(cohort.contains)
    assert(missing.isEmpty, s"${missing.size} DBLP records not in the cohort: ${missing.take(5)}")
  }

  test("every non-DBLP reference exists in the bounded OpenAlex/Crossref samples") {
    val refs = items
      .flatMap(i => Vector(i.sourceRef, i.targetRef))
      .filter(_.source != SourceType.Dblp)
      .distinct
    assert(refs.nonEmpty)
    refs.foreach { r =>
      r.source match {
        case SourceType.Crossref =>
          val f = samples.resolve("crossref").resolve(r.recordId.replace('/', '_') + ".json")
          assert(Files.isRegularFile(f), s"no Crossref sample for ${r.recordId}")
        case SourceType.OpenAlex =>
          val hit = Files
            .list(samples.resolve("openalex"))
            .iterator()
            .asScala
            .filter(_.getFileName.toString.startsWith("work-"))
            .exists(f => Files.readString(f, UTF_8).contains(r.recordId))
          assert(hit, s"no OpenAlex sample contains ${r.recordId}")
        case other => fail(s"unexpected source $other")
      }
    }
  }

  test("each mention id is recomputable from its work and byline position, and the name matches") {
    assume(Files.isRegularFile(cohortFile), s"cohort file absent: $cohortFile")
    val ctx = lines(contextFile).map(ujson.read(_).obj).map(c => c("itemId").str -> c).toMap
    var checked = 0
    items.foreach { i =>
      val c = ctx(i.itemId)
      Seq(("source", i.sourceRef, i.sourceRecordId), ("target", i.targetRef, i.targetId)).foreach {
        (side, ref, mid) =>
          if (ref.source == SourceType.Dblp) {
            val pos = c(side)("position").num.toInt
            assert(
              StableIds.mentionId(s"dblp:${ref.recordId}", pos) == Right(mid),
              s"${i.itemId} $side mention id does not match ${ref.recordId} #$pos"
            )
            val row = cohort(ref.recordId)
            assert(pos >= 1 && pos <= row.authors.size, s"${i.itemId} position out of range")
            assert(
              c(side)("teamSize").num.toInt == row.authors.size,
              s"${i.itemId} $side team size"
            )
            assert(
              Normalize.cleanDisplay(row.authors(pos - 1)) == c(side)("name").str,
              s"${i.itemId} $side name differs from the cohort record"
            )
            checked += 1
          }
      }
    }
    assert(checked >= 800, s"only $checked DBLP sides checked")
  }
}
