package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath, Paths}

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.RealPipeline.Run
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.{ObjectRef, TableRow, TableRowSourcePort}
import scholarchain.storage.{ProvenanceDepth, StorageClock}
import scholarchain.storage.dynamodb.{DynamoArtifactRegistryStore, DynamoServingTable}
import scholarchain.storage.fakes.{
  FakeDynamoDbClient,
  FakeNeptunedataClient,
  FakeS3Client,
  FakeS3VectorsClient
}
import scholarchain.storage.load.*
import scholarchain.storage.neptune.NeptuneGraphStore
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.{S3VectorsStore, VectorMetadataCodec}

/**
 * PRODUCER AND CONSUMER AGREEMENT ACROSS THE SPARK -> STORAGE BOUNDARY (stage S06 -> S07).
 *
 * The producer is the REAL Spark `AnalyticsRun` of [[RealPipeline]] (authentic Hadoop jobs, real
 * entity resolution, real Spark), and the consumer is the REAL `modules/storage` loaders reading
 * the manifests and Parquet that run wrote, into the in-memory SDK fakes. Nothing is a stand-in
 * except the AWS clients, and nothing here needs the git-ignored bounded export: the producer runs
 * in this JVM, so these tests run in a fresh clone too.
 *
 * WHY THIS SPEC EXISTS. Step (d) shipped with 147 passing module tests and a green gate, and the
 * first contact with a real export refused 56 of 1,062 semantic summaries, because the consumer
 * read `pathLength` where the producer writes `hopCount`, and read `summary.window` for a paper
 * that is never windowed. storage-engineer's own diagnosis was that the fixtures encoded the same
 * wrong assumption as the code. The defect class is therefore: A FIELD NAME, SENTINEL OR REQUIRED
 * VALUE ON WHICH PRODUCER AND CONSUMER DISAGREE WHILE BOTH SIDES' OWN TESTS PASS. The expectations
 * below are derived from the core contract and from what the producer actually writes, never from
 * how the loader happens to read a field.
 *
 * CARRIED CONDITIONS. Identity policy `er-researcher-v1` is untuned and has no gold labels, so no
 * identity, edge or metric asserted here is validated identity truth; the aggregate rows carry the
 * snapshot-level reference `j09-export:<hadoop run id>`, which is not a resolvable source record;
 * and no output row carries the entity-resolution run id. The counts below say what crossed the
 * boundary, not that it is right.
 */
final class SparkExportToStorageLoadContractSpec extends AnyFunSuite {

  private val rows = new TableRowSources()

  private def run: Run = RealPipeline.rich

  private def loadDirectory(r: Run): NioPath = Paths
    .get(
      SparkOutput
        .loadManifestPath(
          r.cfg.outputRoot,
          LoadTarget.Neptune,
          r.cfg.graphPolicyVersion,
          r.sparkRunId
        )
        .fold(e => fail(e), identity)
    )
    .getParent

  private lazy val manifests: LoadManifestSet =
    LoadManifests
      .readAll(loadDirectory(run).toString)
      .fold(e => fail(s"the four manifests of the real export did not read: ${e.render}"), identity)

  private def context(r: Run): LoadContext = LoadContext(
    loadRunId = "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f",
    sourceRunId = r.sparkRunId,
    identityPolicyVersion = r.cfg.identityPolicyVersion,
    graphPolicyVersion = r.cfg.graphPolicyVersion,
    transformationVersion = "1.0.0",
    codeVersion = Some("phase-7-step-f"),
    clock = StorageClock.system
  )

  private def allRefs: Vector[(LoadTarget, Provenance, Vector[OutputTableRef])] = Vector(
    (LoadTarget.Neptune, manifests.neptune.provenance, manifests.neptune.tables),
    (LoadTarget.DynamoDb, manifests.dynamoDb.provenance, manifests.dynamoDb.tables),
    (LoadTarget.S3, manifests.s3.provenance, manifests.s3.tables),
    (LoadTarget.S3Vectors, manifests.s3Vectors.provenance, manifests.s3Vectors.tables)
  )

