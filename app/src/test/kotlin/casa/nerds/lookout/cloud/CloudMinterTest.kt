package casa.nerds.lookout.cloud

import casa.nerds.lookout.cloud.aws.AwsSso
import casa.nerds.lookout.cloud.aws.EksToken
import casa.nerds.lookout.cloud.aws.Sts
import casa.nerds.lookout.testing.FakeServer
import java.io.IOException
import java.util.Base64
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudMinterTest {
  private val server = FakeServer()

  private fun take() = server.takeRequest()

  private val base
    get() = server.url("").toString().trimEnd('/')

  private fun clients(http: OkHttpClient = server.client) =
    CloudClients(http, sts = Sts(http) { base }, stsEndpoint = { base }, sso = AwsSso(http, { base }, { base }), digitalOcean = DigitalOceanApi(http, base))

  private val eks = CloudPlugin.Eks("my-cluster", "us-west-2")
  private val now = 1_796_637_600L

  private fun url(token: String) = Base64.getUrlDecoder().decode(token.removePrefix(EksToken.PREFIX)).decodeToString()

  @Test
  fun signsAnEksTokenWithTheKeysForFifteenMinutes() {
    val mint = CloudMinter(eks, clients()).mint(CloudCredentials.AwsKeys("AKIDEXAMPLE", "secret", region = "us-west-2"), now)
    assertEquals(now + 900, mint.token.expiresAt)
    assertTrue(url(mint.token.token).contains("X-Amz-Credential=AKIDEXAMPLE%2F20261207%2Fus-west-2%2Fsts%2Faws4_request"))
    assertNull(mint.renewed)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun assumesTheRoleOnceForAsLongAsItsCredentialsLast() {
    server.enqueue(MockResponse(body = assumed("ASIAROLE", now + 3600)))
    val minter = CloudMinter(eks, clients())
    val keys = CloudCredentials.AwsKeys("AKIDEXAMPLE", "secret", roleArn = "arn:aws:iam::111122223333:role/eks-viewer", region = "us-west-2")
    assertTrue(url(minter.mint(keys, now).token.token).contains("X-Amz-Credential=ASIAROLE%2F"))
    assertTrue(url(minter.mint(keys, now + 840).token.token).contains("X-Amz-Security-Token=role-session"))
    assertEquals(1, server.requestCount)
    // Too close to their end to outlive a token: assumed again.
    server.enqueue(MockResponse(body = assumed("ASIAROLE2", now + 7200)))
    assertTrue(url(minter.mint(keys, now + 2700).token.token).contains("X-Amz-Credential=ASIAROLE2%2F"))
    assertEquals(2, server.requestCount)
  }

  @Test
  fun theSessionOfAnMfaCodeEndsAndIsNotSentOnceOver() {
    server.enqueue(MockResponse(body = assumed("ASIAROLE", now + 3600)))
    val minter = CloudMinter(eks, clients())
    val session = CloudCredentials.AwsKeys("ASIASESSION", "secret", "st", roleArn = "arn:aws:iam::111122223333:role/eks-viewer", region = "us-west-2", expiresAt = now + 600)
    assertTrue(url(minter.mint(session, now).token.token).contains("X-Amz-Credential=ASIAROLE%2F"))
    // The role outlives the session it was assumed with.
    assertTrue(url(minter.mint(session, now + 1200).token.token).contains("X-Amz-Credential=ASIAROLE%2F"))
    assertTrue(assertThrows(CredentialsRefused::class.java) { minter.mint(session, now + 3000) }.ended)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun anotherRoleOrAnotherKeyIsAskedForAtOnce() {
    server.enqueue(MockResponse(body = assumed("ASIAADMIN", now + 3600)))
    server.enqueue(MockResponse(body = assumed("ASIAVIEWER", now + 3600)))
    server.enqueue(MockResponse(body = assumed("ASIAOTHER", now + 3600)))
    val minter = CloudMinter(eks, clients())
    val admin = CloudCredentials.AwsKeys("AKIDEXAMPLE", "secret", roleArn = "arn:aws:iam::111122223333:role/eks-admin", region = "us-west-2")
    val viewer = admin.copy(roleArn = "arn:aws:iam::111122223333:role/eks-viewer")
    assertTrue(url(minter.mint(admin, now).token.token).contains("X-Amz-Credential=ASIAADMIN%2F"))
    assertTrue(url(minter.mint(viewer, now + 1).token.token).contains("X-Amz-Credential=ASIAVIEWER%2F"))
    // Once checked they are stored with whose they are: the same sign-in.
    assertTrue(url(minter.mint(viewer.copy(who = "arn:aws:sts::111122223333:assumed-role/eks-viewer/ada"), now + 2).token.token).contains("X-Amz-Credential=ASIAVIEWER%2F"))
    assertEquals(2, server.requestCount)
    assertTrue(url(minter.mint(viewer.copy(accessKeyId = "AKIDOTHER"), now + 3).token.token).contains("X-Amz-Credential=ASIAOTHER%2F"))
    // No role: the key signs by itself.
    assertTrue(url(minter.mint(viewer.copy(roleArn = null), now + 4).token.token).contains("X-Amz-Credential=AKIDEXAMPLE%2F"))
    assertEquals(3, server.requestCount)
  }

  @Test
  fun anotherIdentityCenterRoleIsAskedForAndARenewedTokenIsTheSameSignIn() {
    fun role(id: String) = MockResponse(body = """{"roleCredentials":{"accessKeyId":"$id","secretAccessKey":"s","sessionToken":"st","expiration":${(now + 3600) * 1000}}}""")
    server.enqueue(role("ASIAADMIN"))
    server.enqueue(role("ASIAREADER"))
    val minter = CloudMinter(eks, clients())
    val admin = CloudCredentials.AwsSso("https://example.awsapps.com/start", "eu-west-1", "111122223333", "Admin", "us-west-2", "cid", "csecret", now + 86400, "at1", now + 7200, "rt1")
    val reader = admin.copy(roleName = "ReadOnly")
    assertTrue(url(minter.mint(admin, now).token.token).contains("X-Amz-Credential=ASIAADMIN%2F"))
    assertTrue(url(minter.mint(reader, now).token.token).contains("X-Amz-Credential=ASIAREADER%2F"))
    assertTrue(url(minter.mint(reader.copy(accessToken = "at2", refreshToken = "rt2"), now).token.token).contains("X-Amz-Credential=ASIAREADER%2F"))
    assertEquals(2, server.requestCount)
  }

  @Test
  fun whatWasKeptOfARoleIsForgotten() {
    server.enqueue(MockResponse(body = assumed("ASIAROLE", now + 3600)))
    server.enqueue(MockResponse(body = assumed("ASIAROLE2", now + 3600)))
    val minter = CloudMinter(eks, clients())
    val keys = CloudCredentials.AwsKeys("AKIDEXAMPLE", "secret", roleArn = "arn:aws:iam::111122223333:role/eks-viewer", region = "us-west-2")
    minter.mint(keys, now)
    minter.forget()
    assertTrue(url(minter.mint(keys, now).token.token).contains("X-Amz-Credential=ASIAROLE2%2F"))
  }

  @Test
  fun aRenewedIdentityCenterTokenIsGivenBackByTheNextMintWhenTheRoleCouldNotBeRead() {
    server.enqueue(MockResponse(body = """{"accessToken":"at2","tokenType":"Bearer","expiresIn":28800,"refreshToken":"rt2"}"""))
    server.enqueue(MockResponse(code = 500, body = "{}"))
    server.enqueue(MockResponse(body = """{"roleCredentials":{"accessKeyId":"ASIASSO","secretAccessKey":"s","sessionToken":"st","expiration":${(now + 3600) * 1000}}}"""))
    val minter = CloudMinter(eks, clients())
    val sso = CloudCredentials.AwsSso("https://example.awsapps.com/start", "eu-west-1", "111122223333", "ReadOnly", "us-west-2", "cid", "csecret", now + 86400, "at1", now - 1, "rt1")
    assertThrows(IOException::class.java) { minter.mint(sso, now) }
    // The refresh token is not used a second time.
    assertEquals(sso.copy(accessToken = "at2", accessTokenExpiresAt = now + 28800, refreshToken = "rt2"), minter.mint(sso, now + 5).renewed)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun renewsTheIdentityCenterTokenWithItsRefreshToken() {
    server.enqueue(MockResponse(body = """{"accessToken":"at2","tokenType":"Bearer","expiresIn":28800,"refreshToken":"rt2"}"""))
    server.enqueue(MockResponse(body = """{"roleCredentials":{"accessKeyId":"ASIASSO","secretAccessKey":"s","sessionToken":"st","expiration":${(now + 3600) * 1000}}}"""))
    val sso = CloudCredentials.AwsSso("https://x.awsapps.com/start", "eu-west-1", "111122223333", "ReadOnly", "us-west-2", "cid", "csecret", now + 86400, "at1", now - 1, "rt1", "arn:aws:sts::1:assumed-role/ReadOnly/ada")
    val mint = CloudMinter(eks, clients()).mint(sso, now)
    assertEquals(sso.copy(accessToken = "at2", accessTokenExpiresAt = now + 28800, refreshToken = "rt2"), mint.renewed)
    assertTrue(url(mint.token.token).contains("X-Amz-Credential=ASIASSO%2F"))
    assertEquals("/token", take().target)
    assertEquals("at2", take().headers["x-amz-sso_bearer_token"])
  }

  @Test
  fun assumesTheRoleOfAProfileWithTheIdentityCenterCredentials() {
    server.enqueue(MockResponse(body = """{"roleCredentials":{"accessKeyId":"ASIASSO","secretAccessKey":"s","sessionToken":"st","expiration":${(now + 3600) * 1000}}}"""))
    server.enqueue(MockResponse(body = assumed("ASIAROLE", now + 3600)))
    val sso = CloudCredentials.AwsSso("https://example.awsapps.com/start", "eu-west-1", "123456789012", "ReadOnly", "us-west-2", "cid", "csecret", now + 86400, "at1", now + 3600, "rt1", roleArn = "arn:aws:iam::210987654321:role/eks-admin")
    val minter = CloudMinter(eks, clients())
    assertTrue(url(minter.mint(sso, now).token.token).contains("X-Amz-Credential=ASIAROLE%2F"))
    assertEquals("at1", take().headers["x-amz-sso_bearer_token"])
    val assume = take()
    assertTrue(assume.body!!.utf8().contains("RoleArn=arn%3Aaws%3Aiam%3A%3A210987654321%3Arole%2Feks-admin"))
    // The SSO role's own keys sign the AssumeRole call.
    assertTrue(assume.headers["Authorization"]!!.contains("Credential=ASIASSO/"))
    // Kept until near their end, as for an access key.
    minter.mint(sso, now + 840)
    assertEquals(2, server.requestCount)
  }

  @Test
  fun anIdentityCenterSignInWithNothingLeftToRenewEnds() {
    val sso = CloudCredentials.AwsSso("https://x.awsapps.com/start", "eu-west-1", "1", "r", "us-west-2", "cid", "csecret", now + 86400, "at1", now - 1, null)
    assertThrows(CredentialsRefused::class.java) { CloudMinter(eks, clients()).mint(sso, now) }
  }

  @Test
  fun digitalOceanAndRancherTokens() {
    server.enqueue(MockResponse(body = """{"token":"cluster-token","expires_at":"2026-12-14T10:00:00Z"}"""))
    val token = CloudMinter(CloudPlugin.DigitalOcean("c1"), clients()).mint(CloudCredentials.DigitalOcean("api"), now).token
    assertEquals(MintedToken("cluster-token", 1797242400), token)
    assertEquals(MintedToken("token-a:b", null), CloudMinter(CloudPlugin.Rancher("r"), clients()).mint(CloudCredentials.Rancher("token-a:b"), now).token)
  }

  private fun assumed(id: String, expires: Long) =
    "<AssumeRoleResponse><AssumeRoleResult><Credentials><AccessKeyId>$id</AccessKeyId><SecretAccessKey>s</SecretAccessKey><SessionToken>role-session</SessionToken>" +
      "<Expiration>${java.time.Instant.ofEpochSecond(expires)}</Expiration></Credentials></AssumeRoleResult></AssumeRoleResponse>"
}
