package casa.nerds.lookout.cloud.aws

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The AWS Signature Version 4 test suite, as botocore ships it
 * (tests/unit/auth/aws4_testsuite): its credentials, region, service and date, and the
 * Authorization header it expects of each request.
 */
class SigV4Test {
  private val keys = AwsCredentials("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY")
  private val at = Instant.parse("2015-08-30T12:36:00Z")
  private val host = "example.amazonaws.com"

  private fun authorization(request: AwsRequest, credentials: AwsCredentials = keys) = SigV4(credentials, "us-east-1", "service").sign(request, at).getValue("authorization")

  @Test
  fun getVanilla() {
    assertEquals(
      "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31",
      authorization(AwsRequest("GET", host)),
    )
  }

  @Test
  fun getVanillaQueryOrderKeyCase() {
    assertEquals(
      "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, Signature=b97d918cfa904a5beff61c982a1b6f458b799221646efd99d3219ec94cdf2500",
      authorization(AwsRequest("GET", host, query = listOf("Param2" to "value2", "Param1" to "value1"))),
    )
  }

  @Test
  fun getVanillaQueryUnreserved() {
    val unreserved = "-._~0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    assertEquals(
      "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, Signature=9c3e54bfcdf0b19771a7f523ee5669cdf59bc7cc0884027167c21bb143a40197",
      authorization(AwsRequest("GET", host, query = listOf(unreserved to unreserved))),
    )
  }

  @Test
  fun getVanillaWithSessionToken() {
    val headers = SigV4(keys.copy(sessionToken = "6e86291e8372ff2a2260956d9b8aae1d763fbf315fa00fa31553b73ebf194267"), "us-east-1", "service").sign(AwsRequest("GET", host), at)
    assertEquals("6e86291e8372ff2a2260956d9b8aae1d763fbf315fa00fa31553b73ebf194267", headers["x-amz-security-token"])
    assertEquals("20150830T123600Z", headers["x-amz-date"])
    assertEquals(
      "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date;x-amz-security-token, Signature=07ec1639c89043aa0e3e2de82b96708f198cceab042d4a97044c66dd9f74e7f8",
      headers["authorization"],
    )
  }

  @Test
  fun postXWwwFormUrlencoded() {
    val body = "Param1=value1".toByteArray()
    assertEquals(
      "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=content-type;host;x-amz-date, Signature=ff11897932ad3f4e8b18135d722051e5ac45fc38421b1da7b9d196a0fe09473a",
      authorization(AwsRequest("POST", host, headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"), payloadHash = SigV4.sha256Hex(body))),
    )
  }

  /** The derived key of the IAM documentation's example (reference_sigv-create-signed-request.html). */
  @Test
  fun derivesTheSigningKey() {
    val key = SigV4.signingKey("wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", "20120215", "us-east-1", "iam")
    assertEquals("f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d", key.joinToString("") { "%02x".format(it) })
  }

  @Test
  fun encodesAllButTheUnreservedCharacters() {
    assertEquals("a%2Fb%3Bc%20d%2B%3D~._-%C3%A9", SigV4.encode("a/b;c d+=~._-é"))
  }

  @Test
  fun keepsTheSecretOutOfItsText() {
    assertFalse("wJalr" in keys.toString())
    assertFalse("AKID" in keys.toString())
  }
}
