package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.cloud.CredentialsRefused
import casa.nerds.lookout.text.en
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** STS answers as the STS API reference shows them (GetCallerIdentity, AssumeRole, ErrorResponse). */
class StsTest {
  private val server = MockWebServer()
  private val keys = AwsCredentials("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY")
  private val at = Instant.parse("2026-12-07T10:00:00Z")

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun take() = server.takeRequest(10, TimeUnit.SECONDS) ?: throw AssertionError("no request reached the server")

  private val endpoint
    get() = server.url("").toString().trimEnd('/')

  private val sts
    get() = Sts(OkHttpClient()) { endpoint }

  @Test
  fun sendsTheTokensUrlWithItsClusterHeader() {
    server.enqueue(
      MockResponse(
        body =
          """<GetCallerIdentityResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
            |  <GetCallerIdentityResult>
            |  <Arn>arn:aws:iam::123456789012:user/Alice</Arn>
            |    <UserId>AKIAI44QH8DHBEXAMPLE</UserId>
            |    <Account>123456789012</Account>
            |  </GetCallerIdentityResult>
            |  <ResponseMetadata><RequestId>01234567-89ab-cdef-0123-456789abcdef</RequestId></ResponseMetadata>
            |</GetCallerIdentityResponse>"""
            .trimMargin()
      )
    )
    val token = EksToken.token(keys, "my-cluster", "us-west-2", at, endpoint)
    assertEquals("arn:aws:iam::123456789012:user/Alice", sts.callerArn(token, "my-cluster"))
    val request = take()
    assertEquals("GET", request.method)
    assertEquals("my-cluster", request.headers["x-k8s-aws-id"])
    assertTrue(request.target.startsWith("/?Action=GetCallerIdentity&Version=2011-06-15&X-Amz-Algorithm=AWS4-HMAC-SHA256"))
  }

  @Test
  fun refusedCredentialsAreTold() {
    server.enqueue(
      MockResponse(
        code = 403,
        body =
          """<ErrorResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
            |  <Error><Type>Sender</Type><Code>InvalidClientTokenId</Code><Message>The security token included in the request is invalid.</Message></Error>
            |  <RequestId>4b3e1c3e-0000-0000-0000-000000000000</RequestId>
            |</ErrorResponse>"""
            .trimMargin()
      )
    )
    val e = assertThrows(CredentialsRefused::class.java) { sts.callerArn(EksToken.token(keys, "c", "us-east-1", at, endpoint), "c") }
    assertTrue(e.message.contains("InvalidClientTokenId: The security token included in the request is invalid."))
  }

  @Test
  fun aServerErrorIsNoVerdictOnTheCredentials() {
    server.enqueue(MockResponse(code = 503, body = "<ErrorResponse/>"))
    val e = assertThrows(IOException::class.java) { sts.callerArn(EksToken.token(keys, "c", "us-east-1", at, endpoint), "c") }
    assertFalse(e is CredentialsRefused)
  }