  /** Every row of one table reference, as the neutral row shape the loaders read. */
  private def rowsOf(ref: OutputTableRef): Vector[TableRow] = {
    val stream = rows.read(ref).fold(e => fail(s"${ref.table.wire}: ${e.render}"), identity)
    try {
      val buffer = scala.collection.mutable.ArrayBuffer.empty[TableRow]
      var finished = false
      while (!finished) stream.next() match {
        case None => finished = true
        case Some(Left(error)) => fail(s"${ref.table.wire}: ${error.render}")
        case Some(Right(row)) => buffer.append(row)
      }
      buffer.toVector
    } finally stream.close()
  }

  private def summariesOf: Vector[SemanticSummary] =
    manifests.s3Vectors.tables.flatMap { ref =>
      val stream = rows.read(ref).fold(e => fail(e.render), identity)
      try
        TableRowSourcePort
          .decodeAll[SemanticSummary](stream)
          .fold(
            e => fail(e.render),
            decoded => { assert(decoded.rejections.isEmpty); decoded.rows }
          )
      finally stream.close()
    }

  // ---- the manifest set -------------------------------------------------------------------------

  test("the four load manifests of a real export are read together, and nothing else is") {
    val directory = loadDirectory(run)
    val names =
      Files.list(directory).toArray.toVector.map(_.asInstanceOf[NioPath].getFileName.toString)
    info(s"the load directory holds ${names.size} entries: ${names.sorted.mkString(", ")}")
    val accepted = names.filter(LoadManifests.isManifestFile)
    assert(accepted.sorted == LoadManifests.expectedFileNames.values.toVector.sorted)
    // A checksum sidecar and a success marker are excluded by construction, not by luck.
    assert(!LoadManifests.isManifestFile(".neptune-load-manifest.json.crc"))
    assert(!LoadManifests.isManifestFile("_SUCCESS"))
    assert(manifests.sourceRunId == run.sparkRunId)
    assert(
      allRefs.map(_._2.pipelineRunId).distinct == Vector(run.sparkRunId),
      "all four manifests must name the producing run"
    )
  }

  test("all four or none: a load directory missing one manifest is refused by name") {
    val copied = Files.createTempDirectory("sc-manifests-missing-")
    LoadManifests.expectedFileNames.foreach { (target, name) =>
      if (target != LoadTarget.DynamoDb)
        Files.copy(loadDirectory(run).resolve(name), copied.resolve(name))
    }
    val error = LoadManifests.readAll(copied.toString).left.getOrElse(fail("a partial set loaded"))
    assert(error.detail.contains("DYNAMODB"), error.detail)
    assert(error.detail.contains("one export"), error.detail)
  }

  test("a manifest set whose four parts name different producing runs is refused") {
    val copied = Files.createTempDirectory("sc-manifests-mixed-")
    LoadManifests.expectedFileNames.foreach { (_, name) =>
      Files.copy(loadDirectory(run).resolve(name), copied.resolve(name))
    }
    // One part is rewritten to name another, equally well-formed, producing run.
    val other = "run-7c0f1e2d-0101-4000-8000-000000000101"
    val file = copied.resolve(LoadManifests.fileNameOf(LoadTarget.S3))
    val json = ujson.read(Files.readString(file))
    json("provenance")("pipelineRunId") = other
    Files.write(file, ujson.write(json).getBytes(UTF_8))
    val error = LoadManifests
      .readAll(copied.toString)
      .left
      .getOrElse(fail("a mixed-run manifest set loaded"))
    assert(error.detail.contains("different producing runs"), error.detail)
  }

  test("every table reference names the run, the graph policy and the window its manifest names") {
    allRefs.foreach { (target, provenance, refs) =>
      assert(refs.nonEmpty, s"$target: no table references")
      refs.foreach { ref =>
        withClue(s"$target ${ref.table.wire} ${ref.uri}: ") {
          // The layout contract of core: the directory of a table names the producing run and the
          // graph policy, so a loader cannot attribute another run's rows to this run.
          assert(ref.uri.contains(s"run=${provenance.pipelineRunId}"))
          assert(ref.uri.contains(s"graph=${run.cfg.graphPolicyVersion}"))
          ref.windowId.foreach { window =>
            if (ref.table.pairScoped) assert(ref.uri.contains(s"pair=$window"))
            else assert(ref.uri.contains(s"window=$window"))
          }
          assert(ref.format == TableFormat.Parquet)
          assert(ref.partitionColumns.isEmpty, "the loaders read unpartitioned part files")
          assert(ref.partitionCount >= 1)
        }
      }
    }
  }

