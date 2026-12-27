package casa.nerds.lookout.cloud

import casa.nerds.lookout.cloud.aws.AwsSso
import casa.nerds.lookout.cloud.aws.Sts
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.oidc.SignInState
import casa.nerds.lookout.oidc.jwt
import casa.nerds.lookout.text.en
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Whole sign-ins against recorded answers of each cloud: nothing is kept unless the cloud took the credentials. */
class CloudSignInTest {
  private val server = MockWebServer()
  private var stored: CloudCredentials? = null
  private val store =
    object : CredentialStore {
      override fun read() = stored

      override fun write(credentials: CloudCredentials?) {
        stored = credentials
      }
    }

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private val base
    get() = server.url("").toString().trimEnd('/')

  private fun clients(): CloudClients {
    val http = OkHttpClient()
    return CloudClients(
      http,
      sts = Sts(http) { base },
      stsEndpoint = { base },
      sso = AwsSso(http, { "$base/oidc" }, { "$base/portal" }),
      google = GoogleOAuth(http, "$base/auth", "$base/token"),
      entra = EntraId(http) { base },
      digitalOcean = DigitalOceanApi(http, base),
      rancherBase = { base },
    )
  }

  private fun signIn(plugin: CloudPlugin): Pair<CloudSignIn, CloudSession> {
    val clients = clients()
    val minter = CloudMinter(plugin, clients)
    val session = CloudSession(plugin, minter, store)
    return CloudSignIn(session, minter, clients, "lookout-test:/back") to session
  }

  private val arn = "<GetCallerIdentityResponse><GetCallerIdentityResult><Arn>arn:aws:iam::111122223333:user/ada</Arn></GetCallerIdentityResult></GetCallerIdentityResponse>"

