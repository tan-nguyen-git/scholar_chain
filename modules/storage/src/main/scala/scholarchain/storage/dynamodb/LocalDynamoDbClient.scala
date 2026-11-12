package scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  ConditionalCheckFailedException,
  GetItemRequest,
  GetItemResponse,
  PutItemRequest,
  PutItemResponse,
  QueryRequest,
  QueryResponse
}

/**
 * A local, in-memory implementation of the SDK's own `DynamoDbClient` interface, for a local run of
 * the operational stores with no AWS (Phase 10, step c: the services composition root wires the
 * DynamoDB-shaped stores over it when no cloud environment is configured).
 *
 * WHY A CLIENT AND NOT A SECOND SET OF STORES. Every operational store is the SAME adapter
 * ([[DynamoOperationalStore]]) over a `DynamoDbClient`, so a local run exercises exactly the key
 * derivation, the item shape, the conditional writes and the read-back checks that a cloud run
 * does. There is no second implementation of the port semantics to drift from the first.
 *
 * WHAT IT DOES.
 *   - `putItem` evaluates the condition itself, atomically: exactly the two forms the adapters send
 *     ([[LocalDynamoDbClient.conditionHolds]]). A put with no condition or with any other
 *     expression is REFUSED, so a local run can never overwrite an item silently.
 *   - `getItem` is a point read; `query` reads one partition in sort-key order, optionally
 *     restricted to a sort-key prefix, up to the request's limit.
 *   - Every other operation is the SDK interface's default, which throws
 *     `UnsupportedOperationException`. In particular there is no delete, no update expression, no
 *     batch write and no table operation.
 *
 * All three operations synchronize on this client, so two concurrent put-if-absent writers of one
 * key see exactly one INSERTED, as a real conditional write guarantees.
 *
 * State is held in memory only and is lost when the client is dropped. It is not durable storage
 * and must not back a deployed service.
 */
final class LocalDynamoDbClient extends DynamoDbClient {
  import LocalDynamoDbClient.*

  private val tables =
    scala.collection.mutable.Map.empty[String, scala.collection.mutable.TreeMap[
      (String, String),
      Map[String, AttributeValue]
    ]]

  def serviceName(): String = "dynamodb"
  def close(): Unit = ()

  /** The number of items of one table; for local diagnostics and tests. */
  def size(tableName: String): Int = synchronized {
    tables.get(tableName).fold(0)(_.size)
  }

  private def table(name: String) =
    tables.getOrElseUpdate(
      name,
      scala.collection.mutable.TreeMap.empty[(String, String), Map[
        String,
        AttributeValue
      ]]
    )

  override def putItem(request: PutItemRequest): PutItemResponse = synchronized {
    val item = request.item.asScala.toMap
    val key = keyOf(item)
    val stored = table(request.tableName).get(key)
    val values =
      Option(request.expressionAttributeValues).map(_.asScala.toMap).getOrElse(Map.empty)
    val expression = Option(request.conditionExpression).map(_.trim).filter(_.nonEmpty)
    if (expression.isEmpty)
      throw new IllegalArgumentException(
        "the local client refuses an unconditional put: every operational write is conditional"
      )
    if (!conditionHolds(expression, stored, values))
      throw ConditionalCheckFailedException.builder
        .message("the local client refused a conditional write")
        .build
    table(request.tableName).update(key, item)
    PutItemResponse.builder.build
  }

  override def getItem(request: GetItemRequest): GetItemResponse = synchronized {
    table(request.tableName).get(keyOf(request.key.asScala.toMap)) match {
      case None => GetItemResponse.builder.build
      case Some(item) => GetItemResponse.builder.item(item.asJava).build
    }
  }

  override def query(request: QueryRequest): QueryResponse = synchronized {
    val values =
      Option(request.expressionAttributeValues).map(_.asScala.toMap).getOrElse(Map.empty)
    val partition = values.get(":pk").flatMap(a => Option(a.s))
    val prefix = values.get(":sk").flatMap(a => Option(a.s))
    val limit = Option(request.limit).map(_.intValue).getOrElse(Int.MaxValue)
    val matching = partition.fold(Vector.empty[Map[String, AttributeValue]])(p =>
      table(request.tableName).toVector
        .filter((key, _) => key._1 == p && prefix.forall(key._2.startsWith))
        .map(_._2)
        .take(limit)
    )
    QueryResponse.builder.items(matching.map(_.asJava).asJava).build
  }
}

object LocalDynamoDbClient {

  private val RevisionCondition = "^(\\w+) = :expected$".r
  private val AbsentCondition = "^attribute_not_exists\\((\\w+)\\)$".r

  /** The (partition, sort) value of an item under the uniform `pk` and `sk` attribute names. */
  private def keyOf(item: Map[String, AttributeValue]): (String, String) =
    keyOf(item, DynamoItems.PartitionKeyAttribute, Some(DynamoItems.SortKeyAttribute))

  /** The (partition, sort) value of an item under the given attribute names. */
  def keyOf(
      item: Map[String, AttributeValue],
      partitionAttribute: String,
      sortAttribute: Option[String]
  ): (String, String) = {
    val partition = item.get(partitionAttribute).flatMap(a => Option(a.s)).getOrElse("")
    val sort =
      sortAttribute.flatMap(name => item.get(name)).flatMap(a => Option(a.s)).getOrElse("")
    partition -> sort
  }

  /**
   * Evaluates one condition expression against the stored item. Exactly the two forms the adapters
   * send are understood:
   *   - `attribute_not_exists(<name>)`: true when no item is stored, or the stored item lacks it;
   *   - `<name> = :expected`: true when an item is stored and its number attribute equals
   *     `:expected`.
   *
   * `None` (no condition) is true. Any other expression throws, so a new condition form cannot be
   * treated as satisfied without being added here and tested.
   */
  def conditionHolds(
      expression: Option[String],
      stored: Option[Map[String, AttributeValue]],
      values: Map[String, AttributeValue]
  ): Boolean = expression.map(_.trim) match {
    case None => true
    case Some(AbsentCondition(attribute)) => stored.forall(item => !item.contains(attribute))
    case Some(RevisionCondition(attribute)) =>
      val expected = values.get(":expected").flatMap(a => Option(a.n))
      expected.isDefined &&
      stored.exists(item => item.get(attribute).flatMap(a => Option(a.n)) == expected)
    case Some(_) =>
      throw new IllegalArgumentException(
        "the condition expression is not one of the two forms the operational stores send"
      )
  }
}