  test("every promised row count is the row count the consumer's reader finds on disk") {
    allRefs.foreach { (target, _, refs) =>
      refs.foreach { ref =>
        withClue(s"$target ${ref.table.wire} ${ref.windowId}: ") {
          val found = rows.rowCount(ref).fold(e => fail(e.render), identity)
          assert(found == ref.recordCount)
        }
      }
    }
    info(
      s"checked ${allRefs.map(_._3.size).sum} table references, " +
        s"${allRefs.map(_._3.map(_.recordCount).sum).sum} rows promised and found"
    )
  }

  test("a manifest the producer can emit but this consumer cannot serve is refused loudly") {
    val client = new FakeNeptunedataClient
    val graph =
      new NeptuneGraphStore("another-graph", client, "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f")
    val error = new NeptuneLoader(graph, rows, context(run))
      .load(manifests.neptune)
      .left
      .getOrElse(fail("a manifest for another graph was loaded"))
    assert(error.detail.contains(manifests.neptune.graphName), error.detail)
    assert(client.nodes.isEmpty && client.edges.isEmpty)
  }

  // ---- the graph --------------------------------------------------------------------------------

  test("the graph load writes exactly the producer's identifiers, and the reload is a no-op") {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(
      manifests.neptune.graphName,
      client,
      "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f"
    )
    val first = new NeptuneLoader(graph, rows, context(run))
      .load(manifests.neptune)
      .fold(e => fail(e.render), identity)
    withClue(first.rejections.map(_.detail).mkString(" | ")) {
      assert(first.rowsRejected == 0L)
    }
    val promised = manifests.neptune.tables.map(_.recordCount).sum
    assert(first.rowsRead == promised)
    assert(first.rowsWritten == promised)

    val nodeIds = manifests.neptune.tables
      .filter(_.table == OutputTable.Nodes)
      .flatMap(rowsOf)
      .flatMap(_.text("nodeId"))
      .distinct
    val edgeIds = manifests.neptune.tables
      .filter(_.table == OutputTable.Edges)
      .flatMap(rowsOf)
      .flatMap(_.text("edgeId"))
      .distinct
    assert(client.nodes.keys.toVector.sorted == nodeIds.sorted)
    assert(client.edges.keys.toVector.sorted == edgeIds.sorted)
    info(s"graph: ${nodeIds.size} nodes and ${edgeIds.size} edges, identifiers copied unchanged")

    val second = new NeptuneLoader(graph, rows, context(run))
      .load(manifests.neptune)
      .fold(e => fail(e.render), identity)
    assert(second.isNoOp)
    assert(second.rowsWritten == 0L)
    assert(client.nodes.size == nodeIds.size && client.edges.size == edgeIds.size)
  }

  test("every coauthor edge the producer exported carries the evidence the consumer reads back") {
    val edges = manifests.neptune.tables
      .filter(_.table == OutputTable.Edges)
      .flatMap(rowsOf)
      .map(row =>
        Json.decode[GraphEdge](ujson.write(row.json)).fold(e => fail(e.message), identity)
      )
      .filter(_.edgeType == EdgeType.CoauthoredWith)
    assert(edges.nonEmpty, "the producer wrote no COAUTHORED_WITH edge to check")
    edges.foreach { edge =>
      withClue(s"${edge.edgeId}: ") {
        assert(edge.supportingRecordIds.nonEmpty)
        GraphEdge.CoauthorProperties.foreach(name => assert(edge.properties.contains(name)))
        assert(GraphEdge.windowOf(edge.edgeType, edge.properties).isDefined)
        assert(
          scholarchain.storage.neptune.NeptuneGraphModel.rejectionFor(0L, edge).isEmpty,
          "the consumer's evidence gate refuses an edge the producer considers valid"
        )
      }
    }
    info(s"${edges.size} COAUTHORED_WITH edges, every one traceable to supporting works")
  }

  // ---- the serving table ------------------------------------------------------------------------

