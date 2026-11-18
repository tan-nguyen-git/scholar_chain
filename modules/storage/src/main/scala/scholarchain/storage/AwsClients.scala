package scholarchain.storage

import scholarchain.core.config.ScholarChainConfig
import software.amazon.awssdk.core.client.config.{
  ClientOverrideConfiguration,
  SdkAdvancedClientOption
}
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

/**
 * Builds the four synchronous service clients from the TYPED CONFIGURATION, with one optional,
 * guarded override for a local emulator.
 *
 * WHAT THIS OBJECT IS ALLOWED TO KNOW. The region and the graph host and port come from
 * [[ScholarChainConfig]], which is loaded from a configuration file or from the approved
 * environment variable names. No endpoint, host, port, account identifier, profile name or access
 * material appears as a literal in this file, and none is read from a file here: credentials come
 * from the SDK's own default provider chain, which the deployment configures (`docs/agents.md`
 * section 12).
 *
 * THE ONE OVERRIDE. A local AWS Emulator endpoint is read from the JVM property
 * `scholarchain-storage.emulator-endpoint` ([[EmulatorEndpoint.Property]]). It takes effect only
 * when `scholarchain-storage.integration=true` ([[IntegrationProperty]]). [[EmulatorEndpoint]]
 * guards the value: https only, host exactly `127.0.0.1`, `localhost` or `[::1]`, no user
 * information, query, fragment or path; a bad value is an error, never silently dropped. With an
 * endpoint, S3 uses path-style addressing and host-prefix injection is disabled on the S3, DynamoDB
 * and S3 Vectors clients. The Neptune client is not affected. When the property is absent the
 * clients are built exactly as before.
 *
 * WHAT IT DOES NOT DO. It opens no connection, performs no call and verifies no access. Building a
 * client is local; the first call is what reaches a service. The only tests that build clients are
 * the local, no-call construction checks in `EmulatorEndpointSpec` (they close every client) and
 * the bounded AWS integration tests, which build them behind
 * `-Dscholarchain-storage.integration=true` and are skipped by default.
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

  /** The local-emulator endpoint, only when integration is on and the property passes the guard. */
  def emulatorEndpoint: Option[java.net.URI] = EmulatorEndpoint.fromSystemProperties()

  def s3(config: ScholarChainConfig): S3Client =
    s3(regionOf(config), emulatorEndpoint)

  def dynamoDb(config: ScholarChainConfig): DynamoDbClient =
    dynamoDb(regionOf(config), emulatorEndpoint)

  def s3Vectors(config: ScholarChainConfig): S3VectorsClient =
    s3Vectors(regionOf(config), emulatorEndpoint)

  /** Without an endpoint this is exactly the original builder. With one: override, path style. */
  def s3(region: Region, emulator: Option[java.net.URI]): S3Client =
    emulator match {
      case None => S3Client.builder.region(region).build
      case Some(uri) =>
        S3Client.builder
          .region(region)
          .endpointOverride(uri)
          .forcePathStyle(true)
          .overrideConfiguration(noHostPrefix)
          .build
    }

  def dynamoDb(region: Region, emulator: Option[java.net.URI]): DynamoDbClient =
    emulator match {
      case None => DynamoDbClient.builder.region(region).build
      case Some(uri) =>
        DynamoDbClient.builder
          .region(region)
          .endpointOverride(uri)
          .overrideConfiguration(noHostPrefix)
          .build
    }

  def s3Vectors(region: Region, emulator: Option[java.net.URI]): S3VectorsClient =
    emulator match {
      case None => S3VectorsClient.builder.region(region).build
      case Some(uri) =>
        S3VectorsClient.builder
          .region(region)
          .endpointOverride(uri)
          .overrideConfiguration(noHostPrefix)
          .build
    }

  private def noHostPrefix: ClientOverrideConfiguration =
    ClientOverrideConfiguration.builder
      .putAdvancedOption(
        SdkAdvancedClientOption.DISABLE_HOST_PREFIX_INJECTION,
        java.lang.Boolean.TRUE
      )
      .build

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
