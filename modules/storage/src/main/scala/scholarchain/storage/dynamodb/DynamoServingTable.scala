package scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters.*

import scholarchain.core.model.{IdempotencyOutcome, OutputTable}
import scholarchain.core.ports.{StorageError, StorageErrorKind, StorageResult}
import scholarchain.storage.{
  AwsFailures,
  CompositeKey,
  LogicalResourceName,
  ProvenanceDepth,
  Retry,
  RetryPolicy
}
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  GetItemRequest,
  PutItemRequest
}

/**
 * The analytics SERVING table: the bounded runtime view of the Spark analytic tables, written from
 * the [[scholarchain.core.model.DynamoDbLoadManifest]] the export produced.
 *
 * IT IS NOT ONE OF THE OPERATIONAL TABLES. The operational tables (five since Phase 7, eight since
 * Phase 10) hold ScholarChain's own records and have their own ports in core
 * ([[DynamoOperationalStore]]). This one holds ANALYTIC ROWS for bounded runtime lookup, and the
 * Phase 6 manifest names its key design itself: the partition key is `recordKey` and the sort key
 * is `windowId`. Core defines no port for it, and this class defines none: it is an internal
 * adapter the analytics loader uses.
 *
 * THE KEY IS DERIVED, AND IT IS DERIVED FROM THE ROW. `recordKey` is
 * `<table wire name>#<identity values of the row, joined>` and `windowId` is the row's own window,
 * or the window the manifest's table reference carries, or [[NoWindow]] for a table that has none.
 * [[identityFields]] names the identity fields of every table a DynamoDB load may carry, so the key
 * is a function of the row and the access pattern is "the analytic row of THIS subject in THIS
 * window", in one point read.
 *
 * WRITES ARE CONDITIONAL AND NOTHING IS OVERWRITTEN. A put is conditional on the absence of the
 * key; a refusal is read back and classified as UNCHANGED when the stored content hash matches and
 * CONFLICT when it does not. There is no delete and no time-to-live: an analytic row is rebuilt by
 * re-running a load, and removing one is a human decision.
 *
 * PROVENANCE. Every item names the run that produced its row (`sourceRunId`, read from the row's
 * own provenance) and the run that wrote it (`loadRunId`); see [[itemOf]].
 */