  test("every identity field the serving key design needs is a field the producer's rows carry") {
    manifests.dynamoDb.tables.foreach { ref =>
      val fields = DynamoServingTable.identityFields.getOrElse(
        ref.table,
        fail(s"${ref.table.wire} is in the manifest but has no declared identity")
      )
      val sample = rowsOf(ref)
      assert(sample.size.toLong == ref.recordCount)
      sample.foreach { row =>
        fields.foreach(field =>
          withClue(s"${ref.table.wire} is missing the identity field '$field': ")(
            assert(row.fields.contains(field))
          )
        )
        // The sort key is the row's own window, else the reference's. A table whose rows carry no
        // window must therefore be referenced per window, or two windows collide on one key.
        val window = DynamoServingTable.windowOf(row.json, ref.windowId)
        withClue(s"${ref.table.wire}: ")(assert(window.isDefined))
        if (!row.fields.contains("windowId"))
          assert(
            ref.windowId.isDefined || ref.table == OutputTable.CanonicalResearchers,
            s"${ref.table.wire} rows carry no windowId and the reference names no window, so the " +
              "sort key cannot separate windows"
          )
      }
    }
  }

  test("the serving load writes one item per analytic row, and the reload is a no-op") {
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(
      manifests.dynamoDb.tableName,
      manifests.dynamoDb.partitionKey,
      manifests.dynamoDb.sortKey,
      client
    )
    val first = new DynamoDbAnalyticsLoader(serving, rows, context(run))
      .load(manifests.dynamoDb)
      .fold(e => fail(e.render), identity)
    withClue(first.rejections.map(_.detail).mkString(" | ")) {
      assert(first.rowsRejected == 0L)
    }
    val promised = manifests.dynamoDb.tables.map(_.recordCount).sum
    assert(first.rowsRead == promised)
    assert(first.rowsWritten == promised)
    assert(
      client.size(manifests.dynamoDb.tableName).toLong == promised,
      "two analytic rows collided on one serving key"
    )
    info(
      s"serving table: $promised rows in ${manifests.dynamoDb.tables.size} references, " +
        s"${client.size(manifests.dynamoDb.tableName)} items"
    )

    val second = new DynamoDbAnalyticsLoader(serving, rows, context(run))
      .load(manifests.dynamoDb)
      .fold(e => fail(e.render), identity)
    assert(second.isNoOp)
    assert(client.size(manifests.dynamoDb.tableName).toLong == promised)
  }

  // ---- the curated copy -------------------------------------------------------------------------

  test("the curated copy writes every row and registers every object, and the reload is a no-op") {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore("scholarchain-artifact-registry", dynamo)
    val loader =
      new S3CuratedLoader(objectStore, registry, rows, manifests.s3.bucketName, context(run))
    val first = loader.load(manifests.s3).fold(e => fail(e.render), identity)
    withClue(first.rejections.map(_.detail).mkString(" | ")) {
      assert(first.rowsRejected == 0L)
    }
    assert(first.rowsRead == manifests.s3.tables.map(_.recordCount).sum)
    val objects = s3.count(manifests.s3.bucketName, "curated/v1/")
    assert(objects == dynamo.size("scholarchain-artifact-registry"))
    info(s"curated: ${first.rowsRead} rows in $objects objects, all registered")
    val second = loader.load(manifests.s3).fold(e => fail(e.render), identity)
    assert(second.isNoOp)
    assert(s3.count(manifests.s3.bucketName, "curated/v1/") == objects)
  }

  // ---- the semantic tier ------------------------------------------------------------------------

  test("every semantic summary the producer wrote becomes a vector record the consumer can index") {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectors = new S3VectorsStore(
      manifests.s3Vectors.indexName,
      new FakeS3VectorsClient,
      objectStore,
      "scholarchain-graph"
    )
    val loader =
      new S3VectorsLoader(objectStore, vectors, rows, "scholarchain-rag", context(run))
    val prepared = loader.prepare(manifests.s3Vectors).fold(e => fail(e.render), identity)
    val promised = manifests.s3Vectors.tables.map(_.recordCount).sum
    val byKind = summariesOf.groupBy(_.kind).view.mapValues(_.size).toVector.sortBy(_._1.wire)
    info(s"summaries by kind: ${byKind.map((k, n) => s"${k.wire}=$n").mkString(", ")}")
    info(
      s"prepared ${prepared.records.size} of $promised, rejected ${prepared.report.rowsRejected}" +
        s"; reasons: ${prepared.report.rejections.map(_.detail).distinct.take(4).mkString(" | ")}"
    )
    // A summary the producer emits and the consumer cannot represent never reaches stage S09, so
    // collaboration-path or paper retrieval would be silently empty while the load reports success.
    withClue(prepared.report.rejections.map(r => s"${r.recordId}: ${r.detail}").mkString(" | ")) {
      assert(prepared.report.rowsRejected == 0L)
    }
    assert(prepared.records.size.toLong == promised)
    assert(prepared.records.map(_.vectorKey).distinct.size == prepared.records.size)
    // The text is in ordinary object storage and only a pointer is beside the vector.
    prepared.records.foreach { record =>
      assert(record.embedding.isEmpty, "stage S08 produces the embeddings, not this stage")
      val stored = objectStore
        .get(ObjectRef(record.textPointer.bucket, record.textPointer.objectKey), None)
        .fold(e => fail(e.render), identity)
      assert(StableIds.textHash(stored.content.utf8) == record.textPointer.contentHash)
    }
  }

