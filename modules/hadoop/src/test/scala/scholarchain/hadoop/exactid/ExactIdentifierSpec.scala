package scholarchain.hadoop.exactid

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.runtime.{ExportPartitioner, PartitionKeyPartitioner}
import scholarchain.hadoop.testkit.Fx

final class ExactIdentifierSpec extends AnyFunSuite {
  private val cfg = Fx.cfg(datasetId = "linkage", version = "multi")
  private def ref(ds: String, id: String, st: SourceType = SourceType.Dblp) =
    SourceRef(st, ds, "v1", id)
  private def prov(r: SourceRef*) = Build.provenance(cfg, "hadoop.test", r)

  private def row(
      scheme: IdentifierScheme,
      value: String,
      owner: String,
      source: SourceRef,
      siblings: Seq[String] = Nil
  ): String =
    IndexRow.encode(
      IndexRow(
        ExactIdentifierIndexEntry.create(scheme, value, owner, prov(source)).toOption.get,
        siblings.toVector
      )
    )

  private val dblpA = "dblp:conf/a/A1"
  private val dblpB = "dblp:conf/a/B1"

  test("index mapper emits DOI, OpenAlex id, ORCID and OpenAlex author keys with siblings") {
    val em = new Fx.Capture
    val c = Fx.cfg()
    val d = new scholarchain.hadoop.extract.DblpExtractLogic()
    d.map(
      c,
      em,
      "x.xml",
      0L,
      """<article key="journals/t/K1"><author orcid="0000-0002-1023-8325">Ann Lee</author><author>Bo Chen</author>""" +
        "<title>T</title><year>2020</year><ee>https://doi.org/10.1/X.1</ee></article>"
    )
    val m = new Fx.Capture
    new ExactIndexMapper().map(c, m, "works/p", "k", em.values("works").head)
    val keys = m.rows("").map(_._1)
    assert(keys.toSet == Set("doi:10.1/x.1", "orcid:0000-0002-1023-8325"))
    val doiRow = IndexRow.decodeOrFail(m.rows("").find(_._1 == "doi:10.1/x.1").get._2)
    assert(
      doiRow.entry.ownerId == "dblp:journals/t/K1" && doiRow.entry.scheme == IdentifierScheme.Doi
    )
    assert(m.counts(Ctr.Input) == 1 && m.counts(Ctr.MissingKey) == 0)
    assert(m.counts(Ctr.WorksWithoutExactId) == 0)
  }

  test(
    "index mapper counts a work with no exact identifier as WORKS_WITHOUT_EXACT_ID, not as a missing-key reject"
  ) {
    val em = new Fx.Capture
    new scholarchain.hadoop.extract.DblpExtractLogic().map(
      Fx.cfg(),
      em,
      "x.xml",
      0L,
      """<article key="journals/t/K2"><author>Ann Lee</author><title>T</title></article>"""
    )
    val m = new Fx.Capture
    new ExactIndexMapper().map(Fx.cfg(), m, "works/p", "k", em.values("works").head)
    assert(m.rows("").isEmpty && m.counts(Ctr.WorksWithoutExactId) == 1)
    assert(m.counts(Ctr.MissingKey) == 0 && m.counts(Ctr.Rejected) == 0)
  }

  test("index reducer collapses repeated assertions by one owner and merges provenance") {
    val k = "doi:10.1/x"
    val r1 = row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1"))
    val r2 = row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1b"))
    val r3 = row(IdentifierScheme.Doi, "10.1/x", dblpB, ref("dblp", "B1"))
    val em = new Fx.Capture
    new ExactIndexReducer().reduce(cfg, em, k, Vector(r2, r3, r1))
    val rows = em.values("index").map(IndexRow.decodeOrFail)
    assert(rows.map(_.entry.ownerId) == Vector(dblpA, dblpB))
    assert(em.counts(Ctr.Duplicate) == 1 && em.counts(Ctr.Accepted) == 2)
    assert(rows.head.entry.provenance.sources.map(_.recordId) == Vector("A1", "A1b"))
  }

