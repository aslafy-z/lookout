package casa.nerds.lookout.cloud

import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.oidc.SignInRequired
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.en
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CloudSessionTest {
  private var clock = 10_000L
  private var stored: CloudCredentials? = CloudCredentials.DigitalOcean("api", "sammy@example.com")
  private val store =
    object : CredentialStore {
      override fun read() = stored

      override fun write(credentials: CloudCredentials?) {
        stored = credentials
      }
    }

  /** What the next mint does; counts the mints. */
  private var next: (CloudCredentials) -> Mint = { Mint(MintedToken("t${mints}", clock + 900)) }
  private var mints = 0
  private var forgotten = 0
  private val minter =
    object : Minter {
      override fun mint(credentials: CloudCredentials, now: Long) = next(credentials).also { mints++ }

      override fun forget() {
        forgotten++
      }
    }

  private fun session(plugin: CloudPlugin = CloudPlugin.DigitalOcean("c1")) = CloudSession(plugin, minter, store) { clock }

  @Test
  fun makesATokenOnceAndAgainAMinuteBeforeItExpires() {
    val session = session()
    assertEquals("t0", session.token(null))
    clock += 839
    assertEquals("t0", session.token(null))
    // 14 minutes in, a 15-minute token is made again: an EKS token is never sent in its last minute.
    clock += 1
    assertEquals("t1", session.token(null))
    assertEquals(2, mints)
    assertEquals(OidcStatus.SignedIn("sammy@example.com", clock + 900, renews = true), session.status.value)
  }

  @Test
  fun credentialsAlreadyReadAreToldWhileTheCloudIsAsked() {
    val asked = CompletableFuture<Unit>()
    val answer = CompletableFuture<Unit>()
    val session = session()
    session.load()
    next = {
      asked.complete(Unit)
      answer.get(10, TimeUnit.SECONDS)
      Mint(MintedToken("t0", null))
    }
    val token = CompletableFuture.supplyAsync { session.token(null) }
    asked.get(10, TimeUnit.SECONDS)
    CompletableFuture.runAsync { session.load() }.get(5, TimeUnit.SECONDS)
    assertEquals(stored, session.method)
    answer.complete(Unit)
    assertEquals("t0", token.get(10, TimeUnit.SECONDS))
  }

  @Test
  fun aTokenWithoutExpiryIsKeptUntilRefused() {
    next = { Mint(MintedToken("key-$mints", null)) }
    val session = session()
    assertEquals("key-0", session.token(null))
    clock += 1_000_000
    assertEquals("key-0", session.token(null))
    assertEquals(1, mints)
  }

  @Test
  fun aRefusedTokenIsMadeAgainOnceNotInALoop() {
    val session = session()
    assertEquals("t0", session.token(null))
    // Refused right after it was made: the 401 stands.
    assertEquals("t0", session.token("t0"))
    clock += 120
    assertEquals("t1", session.token("t0"))
    assertEquals(2, mints)
  }

  @Test
  fun theSameTokenAgainForARefusedOneLapses() {
    next = { Mint(MintedToken("rancher-key", null)) }
    val session = session(CloudPlugin.Rancher("rancher.example.com"))
    stored = CloudCredentials.Rancher("rancher-key", "ada")
    assertEquals("rancher-key", session.token(null))
    clock += 120
    assertThrows(SignInRequired::class.java) { session.token("rancher-key") }
    assertEquals(OidcStatus.Lapsed("ada"), session.status.value)
    assertThrows(SignInRequired::class.java) { session.token(null) }
  }

  @Test
  fun aSignInThatEndedIsNotSaidToBeRefused() {
    next = { throw CredentialsRefused(casa.nerds.lookout.text.raw("over"), ended = true) }
    val session = session()
    repeat(2) { assertEquals(OidcSession.LAPSED.en(), assertThrows(SignInRequired::class.java) { session.token(null) }.en()) }
    assertEquals(OidcStatus.Lapsed("sammy@example.com", ended = true), session.status.value)
  }

  @Test
  fun refusedCredentialsLapseAndStayStoredUntilSignedOut() {
    next = { throw CredentialsRefused(casa.nerds.lookout.text.raw("invalid_grant")) }
    val session = session()
    assertThrows(SignInRequired::class.java) { session.token(null) }
    assertEquals(OidcStatus.Lapsed("sammy@example.com"), session.status.value)
    assertEquals(CloudCredentials.DigitalOcean("api", "sammy@example.com"), stored)
    session.signOut()
    assertNull(stored)
    assertEquals(1, forgotten)
    assertEquals(OidcStatus.SignedOut, session.status.value)
    assertThrows(SignInRequired::class.java) { session.token(null) }
  }

  @Test
  fun anUnreachableCloudKeepsAValidTokenAndSaysWhyOtherwise() {
    val session = session()
    assertEquals("t0", session.token(null))
    next = { throw IOException("timeout") }
    clock += 850
    // Inside the margin, not yet expired: the old token is still worth sending.
    assertEquals("t0", session.token(null))
    clock += 100
    val e = assertThrows(TxtIOException::class.java) { session.token(null) }
    assertEquals(false, e is SignInRequired)
  }

  @Test
  fun renewedCredentialsReplaceTheStoredOnes() {
    stored = CloudCredentials.AzureUser("t", "c", "rt1", "ada@example.com")
    next = { (it as CloudCredentials.AzureUser).let { old -> Mint(MintedToken("at", clock + 3600), old.copy(refreshToken = "rt2")) } }
    session(CloudPlugin.Aks("srv", null, null, AzureCloud.PUBLIC, "devicecode")).token(null)
    assertEquals(CloudCredentials.AzureUser("t", "c", "rt2", "ada@example.com"), stored)
  }

  @Test
  fun aRenewalOnItsWayStoresNothingOfAClusterThatWasRemoved() {
    stored = CloudCredentials.AzureUser("t", "c", "rt1", "ada@example.com")
    val session = session(CloudPlugin.Aks("srv", null, null, AzureCloud.PUBLIC, "devicecode"))
    next = {
      session.remove()
      stored = null
      Mint(MintedToken("at", clock + 3600), (it as CloudCredentials.AzureUser).copy(refreshToken = "rt2"))
    }
    session.token(null)
    assertNull(stored)
  }

  @Test
  fun thePageReadsWhatIsSignedInWhileATokenIsMade() {
    val session = session()
    var seen: CloudCredentials? = null
    next = {
      seen = CompletableFuture.supplyAsync { session.method }.get(5, TimeUnit.SECONDS)
      Mint(MintedToken("t", clock + 900))
    }
    session.token(null)
    assertEquals(CloudCredentials.DigitalOcean("api", "sammy@example.com"), seen)
  }

  @Test
  fun credentialsOfAnotherCloudAreIgnored() {
    stored = CloudCredentials.Rancher("key")
    val session = session()
    session.load()
    assertEquals(OidcStatus.SignedOut, session.status.value)
  }

  @Test
  fun aSignInKeepsItsCheckedToken() {
    stored = null
    val session = session()
    session.signedIn(CloudCredentials.DigitalOcean("api2", "b@example.com"), MintedToken("checked", clock + 600))
    assertEquals("checked", session.token(null))
    assertEquals(0, mints)
    assertEquals(CloudCredentials.DigitalOcean("api2", "b@example.com"), stored)
  }

  @Test
  fun neverPrintsASecret() {
    val all =
      listOf(
        CloudCredentials.AwsKeys("AKIDSECRETID", "SECRETKEY", "SESSIONTOKEN", "arn:aws:iam::1:role/r", "us-east-1"),
        CloudCredentials.AwsSso("https://x.awsapps.com/start", "eu-west-1", "1", "r", "eu-west-1", "CLIENTID", "CLIENTSECRET", 0, "ACCESSTOKEN", 0, "REFRESHTOKEN"),
        CloudCredentials.Google("CLIENTID", "CLIENTSECRET", "REFRESHTOKEN"),
        CloudCredentials.AzureUser("t", "c", "REFRESHTOKEN"),
        CloudCredentials.AzureServicePrincipal("t", "c", "CLIENTSECRET"),
        CloudCredentials.DigitalOcean("APITOKEN"),
        CloudCredentials.Rancher("APIKEY"),
      ).map { it.toString() } +
        listOf(MintedToken("TOKEN", 1).toString(), CloudInput.AwsKeys("AKIDSECRETID", "SECRETKEY", null, null, "r").toString(), CloudInput.Rancher("APIKEY").toString())
    for (text in all) for (secret in listOf("SECRET", "TOKEN", "APIKEY", "AKID")) assertEquals("$text shows $secret", false, secret in text)
  }
}
