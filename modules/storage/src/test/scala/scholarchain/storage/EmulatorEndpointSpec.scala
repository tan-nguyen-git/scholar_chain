package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import software.amazon.awssdk.regions.Region

/** The emulator-endpoint guard and the unchanged default path. Needs no AWS and makes no call. */
final class EmulatorEndpointSpec extends AnyFreeSpec with Matchers {

  "accepted endpoints" - {
    Vector(
      "https://127.0.0.1:9297",
      "https://localhost:9297",
      "https://[::1]:9297",
      "https://127.0.0.1",
      "https://LOCALHOST:9297/",
      " https://127.0.0.1:9297 "
    ).foreach { value =>
      s"$value is accepted" in {
        EmulatorEndpoint.parse(value).isRight shouldBe true
      }
    }
  }

  "refused endpoints name the rule and never echo the value" - {
    Vector(
      "http://127.0.0.1:9297" -> "http",
      "https://0.0.0.0:9297" -> "0.0.0.0",
      "https://s3.us-east-1.amazonaws.com" -> "public",
      "https://user:hunter2@127.0.0.1:9297" -> "userinfo",
      "https://localhost@evil.com" -> "userinfo lookalike",
      "https://:9297" -> "missing host",
      "https://localhost.evil.com:9297" -> "lookalike suffix",
      "https://evil-localhost:9297" -> "lookalike prefix",
      "https://127.0.0.1.evil.com" -> "lookalike ip",
      "https://127.0.0.2:9297" -> "other loopback",
      "https://127.0.0.1:9297/path" -> "path",
      "https://127.0.0.1:9297?x=1" -> "query",
      "https://127.0.0.1:9297#f" -> "fragment",
      "ftp://127.0.0.1" -> "scheme",
      "localhost:9297" -> "no scheme",
      "" -> "empty",
      "   " -> "blank",
      "https://127.0.0.1\\@evil.com" -> "backslash",
      "https://localhost.:9297" -> "trailing dot",
      "https://%6Cocalhost:9297" -> "percent-encoded host",
      "https://\u217Cocalhost:9297" -> "unicode lookalike host",
      "https://[::1%25lo0]:9297" -> "ipv6 zone",
      "https://[0:0:0:0:0:0:0:1]:9297" -> "long-form ipv6 loopback",
      "https://[::0001]:9297" -> "zero-padded ipv6 loopback",
      "https://@localhost:9297" -> "empty userinfo",
      "https://localhost:abc" -> "non-numeric port"
    ).foreach { (value, label) =>
      s"$label is refused" in {
        val result = EmulatorEndpoint.parse(value)
        result.isLeft shouldBe true
        val message = result.swap.toOption.get
        message should startWith("refused: ")
        message should endWith(EmulatorEndpoint.Rule)
        message should not include "hunter2"
        if (value.trim.nonEmpty) (message should not).include(value.trim): Unit
      }
    }
  }

  "effect is limited to the integration path" - {
    "the property is ignored while integration is off" in {
      EmulatorEndpoint.resolve(false, Some("https://127.0.0.1:9297")) shouldBe Right(None)
      EmulatorEndpoint.resolve(false, Some("https://evil.com")) shouldBe Right(None)
    }
    "no property means no override" in {
      EmulatorEndpoint.resolve(true, None) shouldBe Right(None)
    }
    "a bad value with integration on is an error, not a silent drop" in {
      EmulatorEndpoint.resolve(true, Some("https://evil.com")).isLeft shouldBe true
    }
    "a good value with integration on is returned" in {
      EmulatorEndpoint.resolve(true, Some("https://127.0.0.1:9297")).map(_.map(_.getPort)) shouldBe
        Right(Some(9297))
    }
  }

  "client construction" - {
    val region = Region.US_EAST_1
    val uri = java.net.URI.create("https://127.0.0.1:9297")

    "the default path sets no endpoint override" in {
      val s3 = AwsClients.s3(region, None)
      val ddb = AwsClients.dynamoDb(region, None)
      val vec = AwsClients.s3Vectors(region, None)
      try {
        s3.serviceClientConfiguration.endpointOverride.isPresent shouldBe false
        ddb.serviceClientConfiguration.endpointOverride.isPresent shouldBe false
        vec.serviceClientConfiguration.endpointOverride.isPresent shouldBe false
      } finally { s3.close(); ddb.close(); vec.close() }
    }

    "an emulator endpoint is applied to all three clients" in {
      val s3 = AwsClients.s3(region, Some(uri))
      val ddb = AwsClients.dynamoDb(region, Some(uri))
      val vec = AwsClients.s3Vectors(region, Some(uri))
      try {
        s3.serviceClientConfiguration.endpointOverride.get shouldBe uri
        ddb.serviceClientConfiguration.endpointOverride.get shouldBe uri
        vec.serviceClientConfiguration.endpointOverride.get shouldBe uri
      } finally { s3.close(); ddb.close(); vec.close() }
    }
  }
}