  @Test
  fun awsKeysAreKeptOnceStsSaysWhoseTheyAre() = runTest {
    server.enqueue(MockResponse(body = arn))
    val (signIn, session) = signIn(CloudPlugin.Eks("my-cluster", "us-west-2"))
    val states = signIn.run(CloudInput.AwsKeys("AKIDEXAMPLE", "secret", null, null, "us-west-2")).toList()
    assertEquals(listOf(SignInState.Starting, SignInState.Done("arn:aws:iam::111122223333:user/ada")), states)
    assertEquals(CloudCredentials.AwsKeys("AKIDEXAMPLE", "secret", region = "us-west-2", who = "arn:aws:iam::111122223333:user/ada"), stored)
    assertTrue(session.status.value is OidcStatus.SignedIn)
    assertTrue(session.token(null).startsWith("k8s-aws-v1."))
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aCodeOfMfaLeavesTheSessionNotTheKey() = runTest {
    fun temporary(call: String, id: String) =
      "<${call}Response><${call}Result><Credentials><AccessKeyId>$id</AccessKeyId><SecretAccessKey>s</SecretAccessKey><SessionToken>st</SessionToken><Expiration>2030-01-01T00:00:00Z</Expiration></Credentials></${call}Result></${call}Response>"
    val role = "arn:aws:iam::111122223333:role/viewer"
    server.enqueue(MockResponse(body = temporary("GetSessionToken", "ASIASESSION")))
    server.enqueue(MockResponse(body = temporary("AssumeRole", "ASIAROLE")))
    server.enqueue(MockResponse(body = arn))
    val input = CloudInput.AwsKeys("AKIDEXAMPLE", "secret", null, role, "us-west-2", externalId = "abc", mfa = CloudInput.Mfa("arn:aws:iam::111122223333:mfa/ada", "123456"))
    assertFalse("123456" in input.toString() || "123456" in input.mfa.toString())
    assertTrue(signIn(CloudPlugin.Eks("my-cluster", "us-west-2")).first.run(input).toList().last() is SignInState.Done)
    assertEquals(CloudCredentials.AwsKeys("ASIASESSION", "s", "st", role, "us-west-2", who = "arn:aws:iam::111122223333:user/ada", externalId = "abc", expiresAt = 1893456000, mfa = MfaUser("AKIDEXAMPLE", "arn:aws:iam::111122223333:mfa/ada")), stored)
    assertTrue(server.takeRequest().headers["authorization"]!!.contains("Credential=AKIDEXAMPLE/"))
    val assumed = server.takeRequest()
    assertTrue(assumed.headers["authorization"]!!.contains("Credential=ASIASESSION/"))
    assertTrue(assumed.body!!.utf8().endsWith("&ExternalId=abc"))
  }

  @Test
  fun aSessionAlreadyOpenedServesWithoutACode() = runTest {
    val user = MfaUser("AKIDEXAMPLE", "arn:aws:iam::111122223333:mfa/ada")
    val other = CloudCredentials.AwsKeys("ASIASESSION", "s", "st", "arn:aws:iam::111122223333:role/other", "eu-west-3", who = "ada", expiresAt = 1893456000, mfa = user)
    val input = CloudInput.AwsKeys("AKIDEXAMPLE", "secret", null, null, "us-west-2", mfa = CloudInput.Mfa(user.serial, null))
    val clients = clients()
    val plugin = CloudPlugin.Eks("my-cluster", "us-west-2")
    val minter = CloudMinter(plugin, clients)
    fun signIn(opened: CloudCredentials.AwsKeys?) = CloudSignIn(CloudSession(plugin, minter, store), minter, clients, "lookout-test:/back", opened = { asked -> opened.takeIf { asked == user } })
    // It ended since the sheet offered it: nothing is asked, nothing is kept.
    assertEquals("The session of that MFA code is over, or about to be. Enter a new code.", (signIn(null).run(input).toList().last() as SignInState.Failed).message.en())
    assertNull(stored)
    assertEquals(0, server.requestCount)
    // The session of the other cluster, with the role and the region of this one.
    server.enqueue(MockResponse(body = arn))
    assertTrue(signIn(other).run(input).toList().last() is SignInState.Done)
    assertEquals(CloudCredentials.AwsKeys("ASIASESSION", "s", "st", null, "us-west-2", who = "arn:aws:iam::111122223333:user/ada", expiresAt = 1893456000, mfa = user), stored)
  }

  @Test
  fun refusedAwsKeysAreNotKept() = runTest {
    server.enqueue(MockResponse(code = 403, body = "<ErrorResponse><Error><Code>SignatureDoesNotMatch</Code><Message>The request signature we calculated does not match</Message></Error></ErrorResponse>"))
    val states = signIn(CloudPlugin.Eks("c", "us-east-1")).first.run(CloudInput.AwsKeys("AKIDEXAMPLE", "wrong", null, null, "us-east-1")).toList()
    assertEquals(
      "The AWS identity check was refused: SignatureDoesNotMatch: The request signature we calculated does not match",
      (states.last() as SignInState.Failed).message.en(),
    )
    assertNull(stored)
  }

  @Test
  fun whatCannotBeSentIsToldAndNotSent() = runTest {
    // The curly quote a keyboard or a page put around a token: a header does not take it.
    val token = signIn(CloudPlugin.DigitalOcean("c1")).first.run(CloudInput.DigitalOcean("dop_v1_abc’")).toList().last() as SignInState.Failed
    assertEquals("A value holds a character it cannot have, such as a line break or a typographic quote. Enter it again.", token.message.en())
    assertNull(stored)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun identityCenterShowsTheCodeThenKeepsTheRole() = runTest {
    server.enqueue(MockResponse(body = """{"clientId":"cid","clientSecret":"cs","clientSecretExpiresAt":1900000000}"""))
    server.enqueue(MockResponse(body = """{"deviceCode":"dc","userCode":"ABCD-EFGH","verificationUri":"https://device.sso.eu-west-1.amazonaws.com/","verificationUriComplete":"https://device.sso.eu-west-1.amazonaws.com/?user_code=ABCD-EFGH","expiresIn":600,"interval":1}"""))
    server.enqueue(MockResponse(code = 400, body = """{"error":"authorization_pending"}"""))
    server.enqueue(MockResponse(body = """{"accessToken":"at","expiresIn":28800,"refreshToken":"rt"}"""))
    server.enqueue(MockResponse(body = """{"roleCredentials":{"accessKeyId":"ASIASSO","secretAccessKey":"s","sessionToken":"st","expiration":1900000000000}}"""))
    server.enqueue(MockResponse(body = arn.replace("user/ada", "assumed-role/ReadOnly/ada")))
    val (signIn, _) = signIn(CloudPlugin.Eks("my-cluster", "us-west-2"))
    val states = signIn.run(CloudInput.AwsSso("https://example.awsapps.com/start", "eu-west-1", "111122223333", "ReadOnly", "us-west-2")).toList()
    val device = states[1] as SignInState.Device
    assertEquals("ABCD-EFGH", device.userCode)
    assertEquals("https://device.sso.eu-west-1.amazonaws.com/?user_code=ABCD-EFGH", device.openUri)
    assertEquals(SignInState.Done("arn:aws:iam::111122223333:assumed-role/ReadOnly/ada"), states.last())
    val kept = stored as CloudCredentials.AwsSso
    assertEquals("rt", kept.refreshToken)
    assertEquals("ReadOnly", kept.roleName)
  }

  @Test
  fun entraDeviceCodeKeepsTheRefreshTokenAndNamesThePerson() = runTest {
    server.enqueue(MockResponse(body = """{"user_code":"F5QZ8JKLM","device_code":"dc","verification_uri":"https://microsoft.com/devicelogin","expires_in":900,"interval":1}"""))
    server.enqueue(MockResponse(code = 400, body = """{"error":"authorization_pending"}"""))
    server.enqueue(MockResponse(body = """{"access_token":"at","refresh_token":"rt","expires_in":3600,"id_token":"${jwt("""{"preferred_username":"ada@contoso.com"}""")}"}"""))
    val (signIn, session) = signIn(CloudPlugin.Aks("srv", null, null, AzureCloud.PUBLIC, "devicecode"))
    val states = signIn.run(CloudInput.AzureUser("organizations", "80faf920-1908-4b52-b5ef-a8e7bedfc67a")).toList()
    assertEquals(SignInState.Done("ada@contoso.com"), states.last())
    assertEquals(CloudCredentials.AzureUser("organizations", "80faf920-1908-4b52-b5ef-a8e7bedfc67a", "rt", "ada@contoso.com"), stored)
    assertEquals("at", session.token(null))
  }

  @Test
  fun googleSignsInInTheBrowserAndKeepsTheRefreshToken() = runBlocking<Unit> {
    val states = mutableListOf<SignInState>()
    val (signIn, session) = signIn(CloudPlugin.Gke("p", "l", "c"))
    signIn.run(CloudInput.Google("123.apps.googleusercontent.com", "csecret")).collect { state ->
      states += state
      if (state is SignInState.Browser) {
        val query = state.url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        server.enqueue(MockResponse(body = """{"access_token":"ya29","expires_in":3599,"refresh_token":"1//0g","id_token":"${jwt("""{"email":"ada@example.com","nonce":"${query["nonce"]}"}""")}"}"""))
        launch(Dispatchers.IO) {
          val client = OkHttpClient.Builder().followRedirects(false).build()
          client.newCall(Request.Builder().url("${query["redirect_uri"]}/?code=4/0Ab&state=${query["state"]}").build()).execute().use { assertEquals(302, it.code) }
        }
      }
    }
    assertEquals(SignInState.Done("ada@example.com"), states.last())
    assertEquals(CloudCredentials.Google("123.apps.googleusercontent.com", "csecret", "1//0g", "ada@example.com"), stored)
    assertEquals("ya29", session.token(null))
  }

  @Test
  fun rancherAndDigitalOceanAreCheckedFirst() = runTest {
    server.enqueue(MockResponse(body = """{"data":[{"username":"ada"}]}"""))
    assertEquals(SignInState.Done("ada"), signIn(CloudPlugin.Rancher("rancher.example.com")).first.run(CloudInput.Rancher("token-a:b")).toList().last())
    assertEquals(CloudCredentials.Rancher("token-a:b", "ada"), stored)

    stored = null
    server.enqueue(MockResponse(code = 401, body = """{"id":"Unauthorized","message":"Unable to authenticate you"}"""))
    val failed = signIn(CloudPlugin.DigitalOcean("c1")).first.run(CloudInput.DigitalOcean("dop_v1_bad")).toList().last() as SignInState.Failed
    assertEquals("Getting the cluster credentials from DigitalOcean was refused: Unable to authenticate you", failed.message.en())
    assertNull(stored)
  }
}