  test("every fact name the vector mapping reads is a fact name the producer writes") {
    val summaries = summariesOf
    assert(summaries.nonEmpty, "the producer wrote no semantic summary")
    val paths = summaries.filter(_.kind == SummaryKind.CollaborationPath)
    val papers = summaries.filter(_.kind == SummaryKind.Work)
    info(
      s"fact keys by kind: " + summaries
        .groupBy(_.kind)
        .toVector
        .sortBy(_._1.wire)
        .map((kind, group) =>
          s"${kind.wire}[${group.flatMap(_.facts.keys).distinct.sorted.mkString(" ")}]"
        )
        .mkString("; ")
    )
    // A collaboration path needs a researcher pair and a length; core calls the length pathLength
    // and the summary carries it as hopCount. Both sides must name the same value.
    paths.foreach { summary =>
      withClue(s"${summary.summaryId} ${summary.facts}: ") {
        assert(summary.facts.contains("researcherA"))
        assert(summary.facts.contains("researcherB"))
        assert(
          S3VectorsLoader.pathLengthOf(summary.facts).isDefined,
          "VectorMetadata requires a positive pathLength for every collaboration-path record, and " +
            "this summary carries no hop count under any name the consumer reads"
        )
      }
    }
    // A paper is never windowed, so its window is its publication year, taken from its facts.
    papers.foreach { summary =>
      withClue(s"${summary.summaryId} ${summary.facts}: ") {
        assert(summary.window.isEmpty, "SummaryKind.Work is not windowed")
        assert(
          summary.facts.get("year").flatMap(_.toIntOption).isDefined,
          "VectorMetadata requires a window for every paper-abstract record, and this summary " +
            "carries no integer publication year"
        )
      }
    }
    // Every identifier-shaped fact the consumer copies into filterable metadata must be a real
    // identifier of its kind: a rendering sentinel such as "none" must never become a venue id.
    summaries.foreach { summary =>
      summary.facts
        .get("venueId")
        .foreach(value =>
          withClue(s"${summary.summaryId} venueId='$value': ")(
            assert(
              IdKind.Venue.isValid(value),
              "the consumer copies facts(\"venueId\") into VectorMetadata.venueId, which core " +
                "validates as a venue identifier"
            )
          )
        )
      summary.facts
        .get("institutionId")
        .foreach(value =>
          withClue(s"${summary.summaryId} institutionId='$value': ")(
            assert(IdKind.Institution.isValid(value))
          )
        )
    }
  }

  // STEP (f) DEFECT 7, AND REVIEW FINDING H1 (reports 04 and 06). History: on 2026-11-10 the real
  // export's manifest declared SemanticSummary field names (`kind` among them) while the consumer
  // wrote VectorFilterField names, so `kind` was filterable in name only. Human decision 9 made the
  // consumer translate and enforce. The first version of this test then checked only that each
  // declared NAME was accepted (`isAllowedKey && isFilterableKey`), and review finding H1 showed
  // that was not enough: the producer also declared `identityPolicyVersion` and
  // `graphPolicyVersion`, which translate but which no index keeps filterable, so a query on them
  // is refused. Human decision 12: the producer stops declaring them (it now declares only `kind`,
  // `GraphExport.VectorFilterableMetadata`) and storage refuses any name a routed index cannot
  // honour. The test below therefore checks USE, not names: each declared name is run as a real
  // VectorQuery filter against the loaded index and must select exactly the records it names.

