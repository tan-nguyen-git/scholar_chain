package scholarchain.hadoop.blocking

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.TaskEnv
import scholarchain.hadoop.testkit.Fx

/** Builders shared by the J05 and J06 specs. */
object BlockFx {

  val PolicyResource = "/policy/match-policy-researcher-v1.json"
  val VectorResource = "/golden/er-blocking-vectors-v2.jsonl"

  def resourceText(name: String): String = {
    val in = getClass.getResourceAsStream(name)
    require(in != null, s"missing test resource $name")
    try new String(in.readAllBytes(), UTF_8)
    finally in.close()
  }

  /** The er-researcher-v1 policy JSON (a copy of the entity-resolution reference resource). */
  def referencePolicy: String = resourceText(PolicyResource).trim

  /** The reference policy with another block size and oversize policy (kinds unchanged). */
  def policy(maxBlockSize: Int, oversize: String = "FALLBACK_KEYS"): String = {
    val o = ujson.read(referencePolicy)
    o("maxBlockSize") = maxBlockSize
    o("oversizePolicy") = oversize
    o("policyVersion") = s"er-researcher-v1-test-max$maxBlockSize"
    ujson.write(o)
  }

  def conf(policyJson: String): org.apache.hadoop.conf.Configuration = {
    val c = new org.apache.hadoop.conf.Configuration()
    c.set(BlockingPolicy.ConfKey, policyJson)
    c
  }

  def env(c: org.apache.hadoop.conf.Configuration, task: Int = 0): TaskEnv = new TaskEnv {
    override def taskIndex: Int = task
    override def workDir: String = "."
    override def hadoopConf: org.apache.hadoop.conf.Configuration = c
  }

  /** A validated work record. `orcids` and `affiliations` are keyed by 1-based author position. */
  def work(
      workId: String,
      source: SourceType,
      datasetId: String,
      version: String,
      record: String,
      names: Seq[String],
      year: Option[Int] = Some(2020),
      orcids: Map[Int, String] = Map.empty,
      affiliations: Map[Int, Vector[String]] = Map.empty,
      venueId: Option[String] = None,
      title: String = "A title"
  ): WorkRecord = {
    val cfg = Fx.cfg(datasetId, version)
    val ref = SourceRef(source, datasetId, version, record)
    val prov = Build.provenance(cfg, "hadoop.test", Seq(ref))
    val authors = names.zipWithIndex.map { (n, i) =>
      AuthorMention
        .create(
          workId,
          i + 1,
          n,
          Names.normalize(n),
          orcids.get(i + 1),
          None,
          affiliations.getOrElse(i + 1, Vector.empty),
          prov
        )
        .fold(e => throw new IllegalStateException(e.message), identity)
    }.toVector
    val w = WorkRecord(
      WorkRecord.family.current,
      workId,
      source,
      record,
      title,
      Names.normalizeTitle(title),
      year,
      venueId,
      None,
      None,
      authors,
      None,
      prov
    )
    Validation.validate(w).fold(e => throw new IllegalStateException(e.message), identity)
  }

  def dblpWork(key: String, names: Seq[String], year: Option[Int] = Some(2020)): WorkRecord =
    work(s"dblp:$key", SourceType.Dblp, "dblp", "2026-11-01", key, names, year)

  def workLine(w: WorkRecord, file: String = "works/part-0", offset: Long = 0L): String =
    WorkLine
      .encode(WorkLine(file, offset, w))
      .fold(m => throw new IllegalStateException(m), identity)

  /** Writes `workId<TAB>WorkLine` lines as the J01 `works` directory layout (plain text part). */
  def writeWorks(dir: NioPath, works: Seq[WorkRecord]): NioPath = {
    val worksDir = dir.resolve("works")
    Files.createDirectories(worksDir)
    val lines = works.zipWithIndex.map((w, i) =>
      s"${w.workId}\t${workLine(w, "works/part-0", i.toLong * 100)}"
    )
    Files.write(worksDir.resolve("part-m-00000"), (lines.mkString("\n") + "\n").getBytes(UTF_8))
    worksDir
  }

  def mentionId(workId: String, pos: Int): String =
    StableIds.mentionId(workId, pos).fold(m => throw new IllegalStateException(m), identity)
}