  @Test
  fun assumesARoleWithASignedPost() {
    server.enqueue(
      MockResponse(
        body =
          """<AssumeRoleResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
            |<AssumeRoleResult>
            |    <AssumedRoleUser>
            |      <Arn>arn:aws:sts::123456789012:assumed-role/demo/lookout-1796637600</Arn>
            |      <AssumedRoleId>ARO123EXAMPLE123:lookout-1796637600</AssumedRoleId>
            |    </AssumedRoleUser>
            |    <Credentials>
            |      <AccessKeyId>ASIAIOSFODNN7EXAMPLE</AccessKeyId>
            |      <SecretAccessKey>wJalrXUtnFEMI/K7MDENG/bPxRfiCYzEXAMPLEKEY</SecretAccessKey>
            |      <SessionToken>
            |       AQoDYXdzEPT//////////wEXAMPLEtc764bNrC9SAPBSM22wDOk4x4HIZ8j4FZTwdQW
            |      </SessionToken>
            |      <Expiration>2026-12-07T11:00:00Z</Expiration>
            |    </Credentials>
            |    <PackedPolicySize>6</PackedPolicySize>
            |  </AssumeRoleResult>
            |  <ResponseMetadata><RequestId>c6104cbe-af31-11e0-8154-cbc7ccf896c7</RequestId></ResponseMetadata>
            |</AssumeRoleResponse>"""
            .trimMargin()
      )
    )
    val role = sts.assumeRole(keys, "arn:aws:iam::123456789012:role/demo", "us-east-1", at)
    assertEquals(AwsCredentials("ASIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYzEXAMPLEKEY", "AQoDYXdzEPT//////////wEXAMPLEtc764bNrC9SAPBSM22wDOk4x4HIZ8j4FZTwdQW"), role.credentials)
    assertEquals(Instant.parse("2026-12-07T11:00:00Z").epochSecond, role.expiresAt)
    val request = take()
    assertEquals("POST", request.method)
    assertEquals(
      "Action=AssumeRole&Version=2011-06-15&RoleArn=arn%3Aaws%3Aiam%3A%3A123456789012%3Arole%2Fdemo&RoleSessionName=lookout-1796637600&DurationSeconds=3600",
      request.body?.utf8(),
    )
    assertEquals("20261207T100000Z", request.headers["x-amz-date"])
    assertTrue(request.headers["authorization"]!!.startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261207/us-east-1/sts/aws4_request, SignedHeaders=content-type;host;x-amz-date, Signature="))
  }

  private fun temporary(call: String) =
    "<${call}Response><${call}Result><Credentials><AccessKeyId>ASIAEXAMPLE</AccessKeyId><SecretAccessKey>s</SecretAccessKey><SessionToken>st</SessionToken>" +
      "<Expiration>2026-12-07T22:00:00Z</Expiration></Credentials></${call}Result></${call}Response>"

  @Test
  fun aRoleIsAssumedWithTheExternalIdItAsksFor() {
    server.enqueue(MockResponse(body = temporary("AssumeRole")))
    val _ = sts.assumeRole(keys, "arn:aws:iam::123456789012:role/demo", "us-east-1", at, externalId = "a/b=c")
    assertTrue(take().body!!.utf8().endsWith("&DurationSeconds=3600&ExternalId=a%2Fb%3Dc"))
  }

  @Test
  fun aCodeOfMfaOpensASessionOfTwelveHours() {
    server.enqueue(MockResponse(body = temporary("GetSessionToken")))
    val session = sts.sessionToken(keys, "arn:aws:iam::123456789012:mfa/ada", "123456", "us-east-1", at)
    assertEquals(Expiring(AwsCredentials("ASIAEXAMPLE", "s", "st"), Instant.parse("2026-12-07T22:00:00Z").epochSecond), session)
    val request = take()
    assertEquals("Action=GetSessionToken&Version=2011-06-15&DurationSeconds=43200&SerialNumber=arn%3Aaws%3Aiam%3A%3A123456789012%3Amfa%2Fada&TokenCode=123456", request.body?.utf8())
    assertTrue(request.headers["authorization"]!!.contains("Credential=AKIDEXAMPLE/"))
  }

  @Test
  fun aWrongCodeIsToldWithoutIt() {
    server.enqueue(MockResponse(code = 403, body = "<ErrorResponse><Error><Type>Sender</Type><Code>AccessDenied</Code><Message>MultiFactorAuthentication failed with invalid MFA one time pass code.</Message></Error></ErrorResponse>"))
    val e = assertThrows(CredentialsRefused::class.java) { sts.sessionToken(keys, "arn:aws:iam::123456789012:mfa/ada", "123456", "us-east-1", at) }
    assertEquals("The check of the MFA code was refused: AccessDenied: MultiFactorAuthentication failed with invalid MFA one time pass code.", e.en())
  }

  @Test
  fun aRoleItMayNotAssumeIsRefused() {
    server.enqueue(MockResponse(code = 403, body = "<ErrorResponse><Error><Type>Sender</Type><Code>AccessDenied</Code><Message>not authorized to perform: sts:AssumeRole</Message></Error></ErrorResponse>"))
    assertThrows(CredentialsRefused::class.java) { sts.assumeRole(keys, "arn:aws:iam::123456789012:role/demo", "us-east-1", at) }
  }
}