  /**
   * A deterministic, non-zero test embedding (the S08 stand-in), so every vector is a candidate.
   */
  private def testEmbedding(i: Int): Vector[Double] =
    Vector(1.0, 1.0 + (i % 7) * 0.1, 1.0 + (i % 5) * 0.1)

  private val TestEmbeddingModel = "embed-test-v1"

  /**
   * Which vector document class each summary kind is indexed as: the specification's five index
   * names, written out here as the ORACLE so that the expected selection of a `kind` filter does
   * not come from the consumer's own routing table.
   */
  private val documentTypeOfKind: Map[SummaryKind, String] = Map(
    SummaryKind.ResearcherProfile -> "researcher-profile",
    SummaryKind.Community -> "collaboration-community",
    SummaryKind.CollaborationPath -> "collaboration-path",
    SummaryKind.Work -> "paper-abstract",
    SummaryKind.Topic -> "topic-institution-summary"
  )

  /** A filter selecting `value` on one field: a term, or a closed one-point range when numeric. */
  private def filterOn(field: VectorFilterField, value: String): VectorFilter =
    if (field.rangeCapable) {
      val n = value.toLongOption.getOrElse(fail(s"${field.wire} holds a non-numeric '$value'"))
      VectorFilter(Vector.empty, Vector(VectorFilterRange(field, Some(n), Some(n))))
    } else VectorFilter(Vector(VectorFilterTerm(field, Vector(value))), Vector.empty)

