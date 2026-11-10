package scholarchain.storage.fakes

import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  ConditionalCheckFailedException,
  DynamoDbException,
  GetItemRequest,
  GetItemResponse,
  ProvisionedThroughputExceededException,
  PutItemRequest,
  PutItemResponse,
  QueryRequest,
  QueryResponse
}

/**
 * An in-memory implementation of the SDK's own `DynamoDbClient` interface, with real conditional
 * writes.
 *
 * WHY IT EVALUATES THE CONDITION ITSELF. The whole idempotency contract of the operational tables
 * rests on `attribute_not_exists(pk)` and `revision = :expected` being enforced by the STORE, so a
 * fake that ignored the condition would test nothing. This one evaluates exactly the two forms the
 * adapters send and REFUSES anything else, so a new condition form cannot slip past the tests
 * untested.
 *
 * Items are kept under their (partition, sort) attribute values, so a query returns one partition
 * in sort order, exactly as the port promises.
 */
final class FakeDynamoDbClient(
    partitionAttribute: String = "pk",
    sortAttribute: Option[String] = Some("sk")
) extends DynamoDbClient {
  import FakeDynamoDbClient.*

  private val tables =
    scala.collection.mutable.Map.empty[String, scala.collection.mutable.TreeMap[
      (String, String),
      Map[String, AttributeValue]
    ]]
  private val remainingPutFailures = new AtomicInteger(0)

  val putCalls = new AtomicInteger(0)
  val getCalls = new AtomicInteger(0)
  val queryCalls = new AtomicInteger(0)
  val conditionFailures = new AtomicInteger(0)

  def serviceName(): String = "dynamodb"
  def close(): Unit = ()

  /** Every stored item of one table, in key order. */
  def items(tableName: String): Vector[Map[String, AttributeValue]] =
    tables.get(tableName).map(_.values.toVector).getOrElse(Vector.empty)

  def size(tableName: String): Int = items(tableName).size

  /** Makes the next puts fail with a retryable throughput error. */
  def failNextPuts(times: Int): Unit = remainingPutFailures.set(times)

  private def table(name: String) =
    tables.getOrElseUpdate(
      name,
      scala.collection.mutable.TreeMap.empty[(String, String), Map[
        String,
        AttributeValue
      ]]
    )

  private def keyOf(item: Map[String, AttributeValue]): (String, String) = {
    val partition = item.get(partitionAttribute).flatMap(a => Option(a.s)).getOrElse("")
    val sort =
      sortAttribute.flatMap(name => item.get(name)).flatMap(a => Option(a.s)).getOrElse("")
    partition -> sort
  }

  override def putItem(request: PutItemRequest): PutItemResponse = {
    putCalls.incrementAndGet()
    if (remainingPutFailures.getAndDecrement() > 0) throw throttled()
    val item = request.item.asScala.toMap
    val key = keyOf(item)
    val stored = table(request.tableName).get(key)
    val values =
      Option(request.expressionAttributeValues).map(_.asScala.toMap).getOrElse(Map.empty)
    if (!conditionHolds(Option(request.conditionExpression), stored, values)) {
      conditionFailures.incrementAndGet()
      throw ConditionalCheckFailedException.builder
        .message("the fake refused a conditional write")
        .build
    }
    table(request.tableName).update(key, item)
    PutItemResponse.builder.build
  }

  override def getItem(request: GetItemRequest): GetItemResponse = {
    getCalls.incrementAndGet()
    val key = keyOf(request.key.asScala.toMap)
    table(request.tableName).get(key) match {
      case None => GetItemResponse.builder.build
      case Some(item) => GetItemResponse.builder.item(item.asJava).build
    }
  }

  override def query(request: QueryRequest): QueryResponse = {
    queryCalls.incrementAndGet()
    val values = Option(request.expressionAttributeValues)
      .map(_.asScala.toMap)
      .getOrElse(Map.empty)
    val partition = values.get(":pk").flatMap(a => Option(a.s)).getOrElse("")
    val prefix = values.get(":sk").flatMap(a => Option(a.s))
    val limit = Option(request.limit).map(_.intValue).getOrElse(Int.MaxValue)
    val matching = table(request.tableName).toVector
      .filter((key, _) => key._1 == partition && prefix.forall(key._2.startsWith))
      .map(_._2)
      .take(limit)
    QueryResponse.builder.items(matching.map(_.asJava).asJava).build
  }

  /**
   * Evaluates one condition expression. Only the two forms the adapters send are understood; any
   * other expression fails the test rather than being treated as satisfied.
   */
  private def conditionHolds(
      expression: Option[String],
      stored: Option[Map[String, AttributeValue]],
      values: Map[String, AttributeValue]
  ): Boolean = expression.map(_.trim) match {
    case None => true
    case Some(text) if text.startsWith("attribute_not_exists(") =>
      val attribute = text.stripPrefix("attribute_not_exists(").stripSuffix(")").trim
      stored.forall(item => !item.contains(attribute))
    case Some(RevisionCondition(attribute)) =>
      val expected = values.get(":expected").flatMap(a => Option(a.n))
      stored.exists(item => item.get(attribute).flatMap(a => Option(a.n)) == expected)
    case Some(other) =>
      throw new IllegalArgumentException(
        s"the fake does not understand the condition expression '$other'; add it here and test it"
      )
  }
}

object FakeDynamoDbClient {
  private val RevisionCondition = "^(\\w+) = :expected$".r

  def throttled(): DynamoDbException =
    ProvisionedThroughputExceededException.builder
      .message("the fake throttled putItem")
      .statusCode(400)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("ProvisionedThroughputExceededException")
          .errorMessage("slow down")
          .serviceName("dynamodb")
          .build
      )
      .build
      .asInstanceOf[DynamoDbException]
}
