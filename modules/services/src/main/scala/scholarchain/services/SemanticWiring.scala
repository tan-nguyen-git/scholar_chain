package scholarchain.services

import scholarchain.core.config.ScholarChainConfig
import scholarchain.core.model.{VectorIndexName, VectorIndexSpec, VectorQuery, VectorRecord}
import scholarchain.core.model.{VectorBatchResult, VectorMatch}
import scholarchain.core.ports.*
import scholarchain.storage.RetryPolicy
import scholarchain.storage.load.{LoadEnv, LoadSettings}
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore

/**
 * The semantic-retrieval adapters of one process: the vector port, the text object store (both
 * READ-ONLY) and what to close when the process stops.
 */
final class SemanticBackends(
    val vectors: VectorStorePort,
    val texts: ObjectStorePort,
    closer: () => Unit = () => ()
) {
  def close(): Unit = closer()
}

/** Builds the semantic adapters from the resolved names. Injectable so a test builds no client. */
trait SemanticFactory {
  def build(settings: LoadSettings): Either[String, SemanticBackends]
}

object SemanticFactory {

  /** The AWS adapters over the default credential chain (no profile, key or endpoint is set). */
  def aws(clients: () => EmbedClients = () => new AwsEmbedClients): SemanticFactory =
    (settings: LoadSettings) =>
      for {
        region <- settings.region.toRight(s"${LoadEnv.Region} (or application.region) is required")
        vector <- settings.vectorBucket.toRight(
          s"${LoadEnv.VectorBucket} (or s3Vectors.vectorBucket) is required"
        )
        rag <- settings.ragBucket.toRight(
          s"${LoadEnv.RagBucket} (or storage.ragBucket) is required"
        )
        backends <- construct(clients, region, vector, rag)
      } yield backends

  /**
   * Builds the clients and adapters. A throw (a bad region, a credential-chain failure) after the
   * first client exists closes what was built and becomes a refusal naming the failure class only,
   * never a stack trace and never a message (a message could carry a value).
   */
  private def construct(
      clients: () => EmbedClients,
      region: String,
      vector: String,
      rag: String
  ): Either[String, SemanticBackends] = {
    var built: Option[EmbedClients] = None
    try {
      val c = clients()
      built = Some(c)
      val texts = new ReadOnlyObjectStore(new S3ObjectStore(c.s3(region), RetryPolicy.none))
      val store = new ReadOnlyVectorStore(
        new S3VectorsStore(
          vector,
          c.s3Vectors(region),
          new RefusingObjectStore,
          rag,
          RetryPolicy.none
        )
      )
      Right(new SemanticBackends(store, texts, () => c.close()))
    } catch {
      case scala.util.control.NonFatal(e) =>
        built.foreach(c => scala.util.Try(c.close()))
        Left(
          s"the semantic retrieval clients could not be built (${e.getClass.getSimpleName}); " +
            s"check the AWS credentials, ${LoadEnv.Region} and the bucket names, or set " +
            s"${SemanticWiring.Env}=off"
        )
    }
  }
}

/** The semantic switch (`SC_SEMANTIC_RETRIEVAL`): on or off. */
object SemanticWiring {

  val Env = "SC_SEMANTIC_RETRIEVAL"

  /**
   * Whether semantic retrieval is wired. Unset means on with hosted providers (the embedder needs a
   * hosted key) and off with local ones. `on` with local providers is refused: the local hash
   * embedder does not match the index vectors, so it would return meaningless neighbours.
   */
  def enabled(env: Map[String, String], mode: ProviderMode): Either[String, Boolean] =
    env.get(Env).map(_.trim.toLowerCase) match {
      case None | Some("") => Right(mode == ProviderMode.Hosted)
      case Some("off") => Right(false)
      case Some("on") =>
        if (mode == ProviderMode.Hosted) Right(true)
        else Left(s"$Env=on needs the hosted providers (the Voyage query embedder)")
      case Some(_) => Left(s"$Env must be on or off")
    }

  /**
   * Resolves the names (`SC_LOAD_*` variables, then the typed configuration) and builds the
   * adapters. The text bucket must be the configured RAG bucket: the runtime allowlists only that
   * bucket for text pointers, so any other would read nothing.
   */
  def build(
      env: Map[String, String],
      config: ScholarChainConfig,
      factory: SemanticFactory
  ): Either[String, SemanticBackends] =
    for {
      resolved <- LoadSettings.resolve(env, None)
      // QUIRK. `LoadSettings.resolve` reads the typed configuration from the environment only (it
      // passes no system properties), whereas Main loaded `config` from the environment AND the
      // system properties. A name that only the system properties supply is absent from `resolved`,
      // so each missing name is filled from `config` here. An env override must then agree with
      // `config`: a bucket or region that differs would send reads where the runtime's allowlist
      // and the loaded indexes do not point.
      settings = resolved.copy(
        region = resolved.region.orElse(Some(config.application.region)),
        vectorBucket = resolved.vectorBucket.orElse(Some(config.s3Vectors.vectorBucket)),
        ragBucket = resolved.ragBucket.orElse(Some(config.storage.ragBucket))
      )
      _ <- LoadSettings.checkVectorModel(settings)
      _ <- Either.cond(
        settings.ragBucket.contains(config.storage.ragBucket),
        (),
        s"${LoadEnv.RagBucket} must equal the configured storage.ragBucket"
      )
      _ <- Either.cond(
        settings.vectorBucket.contains(config.s3Vectors.vectorBucket),
        (),
        s"${LoadEnv.VectorBucket} must equal the configured s3Vectors.vectorBucket"
      )
      _ <- Either.cond(
        settings.region.contains(config.application.region),
        (),
        s"${LoadEnv.Region} must equal the configured application.region"
      )
      backends <- factory.build(settings)
    } yield backends
}

/** The text store of the runtime: every call but `put` goes through; `put` is refused. */
final class ReadOnlyObjectStore(inner: ObjectStorePort) extends ObjectStorePort {
  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] =
    Left(StorageError.invalidRequest("object-store", "the semantic text store is read-only"))
  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
    inner.get(ref, versionId)
  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
    inner.exists(ref, versionId)
  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing] = inner.list(bucket, keyPrefix, maxKeys, continuationToken)
}

/**
 * The vector store of the runtime: only `query` goes through. Create and upsert are refused because
 * the store is read-only. `describeIndex` is refused too: the storage adapter reads the index's
 * stored specification from an object store, which the runtime store deliberately does not have (it
 * is built over a refusing object store), so the call could never succeed. The runtime never calls
 * it.
 */
final class ReadOnlyVectorStore(inner: VectorStorePort) extends VectorStorePort {
  def vectorBucket: String = inner.vectorBucket
  def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
    Left(ReadOnlyVectorStore.refusal("createIndex"))
  def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
    Left(ReadOnlyVectorStore.refusal("describeIndex"))
  def upsert(
      indexName: VectorIndexName,
      vectors: Vector[VectorRecord]
  ): StorageResult[VectorBatchResult] =
    Left(ReadOnlyVectorStore.refusal("upsert"))
  def query(request: VectorQuery): StorageResult[Vector[VectorMatch]] = inner.query(request)
}

object ReadOnlyVectorStore {

  /** The refusal text of a call the runtime vector store does not allow. */
  def refusal(call: String): StorageError =
    StorageError.invalidRequest(
      "vector-store",
      s"$call is refused: the runtime vector store only queries"
    )
}
