package scholarchain.storage

import scholarchain.core.config.ScholarChainConfig
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

/**
 * Builds the four synchronous service clients from the TYPED CONFIGURATION, and from nothing else.
 *
 * WHAT THIS OBJECT IS ALLOWED TO KNOW. The region and the graph host and port come from
 * [[ScholarChainConfig]], which is loaded from a configuration file or from the approved
 * environment variable names. No endpoint, host, port, account identifier, profile name or access
 * material appears as a literal in this file, and none is read from a file here: credentials come
 * from the SDK's own default provider chain, which the deployment configures (`docs/agents.md`
 * section 12).
 *
 * WHAT IT DOES NOT DO. It opens no connection, performs no call and verifies no access. Building a
 * client is local; the first call is what reaches a service, and no `sbt check` test builds one of
 * these. The bounded AWS integration tests build them behind
 * `-Dscholarchain.storage.integration=true` and are skipped by default.
 */
object AwsClients {

  /**
   * The system property that enables the bounded AWS integration tests. It is UNSET in `sbt check`,
   * so those tests are skipped and need nothing from the environment to compile or to run.
   *
   * THE NAME DELIBERATELY DOES NOT START WITH `scholarchain.`.
   * [[scholarchain.core.config.ScholarChainConfigLoader]] refuses an UNKNOWN system property under
   * that prefix, so a property named `scholarchain.storage.integration` would make configuration
   * loading fail in exactly the run that needs it. The hyphen keeps the name readable and outside
   * the configuration namespace.
   */
  val IntegrationProperty = "scholarchain-storage.integration"

  /** True only when the integration property is set to `true`. */
  def integrationEnabled: Boolean =
    Option(System.getProperty(IntegrationProperty)).exists(_.equalsIgnoreCase("true"))

  /** The region the typed configuration names. */
  def regionOf(config: ScholarChainConfig): Region = Region.of(config.application.region)

  def s3(config: ScholarChainConfig): S3Client =
    S3Client.builder.region(regionOf(config)).build

  def dynamoDb(config: ScholarChainConfig): DynamoDbClient =
    DynamoDbClient.builder.region(regionOf(config)).build

  def s3Vectors(config: ScholarChainConfig): S3VectorsClient =
    S3VectorsClient.builder.region(regionOf(config)).build

  /**
   * The graph client. A Neptune data-plane client addresses one cluster, so it needs the endpoint
   * the configuration carries; the URI is assembled here from `neptune.endpoint` and `neptune.port`
   * and is never written down.
   */
  def neptunedata(config: ScholarChainConfig): NeptunedataClient =
    NeptunedataClient.builder
      .region(regionOf(config))
      .endpointOverride(
        java.net.URI.create(s"https://${config.neptune.endpoint}:${config.neptune.port}")
      )
      .build
}
