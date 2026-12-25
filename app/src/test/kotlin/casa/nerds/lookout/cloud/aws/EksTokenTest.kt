package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.en
import java.time.Instant
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tokens `aws eks get-token` makes: the expected values come from botocore 1.43 (the
 * library of the AWS CLI), with the same credentials and a clock frozen at 2026-12-07 10:00
 * UTC, through `generate_presigned_url('get_caller_identity', ExpiresIn=60)` with the
 * `x-k8s-aws-id` header added before signing, as `awscli/customizations/eks/get_token.py` does.
 */
class EksTokenTest {
  private val keys = AwsCredentials("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY")
  private val at = Instant.parse("2026-12-07T10:00:00Z")

  @Test
  fun presignsGetCallerIdentityAsTheAwsCli() {
    assertEquals(
      "https://sts.us-west-2.amazonaws.com/?Action=GetCallerIdentity&Version=2011-06-15&X-Amz-Algorithm=AWS4-HMAC-SHA256" +
        "&X-Amz-Credential=AKIDEXAMPLE%2F20261207%2Fus-west-2%2Fsts%2Faws4_request&X-Amz-Date=20261207T100000Z" +
        "&X-Amz-SignedHeaders=host%3Bx-k8s-aws-id&X-Amz-Expires=60&X-Amz-Signature=48e05ccb78339c2855b94d32989a072d775140ece7153afb324339060ff18616",
      EksToken.url(keys, "my-cluster", "us-west-2", at),
    )
  }

  @Test
  fun signsTheSessionTokenOfTemporaryCredentials() {
    val temporary = keys.copy(sessionToken = "FwoGZXIvYXdzEJr//////////wEaDOEXAMPLE+/==")
    assertEquals(
      "https://sts.eu-west-3.amazonaws.com/?Action=GetCallerIdentity&Version=2011-06-15&X-Amz-Algorithm=AWS4-HMAC-SHA256" +
        "&X-Amz-Credential=AKIDEXAMPLE%2F20261207%2Feu-west-3%2Fsts%2Faws4_request&X-Amz-Date=20261207T100000Z" +
        "&X-Amz-SignedHeaders=host%3Bx-k8s-aws-id&X-Amz-Expires=60" +
        "&X-Amz-Security-Token=FwoGZXIvYXdzEJr%2F%2F%2F%2F%2F%2F%2F%2F%2F%2FwEaDOEXAMPLE%2B%2F%3D%3D" +
        "&X-Amz-Signature=2390a6ad155b236fb2bb127921663a821b1c1f219e314d49bc0cc7d4df2bfcad",
      EksToken.url(temporary, "prod", "eu-west-3", at),
    )
  }

  @Test
  fun wrapsTheUrlAsEksReadsIt() {
    val token = EksToken.token(keys, "my-cluster", "us-west-2", at)
    assertEquals(
      "k8s-aws-v1.aHR0cHM6Ly9zdHMudXMtd2VzdC0yLmFtYXpvbmF3cy5jb20vP0FjdGlvbj1HZXRDYWxsZXJJZGVudGl0eSZWZXJzaW9uPTIwMTEtMDYtMTUmWC1BbXotQWxnb3JpdGhtPUFXUzQtSE1BQy1TSEEyNTYmWC1BbXotQ3JlZGVudGlhbD1BS0lERVhBTVBMRSUyRjIwMjYxMjA3JTJGdXMtd2VzdC0yJTJGc3RzJTJGYXdzNF9yZXF1ZXN0JlgtQW16LURhdGU9MjAyNjEyMDdUMTAwMDAwWiZYLUFtei1TaWduZWRIZWFkZXJzPWhvc3QlM0J4LWs4cy1hd3MtaWQmWC1BbXotRXhwaXJlcz02MCZYLUFtei1TaWduYXR1cmU9NDhlMDVjY2I3ODMzOWMyODU1Yjk0ZDMyOTg5YTA3MmQ3NzUxNDBlY2U3MTUzYWZiMzI0MzM5MDYwZmYxODYxNg",
      token,
    )
    // base64url without padding: no '+', '/' or '=' for the API server to trip on.
    assertTrue(token.removePrefix(EksToken.PREFIX).none { it in "+/=" })
    assertEquals(EksToken.url(keys, "my-cluster", "us-west-2", at), Base64.getUrlDecoder().decode(token.removePrefix(EksToken.PREFIX)).decodeToString())
  }

  @Test
  fun eachPartitionHasItsDomain() {
    assertEquals("https://sts.cn-north-1.amazonaws.com.cn", EksToken.stsEndpoint("cn-north-1"))
    assertEquals("https://portal.sso.eusc-de-east-1.amazonaws.eu", AwsHosts.url("portal.sso", "eusc-de-east-1"))
    assertEquals("https://sts.us-east-1.amazonaws.com", EksToken.stsEndpoint("us-east-1"))
  }

  @Test
  fun aRegionThatWouldChangeTheHostIsRefused() {
    for (region in listOf("eu west 3", "example.com/", "a@b-c", "EU-WEST-3", "", "x")) {
      val refused = assertThrows(TxtIOException::class.java) { EksToken.stsEndpoint(region) }
      assertEquals("$region is not an AWS region. Enter one such as eu-west-3.", refused.txt.en())
    }
  }

  @Test
  fun signsTheHostWithItsPortForAnotherEndpoint() {
    assertTrue(EksToken.url(keys, "c", "us-east-1", at, "http://127.0.0.1:4566").startsWith("http://127.0.0.1:4566/?Action=GetCallerIdentity"))
  }
}
