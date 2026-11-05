package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}

import scholarchain.core.ids.RunIds
import scholarchain.core.json.Json
import scholarchain.core.model.SourceRef
import scholarchain.entityresolution.features.FeatureConfig
import scholarchain.entityresolution.io.{ApiSampleInput, CohortInput}
import scholarchain.entityresolution.matching.PolicyStore

/** Shared `key=value` argument parsing for the command-line entry points. */
object Args {
  def parse(args: Array[String]): Map[String, String] =
    args.toVector.map { a =>
      a.indexOf('=') match {
        case -1 => sys.error(s"expected key=value, got '$a'")
        case i => a.substring(0, i) -> a.substring(i + 1)
      }
    }.toMap

  def required(m: Map[String, String], k: String): String =
    m.getOrElse(k, sys.error(s"missing required argument $k=<value>"))
}

/**
 * Writes the label-free review queue.
 *
 * {{{
 * ReviewQueueMain cohort=<dblp-N.jsonl.gz> out=<dir> [samples=<datasets/samples>] [seed=review-v1]
 *   [target=420] [tuning=30] [run=<run id>] [decided=<ISO instant>] [code=<revision>]
 * }}}
 *
 * Output: `review-queue.jsonl` (core ReviewItem, no label, no score), `review-context.jsonl`
 * (display facts from source records for the human reviewer) and `review-queue-report.json`
 * (availability and selection per stratum and split, plan, policy version and digest). Reads no
 * label. Local and offline.
 */
object ReviewQueueMain {

  private def sourceRefJson(r: SourceRef): ujson.Value =
    ujson.Obj(
      "datasetId" -> r.datasetId,
      "datasetVersion" -> r.datasetVersion,
      "recordId" -> r.recordId,
      "source" -> r.source.wire
    )

  private def optJson[A](o: Option[A])(f: A => ujson.Value): ujson.Value =
    o.map(f).getOrElse(ujson.Null)

  private def sideJson(s: Side): ujson.Value =
    ujson.Obj(
      "coauthors" -> ujson.Arr.from(s.coauthors.map(ujson.Str(_))),
      "mentionId" -> s.mentionId,
      "name" -> s.name,
      "position" -> s.position,
      "sourceRef" -> sourceRefJson(s.sourceRef),
      "teamSize" -> s.teamSize,
      "title" -> s.title,
      "venueKey" -> optJson(s.venueKey)(ujson.Str(_)),
      "year" -> optJson(s.year)(y => ujson.Num(y.toDouble))
    )

  def main(argv: Array[String]): Unit = {
    val a = Args.parse(argv)
    val out = Paths.get(Args.required(a, "out"))
    val seed = a.getOrElse("seed", "review-v1")
    val policy = PolicyStore.default
    val cfg = FeatureConfig.default
    val plan = QueuePlan.default(
      seed,
      a.get("target").map(_.toInt).getOrElse(420),
      a.get("tuning").map(_.toInt).getOrElse(30)
    )
    val cohort = CohortInput.load(Paths.get(Args.required(a, "cohort")))
    val extra = a.get("samples").map(Paths.get(_)).toVector.flatMap { dir =>
      ApiSampleInput.loadOpenAlex(dir.resolve("openalex")) ++
        ApiSampleInput.loadCrossref(dir.resolve("crossref"))
    }
    val mentions = (cohort.mentions ++ extra).sortBy(_.mentionId)
    val gen = new ReviewQueueGenerator(
      policy,
      cfg,
      plan,
      a.getOrElse("run", RunIds.newRunId()),
      "er-review-queue-v1",
      a.get("code")
    )
    val t0 = System.nanoTime()
    val result = gen.generate(mentions)
    val seconds = (System.nanoTime() - t0) / 1e9

    Files.createDirectories(out)
    write(
      out.resolve("review-queue.jsonl"),
      result.items.map(i => Json.encode(i).fold(e => sys.error(e.message), identity))
    )
    write(
      out.resolve("review-context.jsonl"),
      result.contexts.map(c =>
        ujson.write(
          ujson.Obj(
            "itemId" -> c.itemId,
            "source" -> sideJson(c.source),
            "target" -> sideJson(c.target)
          ),
          sortKeys = true
        )
      )
    )
    val report = ujson.Obj(
      "policyVersion" -> policy.policyVersion,
      "policyDigest" -> PolicyStore.digest(policy),
      "featureSetVersion" -> cfg.featureSetVersion,
      "seed" -> seed,
      "tuningPercent" -> plan.tuningPercent,
      "target" -> plan.target,
      "mentions" -> mentions.size,
      "cohortWorks" -> cohort.works,
      "cohortInputRejects" -> cohort.rejects.size,
      "itemsProduced" -> result.items.size,
      "bySplit" -> ujson.Obj.from(
        result.items
          .groupBy(_.split.wire)
          .toVector
          .sortBy(_._1)
          .map((k, v) => k -> ujson.Num(v.size.toDouble))
      ),
      "byPath" -> ujson.Obj.from(
        result.items
          .groupBy(_.matchPath.wire)
          .toVector
          .sortBy(_._1)
          .map((k, v) => k -> ujson.Num(v.size.toDouble))
      ),
      "counters" -> ujson.Obj.from(
        result.counters.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
      ),
      "buckets" -> ujson.Arr.from(result.buckets.map { b =>
        ujson.Obj(
          "available" -> b.available.toDouble,
          "quota" -> b.quota,
          "selected" -> b.selected,
          "split" -> b.split,
          "stratum" -> b.stratum
        )
      }),
      "elapsedSecondsLocalNotScalingEvidence" -> seconds
    )
    Files.write(
      out.resolve("review-queue-report.json"),
      ujson.write(report, indent = 2, sortKeys = true).getBytes(UTF_8)
    )
    println(s"wrote ${result.items.size} items to $out")
  }

  private def write(p: Path, lines: Iterable[String]): Unit = {
    Files.write(p, (lines.mkString("\n") + "\n").getBytes(UTF_8))
    ()
  }
}