final class DynamoServingTable(
    val tableName: String,
    val partitionKeyAttribute: String,
    val sortKeyAttribute: Option[String],
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default,
    stampLoadProvenance: Boolean = false
) {
  import DynamoServingTable.*

  // The table name becomes StorageError.resource, so an endpoint or ARN is refused here, once.
  LogicalResourceName.require(tableName, "tableName")

  private val retry = new Retry(retryPolicy)

  /**
   * The item one analytic row becomes, and the key it is stored under.
   *
   * TWO RUNS, TWO ATTRIBUTES. `sourceRunId` holds the run that PRODUCED the row: the
   * `provenance.pipelineRunId` of the decoded record itself, which the loader has already validated
   * through the core codec. `loadRunId` holds the run that WROTE the item. A record that carries no
   * readable `provenance.pipelineRunId` is refused rather than stamped with the load's run.
   * `provenance` is the load's own provenance and supplies only the provenance-depth attribute.
   */
  def itemOf(
      table: OutputTable,
      windowId: Option[String],
      record: ujson.Obj,
      identityPolicyVersion: String,
      graphPolicyVersion: String,
      loadRunId: String,
      provenance: scholarchain.core.model.Provenance
  ): StorageResult[(Map[String, AttributeValue], String, Option[String])] =
    for {
      recordKey <- recordKeyOf(tableName, table, record)
      sourceRunId <- sourceRunIdOf(tableName, table, record)
      window = windowOf(record, windowId)
      _ <-
        if (sortKeyAttribute.isEmpty || window.isDefined) Right(())
        else Left(StorageError.invalidRequest(tableName, s"${table.wire} has no window to sort by"))
      item = Map(
        partitionKeyAttribute -> AttributeValue.fromS(recordKey),
        TableAttribute -> AttributeValue.fromS(table.wire),
        RecordTypeAttribute -> AttributeValue.fromS(table.recordType),
        DynamoItems.RecordAttribute -> DynamoItems.toAttribute(record),
        DynamoItems.ContentHashAttribute ->
          AttributeValue.fromS(DynamoItems.contentHashOf(ujson.write(record))),
        IdentityPolicyAttribute -> AttributeValue.fromS(identityPolicyVersion),
        GraphPolicyAttribute -> AttributeValue.fromS(graphPolicyVersion),
        DynamoItems.SourceRunIdAttribute -> AttributeValue.fromS(sourceRunId),
        LoadRunIdAttribute -> AttributeValue.fromS(loadRunId),
        DynamoItems.ProvenanceDepthAttribute ->
          AttributeValue.fromS(ProvenanceDepth.of(provenance).wire)
      ) ++ sortKeyAttribute.flatMap(name =>
        window.map(value => name -> AttributeValue.fromS(value))
      ) ++ (if (stampLoadProvenance) loadProvenanceAttributes(provenance) else Map.empty)
    } yield (item, recordKey, window)

  /**
   * Opt-in (the load runner): the transformation and the source dataset id and version of the load,
   * as attributes next to the run ids. Off by default, so the item shape other callers write does
   * not change. The idempotency comparison uses only the content hash, so these never turn an
   * UNCHANGED into a CONFLICT.
   */
  private def loadProvenanceAttributes(
      provenance: scholarchain.core.model.Provenance
  ): Map[String, AttributeValue] = {
    val datasets = provenance.sources.map(_.datasetId).distinct
    val versions = provenance.sources.map(_.datasetVersion).distinct
    Map(TransformationIdAttribute -> AttributeValue.fromS(provenance.transformationId)) ++
      (if (datasets.nonEmpty)
         Map(SourceDatasetIdAttribute -> AttributeValue.fromS(datasets.mkString(",")))
       else Map.empty) ++
      (if (versions.nonEmpty)
         Map(SourceDatasetVersionAttribute -> AttributeValue.fromS(versions.mkString(",")))
       else Map.empty)
  }

  /** Writes one item if its key is absent, and classifies a refusal without overwriting. */
  def putIfAbsent(
      item: Map[String, AttributeValue],
      recordKey: String,
      window: Option[String]
  ): StorageResult[IdempotencyOutcome] =
    retry {
      AwsFailures.guard(tableName, "putItem") {
        client.putItem(
          PutItemRequest.builder
            .tableName(tableName)
            .item(item.asJava)
            .conditionExpression(s"attribute_not_exists($partitionKeyAttribute)")
            .build
        )
        ()
      } match {
        case Right(_) => Right(IdempotencyOutcome.Inserted)
        case Left(error) if error.kind == StorageErrorKind.ConditionFailed =>
          readItem(recordKey, window).map {
            case None => IdempotencyOutcome.Conflict
            case Some(stored) =>
              val offered = DynamoItems.contentHashOf(item)
              val present = DynamoItems.contentHashOf(stored)
              if (offered.nonEmpty && offered == present) IdempotencyOutcome.Unchanged
              else IdempotencyOutcome.Conflict
          }
        case Left(error) => Left(error)
      }
    }

  /** Reads one analytic row: the record as stored, or `None` when the key is absent. */
  def get(recordKey: String, window: Option[String]): StorageResult[Option[ujson.Obj]] =
    retry(readItem(recordKey, window)).map(
      _.flatMap(item =>
        item.get(DynamoItems.RecordAttribute).flatMap(DynamoItems.fromAttribute).collect {
          case o: ujson.Obj => o
        }
      )
    )

  private def readItem(
      recordKey: String,
      window: Option[String]
  ): StorageResult[Option[Map[String, AttributeValue]]] = {
    val key = Map(partitionKeyAttribute -> AttributeValue.fromS(recordKey)) ++
      sortKeyAttribute.flatMap(name => window.map(value => name -> AttributeValue.fromS(value)))
    AwsFailures
      .guard(tableName, "getItem") {
        client.getItem(
          GetItemRequest.builder
            .tableName(tableName)
            .key(key.asJava)
            .consistentRead(java.lang.Boolean.TRUE)
            .build
        )
      }
      .map(response =>
        if (response.hasItem && !response.item.isEmpty) Some(response.item.asScala.toMap) else None
      )
  }
}

object DynamoServingTable {

  /** The sort value of a row of a table that has no window. */
  val NoWindow = "all"

  /** The record key of a table-wide row, which has no subject of its own. */
  val WholeTableSubject = "all"

  val TableAttribute = "outputTable"
  val RecordTypeAttribute = "recordType"
  val IdentityPolicyAttribute = "identityPolicyVersion"
  val GraphPolicyAttribute = "graphPolicyVersion"
  val LoadRunIdAttribute = "loadRunId"
  val TransformationIdAttribute = "transformationId"
  val SourceDatasetIdAttribute = "sourceDatasetId"
  val SourceDatasetVersionAttribute = "sourceDatasetVersion"