  test(
    "every filterable name the producer declares selects, in a real query on the loaded index, " +
      "exactly the records it names and no other"
  ) {
    val declared = manifests.s3Vectors.filterableMetadata
    assert(declared.nonEmpty)
    info(s"the manifest declares filterable: ${declared.mkString(", ")}")
    // Human decision 12: the producer no longer declares the two policy versions.
    assert(!declared.contains("identityPolicyVersion"), declared.toString)
    assert(!declared.contains("graphPolicyVersion"), declared.toString)

    // Load the producer's summaries through the real loader into the in-memory index.
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val bucket = manifests.s3Vectors.indexName
    val vectors = new S3VectorsStore(bucket, vectorsClient, objectStore, "scholarchain-graph")
    val loader = new S3VectorsLoader(objectStore, vectors, rows, "scholarchain-rag", context(run))
    val prepared = loader.prepare(manifests.s3Vectors).fold(e => fail(e.render), identity)
    withClue(prepared.report.rejections.map(_.detail).mkString(" | ")) {
      assert(prepared.report.rowsRejected == 0L)
    }
    val translated = declared.map(name =>
      name -> VectorMetadataCodec
        .honouredFilterFields(name)
        .getOrElse(fail(s"the declared name '$name' translates to no field the consumer writes"))
    )
    assert(
      prepared.filterFields.toSet == translated.flatMap(_._2).toSet,
      s"the preparation promises ${prepared.filterFields.map(_.wire)} for $declared"
    )
    val embedded = prepared.records.zipWithIndex.map((record, i) =>
      record.copy(embedding = Some(testEmbedding(i)), embeddingModelId = Some(TestEmbeddingModel))
    )
    val byIndex = embedded.groupBy(_.indexName)
    byIndex.foreach { (index, records) =>
      val spec = S3VectorsLoader
        .specOf(
          index,
          bucket,
          3,
          DistanceMetric.Cosine,
          Some(TestEmbeddingModel),
          manifests.s3Vectors.provenance
        )
        .fold(detail => fail(detail), identity)
      val _ = vectors.createIndex(spec).fold(e => fail(e.render), identity)
      val report = loader
        .index(index, records, manifests.s3Vectors.provenance)
        .fold(e => fail(e.render), identity)
      withClue(s"${index.wire}: ${report.rejections.map(_.detail).mkString(" | ")}") {
        assert(report.rowsRejected == 0L && report.rowsWritten == records.size.toLong)
      }
      assert(vectorsClient.vectorCount(bucket, index.wire) == records.size)
      assert(
        records.size < VectorQuery.MaxTopK,
        s"${index.wire} holds ${records.size} vectors; one query cannot show a complete selection"
      )
    }
    info(
      "loaded: " + byIndex.toVector
        .sortBy(_._1.wire)
        .map((index, records) => s"${index.wire}=${records.size}")
        .mkString(", ")
    )

    def select(index: VectorIndexName, filter: VectorFilter): Set[String] =
      vectors
        .query(VectorQuery(index, Vector(1.0, 1.0, 1.0), VectorQuery.MaxTopK, filter, true))
        .fold(
          e =>
            fail(
              s"a query on ${index.wire} filtering on ${filter.fields.map(_.wire).mkString(", ")} " +
                s"was refused, so the declared name is filterable in name only: ${e.render}"
            ),
          identity
        )
        .map(_.vectorKey)
        .toSet

    // 1. GENERIC, for every declared name: on every loaded index, each value a record carries
    //    selects exactly the records carrying it, and a value no record carries selects nothing.
    var queries = 0
    translated.foreach { (name, fields) =>
      fields.foreach { field =>
        byIndex.foreach { (index, records) =>
          withClue(s"'$name' as ${field.wire} on ${index.wire}: ") {
            assert(
              index.filterFields.contains(field),
              "the index does not keep this field filterable"
            )
            val groups = records.groupBy(_.metadata.filterValue(field))
            groups.foreach {
              case (Some(value), group) =>
                val selected = select(index, filterOn(field, value))
                queries += 1
                assert(selected == group.map(_.vectorKey).toSet, s"value '$value'")
                assert(
                  records.filterNot(group.contains).forall(r => !selected.contains(r.vectorKey)),
                  s"value '$value' selected a record that does not carry it"
                )
              case (None, _) => ()
            }
            val present = groups.keys.flatten.toSet
            val absent =
              if (field == VectorFilterField.DocumentType)
                VectorDocumentType.values.map(_.wire).filterNot(present.contains).toVector
              else if (field.rangeCapable)
                Vector((present.flatMap(_.toLongOption).maxOption.getOrElse(0L) + 1000L).toString)
              else Vector("absent-value-carried-by-no-record")
            absent.foreach { value =>
              queries += 1
              assert(select(index, filterOn(field, value)).isEmpty, s"absent value '$value'")
            }
          }
        }
      }
    }

    // 2. AGAINST THE PRODUCER, for `kind`: filtering every loaded index on each kind's document
    //    class selects exactly the producer's summaries of that kind, on that kind's index only.
    if (declared.contains("kind")) {
      val producerIdsByKind =
        summariesOf.groupBy(_.kind).view.mapValues(_.map(_.summaryId).toSet).toMap
      assert(producerIdsByKind.nonEmpty)
      producerIdsByKind.foreach { (kind, ids) =>
        val documentType = documentTypeOfKind(kind)
        byIndex.keys.foreach { index =>
          val expected = if (index.documentType.wire == documentType) ids else Set.empty[String]
          withClue(s"kind ${kind.wire} as documentType '$documentType' on ${index.wire}: ") {
            queries += 1
            assert(
              select(index, filterOn(VectorFilterField.DocumentType, documentType)) == expected
            )
          }
        }
      }
      val union = producerIdsByKind.values.flatten.toSet
      assert(union == embedded.map(_.vectorKey).toSet, "a producer summary was not loaded")
      info(
        "kind filter selects: " + producerIdsByKind.toVector
          .sortBy(_._1.wire)
          .map((kind, ids) => s"${kind.wire}=${ids.size}")
          .mkString(", ")
      )
    }
    info(s"$queries real filter queries ran against the in-memory index")
  }

  test(
    "the real producer's manifest with the retired three-name filterable list is refused before " +
      "any text or vector is written"
  ) {
    // Human decision 12: neither policy version is in any index's filterFields, so a manifest that
    // promises them is refused, and the refusal comes before the loader writes anything.
    val retired = manifests.s3Vectors.copy(filterableMetadata =
      Vector("kind", "identityPolicyVersion", "graphPolicyVersion")
    )
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(
      manifests.s3Vectors.indexName,
      vectorsClient,
      objectStore,
      "scholarchain-graph"
    )
    val error = new S3VectorsLoader(objectStore, vectors, rows, "scholarchain-rag", context(run))
      .prepare(retired)
      .left
      .getOrElse(fail("the retired filterable list was accepted for the real export"))
    assert(error.detail.contains("does not keep filterable"), error.detail)
    assert(error.detail.contains("identityPolicyVersion"), error.detail)
    assert(error.detail.contains("graphPolicyVersion"), error.detail)
    assert(vectorsClient.putCalls.get == 0, "a vector put was sent")
    assert(s3.count("scholarchain-rag", "") == 0, "a summary text was written")
  }