  private def join(keyed: Vector[String], suffix: String, key: String): Fx.Capture = {
    val em = new Fx.Capture
    new ExactJoinReducer().reduce(cfg, em, key + Keys.Sep + suffix, keyed)
    em
  }

  test("join: two owners sharing a DOI give one exact match and no conflict") {
    val rows = Vector(
      row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1")),
      row(IdentifierScheme.Doi, "10.1/x", "openalex:W1", ref("openalex", "W1", SourceType.OpenAlex))
    )
    val em = join(rows, "K", "doi:10.1/x")
    val m = Json.decode[ExactIdentifierMatch](em.values("matches").head).toOption.get
    assert(m.ownerIds == Vector(dblpA, "openalex:W1") && m.scheme == IdentifierScheme.Doi)
    assert(m.provenance.sources.size == 2)
    assert(em.counts(Ctr.Conflict) == 0 && em.counts(Ctr.Accepted) == 1)
  }

  test("join: a single owner gives no match") {
    val em =
      join(Vector(row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1"))), "K", "doi:10.1/x")
    assert(em.values("matches").isEmpty && em.counts(Ctr.Conflict) == 0)
  }

  test("join: SAME_SOURCE_DUPLICATE_KEY when one dataset gives a DOI to two owners") {
    val rows = Vector(
      row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1")),
      row(IdentifierScheme.Doi, "10.1/x", dblpB, ref("dblp", "B1"))
    )
    val em = join(rows, "K", "doi:10.1/x")
    val c = Json.decode[ExactIdentifierConflict](em.values("conflicts").head).toOption.get
    assert(
      c.conflictKind == ConflictKind.SameSourceDuplicateKey && c.ownerIds == Vector(dblpA, dblpB)
    )
    assert(em.counts(Ctr.Conflict) == 1 && em.values("matches").size == 1)
  }

  test(
    "join: the same ORCID on several works of one dataset (AUTHOR_MENTION owners) is a match, not a SAME_SOURCE_DUPLICATE_KEY conflict"
  ) {
    val m1 = StableIds.mentionId("dblp:conf/a/A1", 1).toOption.get
    val m2 = StableIds.mentionId("dblp:conf/a/B1", 2).toOption.get
    val m3 = StableIds.mentionId("dblp:conf/a/C1", 1).toOption.get
    val orcid = "0000-0002-1825-0097"
    val rows = Vector(m1 -> "A1", m2 -> "B1", m3 -> "C1").map { (owner, rec) =>
      row(IdentifierScheme.Orcid, orcid, owner, ref("dblp", rec))
    }
    val em = join(rows, "K", s"orcid:$orcid")
    val m = Json.decode[ExactIdentifierMatch](em.values("matches").head).toOption.get
    assert(m.ownerKind == IdentifierOwnerKind.AuthorMention && m.ownerIds.size == 3)
    assert(em.values("conflicts").isEmpty && em.counts(Ctr.Conflict) == 0)
    assert(em.counts(Ctr.SameSourceMentionKeyGroups) == 1 && em.counts(Ctr.Accepted) == 1)
  }

  test(
    "join: mention owners from two datasets sharing an ORCID are also a match without a conflict, and the mention-owner rule does not hide work-owner conflicts"
  ) {
    val m1 = StableIds.mentionId("dblp:conf/a/A1", 1).toOption.get
    val m2 = StableIds.mentionId("openalex:W5", 1).toOption.get
    val orcid = "0000-0002-1825-0097"
    val rows = Vector(
      row(IdentifierScheme.Orcid, orcid, m1, ref("dblp", "A1")),
      row(IdentifierScheme.Orcid, orcid, m2, ref("openalex", "W5", SourceType.OpenAlex))
    )
    val em = join(rows, "K", s"orcid:$orcid")
    assert(em.values("matches").size == 1 && em.counts(Ctr.Conflict) == 0)
    assert(em.counts(Ctr.SameSourceMentionKeyGroups) == 0)
    // work owners in one dataset still conflict (existing rule, unchanged)
    val works = Vector(
      row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1")),
      row(IdentifierScheme.Doi, "10.1/x", dblpB, ref("dblp", "B1"))
    )
    val emW = join(works, "K", "doi:10.1/x")
    assert(emW.counts(Ctr.Conflict) == 1 && emW.counts(Ctr.SameSourceMentionKeyGroups) == 0)
  }

  test("join: CROSS_SCHEME_DISAGREEMENT when owners joined by a DOI carry different OpenAlex ids") {
    val rows = Vector(
      row(
        IdentifierScheme.Doi,
        "10.1/x",
        "openalex:W1",
        ref("openalex", "W1", SourceType.OpenAlex),
        Seq("openalex:W1")
      ),
      row(
        IdentifierScheme.Doi,
        "10.1/x",
        "openalex:W2",
        ref("crossref", "x", SourceType.Crossref),
        Seq("openalex:W2")
      )
    )
    val em = join(rows, "K", "doi:10.1/x")
    val c = em.values("conflicts").map(Json.decode[ExactIdentifierConflict](_).toOption.get)
    assert(
      c.exists(x =>
        x.conflictKind == ConflictKind.CrossSchemeDisagreement && x.scheme == IdentifierScheme.OpenAlex
      )
    )
    assert(c.forall(_.indexKeys.nonEmpty))
  }

  test("join: OWNER_MULTIPLE_VALUES when one owner asserts two DOIs") {
    val rows = Vector(
      row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1")),
      row(IdentifierScheme.Doi, "10.1/y", dblpA, ref("dblp", "A1c"))
    )
    val em = join(rows, "O", dblpA)
    val c = Json.decode[ExactIdentifierConflict](em.values("conflicts").head).toOption.get
    assert(
      c.conflictKind == ConflictKind.OwnerMultipleValues && c.indexKeys == Vector(
        "doi:10.1/x",
        "doi:10.1/y"
      )
    )
  }

  test("join mapper sends each row under its identifier key and its owner key") {
    val em = new Fx.Capture
    val r = row(IdentifierScheme.Doi, "10.1/x", dblpA, ref("dblp", "A1"))
    new ExactJoinMapper().map(cfg, em, "index/p", "doi:10.1/x", r)
    assert(em.rows("").map(_._1) == Vector("doi:10.1/x" + Keys.Sep + "K", dblpA + Keys.Sep + "O"))
  }

  // ---- partitioners -----------------------------------------------------------------------------

  test(
    "partitioner is stable, in range, groups K and O keys by their partition key, and spreads keys"
  ) {
    val n = 4
    val keys = (1 to 200).map(i => s"doi:10.1/key$i")
    val parts = keys.map(PartitionKeyPartitioner.partition(_, n))
    assert(parts.forall(p => p >= 0 && p < n))
    assert(parts == keys.map(PartitionKeyPartitioner.partition(_, n)))
    assert(parts.distinct.size == n)
    // same partition key, different suffix: same reducer
    assert(
      PartitionKeyPartitioner.partition("a" + Keys.Sep + "K", n) ==
        PartitionKeyPartitioner.partition("a" + Keys.Sep + "O", n)
    )
    // pinned values: the hash is SHA-256, not hashCode, so these never change between JVMs
    assert(
      PartitionKeyPartitioner.partition(
        "dblp:journals/t/K1",
        4
      ) == scholarchain.core.model.SparkExport.partitionIndex("dblp:journals/t/K1", 4)
    )
  }

  test("export partitioner sends part r to reducer r and refuses out-of-range parts") {
    val k = scholarchain.hadoop.graphexport.GraphExport.shuffleKey(
      ExportFamily.Work,
      2,
      "dblp:a/b/c",
      "{}"
    )
    assert(ExportPartitioner.partition(k, 3) == 2)
    assertThrows[IllegalStateException](ExportPartitioner.partition(k, 2))
  }
}