  /**
   * The identity fields of each analytic table, which the record key is derived from.
   *
   * An empty vector means the table holds ONE row per window rather than one row per subject (the
   * component and k-core summaries), so its record key names the table and the window alone. These
   * are the fields of the core records themselves, so the access pattern each one serves is:
   *
   * {{{
   * CANONICAL_RESEARCHERS    researcherId            the canonical researcher
   * COAUTHOR_EDGES           edgeId                  one consolidated coauthor edge in a window
   * RESEARCHER_METRICS       researcherId            the metrics of a researcher in a window
   * COMPONENTS               componentId             one connected component in a window
   * COMPONENT_SUMMARIES      (whole table)           the component summary of a window
   * COMMUNITY_MEMBERSHIPS    researcherId            the community of a researcher in a window
   * COMMUNITY_SUMMARIES      communityId             one community in a window
   * CROSS_COMMUNITY_EDGES    communityA, communityB  one community pair in a window
   * BRIDGE_MEASURES          researcherId            the bridge measure of a researcher
   * K_CORE_SUMMARIES         (whole table)           the k-core summary of a window
   * PATH_EVIDENCE            pathId                  one verified path
   * PATH_LENGTH_ESTIMATES    componentId             the path-length estimate of a component
   * }}}
   */
  val identityFields: Map[OutputTable, Vector[String]] = Map(
    OutputTable.CanonicalResearchers -> Vector("researcherId"),
    OutputTable.CoauthorEdges -> Vector("edgeId"),
    OutputTable.ResearcherMetrics -> Vector("researcherId"),
    OutputTable.Components -> Vector("componentId"),
    OutputTable.ComponentSummaries -> Vector.empty,
    OutputTable.CommunityMemberships -> Vector("researcherId"),
    OutputTable.CommunitySummaries -> Vector("communityId"),
    OutputTable.CrossCommunityEdges -> Vector("communityA", "communityB"),
    OutputTable.BridgeMeasures -> Vector("researcherId"),
    OutputTable.KCoreSummaries -> Vector.empty,
    OutputTable.PathEvidence -> Vector("pathId"),
    OutputTable.PathLengthEstimates -> Vector("componentId")
  )

  /** `<table wire name>#<identity values>`, or `<table wire name>#all` for a table-wide row. */
  def recordKeyOf(
      resource: String,
      table: OutputTable,
      record: ujson.Obj
  ): StorageResult[String] =
    identityFields.get(table) match {
      case None =>
        Left(
          StorageError.invalidRequest(
            resource,
            s"${table.wire} is not an analytic table a DynamoDB load carries"
          )
        )
      case Some(fields) if fields.isEmpty =>
        CompositeKey.join(resource, Vector(table.wire, WholeTableSubject))
      case Some(fields) =>
        fields
          .foldLeft[StorageResult[Vector[String]]](Right(Vector(table.wire))) { (acc, field) =>
            acc.flatMap(seen =>
              record.value.get(field) match {
                case Some(ujson.Str(value)) => Right(seen :+ value)
                case Some(other) => Right(seen :+ ujson.write(other))
                case None =>
                  Left(
                    StorageError.invalidRequest(
                      resource,
                      s"${table.wire} needs the identity field '$field', which this row does not " +
                        "carry"
                    )
                  )
              }
            )
          }
          .flatMap(parts => CompositeKey.join(resource, parts))
    }

  /** The run that produced one record: its own `provenance.pipelineRunId`. */
  def sourceRunIdOf(
      resource: String,
      table: OutputTable,
      record: ujson.Obj
  ): StorageResult[String] =
    Option(record)
      .flatMap(_.value.get("provenance"))
      .collect { case provenance: ujson.Obj => provenance }
      .flatMap(_.value.get("pipelineRunId"))
      .collect { case ujson.Str(runId) if runId.trim.nonEmpty => runId }
      .toRight(
        StorageError.invalidRequest(
          resource,
          s"a ${Option(table).map(_.wire).getOrElse("table")} row carries no " +
            "provenance.pipelineRunId, so the run that produced it cannot be recorded"
        )
      )

  /** The window of one row: its own `windowId`, the reference's window, or [[NoWindow]]. */
  def windowOf(record: ujson.Obj, refWindowId: Option[String]): Option[String] =
    record.value.get("windowId").collect { case ujson.Str(value) => value } match {
      case some @ Some(_) => some
      case None => Some(refWindowId.getOrElse(NoWindow))
    }
}