  // ---- run scope across the boundary ------------------------------------------------------------

  /** Copies the part files of one real table reference under a path naming `runId`. */
  private def copyUnderRun(ref: OutputTableRef, runId: String): OutputTableRef = {
    val source =
      if (ref.uri.startsWith("file:")) Paths.get(java.net.URI.create(ref.uri))
      else Paths.get(ref.uri)
    val target = Files.createTempDirectory("sc-foreign-run-").resolve(s"run=$runId")
    Files.createDirectories(target)
    Files
      .list(source)
      .toArray
      .toVector
      .map(_.asInstanceOf[NioPath])
      .filter(path => Files.isRegularFile(path))
      .foreach(path => Files.copy(path, target.resolve(path.getFileName.toString)))
    ref.copy(uri = target.toString)
  }

  test(
    "real edge rows copied under another run's path are refused by the Neptune loader and the " +
      "bulk writer, and nothing is written"
  ) {
    // Review finding M2, over the real export: the copy holds the producer's own rows, so only the
    // run segment distinguishes it from the table the graph-load test above loads successfully.
    val other = "run-7c0f1e2d-0101-4000-8000-000000000101"
    assert(other != run.sparkRunId)
    val tables = manifests.neptune.tables.map(ref =>
      if (ref.table == OutputTable.Edges) copyUnderRun(ref, other) else ref
    )
    val copied = tables.filter(_.table == OutputTable.Edges)
    assert(copied.nonEmpty, "the real export has no edge table to copy")
    copied.foreach(ref =>
      assert(
        rows.rowCount(ref).fold(e => fail(e.render), identity) == ref.recordCount,
        s"the copy of ${ref.uri} does not hold the producer's rows"
      )
    )
    val foreign = manifests.neptune.copy(tables = tables)

    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(
      manifests.neptune.graphName,
      client,
      "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f"
    )
    val error = new NeptuneLoader(graph, rows, context(run))
      .load(foreign)
      .left
      .getOrElse(fail(s"rows under $other were loaded as ${run.sparkRunId}"))
    assert(error.detail.contains(other) && error.detail.contains("another run"), error.detail)
    assert(client.nodes.isEmpty && client.edges.isEmpty, "the graph was written")

    val s3 = new FakeS3Client
    val writerError =
      new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, "scholarchain-graph", context(run))
        .generateAndStore(foreign)
        .left
        .getOrElse(fail(s"bulk files for rows under $other were stored as ${run.sparkRunId}"))
    assert(
      writerError.detail.contains(other) && writerError.detail.contains("another run"),
      writerError.detail
    )
    assert(s3.count("scholarchain-graph", "") == 0, "a bulk-load file or manifest was written")
  }

  // ---- provenance across the boundary -----------------------------------------------------------

  test("provenance survives the boundary, and a snapshot reference is never a source record") {
    allRefs.foreach { (target, provenance, _) =>
      withClue(s"$target: ") {
        assert(provenance.pipelineRunId == run.sparkRunId)
        assert(provenance.sources.nonEmpty)
        val snapshots =
          provenance.sources.map(_.recordId).filter(ProvenanceDepth.isSnapshotReference)
        val resolvable = ProvenanceDepth.resolvableSourceRecordIds(provenance)
        snapshots.foreach(id => assert(!resolvable.contains(id)))
        if (snapshots.nonEmpty) assert(ProvenanceDepth.of(provenance) == ProvenanceDepth.Snapshot)
        info(
          s"$target: depth=${ProvenanceDepth.of(provenance).wire}, " +
            s"sources=${provenance.sources.map(_.recordId).mkString(", ")}"
        )
      }
    }
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(
      manifests.neptune.graphName,
      client,
      "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f"
    )
    val report = new NeptuneLoader(graph, rows, context(run))
      .load(manifests.neptune)
      .fold(e => fail(e.render), identity)
    // The load records the producing run it read and its own run; it invents no entity-resolution
    // run, because no row carries one.
    assert(report.sourceRunId == run.sparkRunId)
    assert(report.provenance.sources == manifests.neptune.provenance.sources)
    assert(report.identityPolicyVersion == run.cfg.identityPolicyVersion)
  }
}
