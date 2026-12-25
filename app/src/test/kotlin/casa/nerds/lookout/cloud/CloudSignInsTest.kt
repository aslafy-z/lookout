package casa.nerds.lookout.cloud

import kotlinx.coroutines.test.TestScope
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CloudSignInsTest {
  private val ada = MfaUser("AKIDEXAMPLE", "arn:aws:iam::111122223333:mfa/ada")

  private fun session(id: String, expiresAt: Long?, mfa: MfaUser? = ada) = CloudCredentials.AwsKeys(id, "s", "st", region = "us-west-2", expiresAt = expiresAt, mfa = mfa)

  @Test
  fun theSessionOfAnMfaCodeWithTheMostTimeLeftServesTheOtherClusters() {
    val stored =
      mapOf(
        "key" to session("AKIDEXAMPLE", null, mfa = null),
        "short" to session("ASIASHORT", 10_000),
        "long" to session("ASIALONG", 20_000),
        "someone" to session("ASIASOMEONE", 90_000, ada.copy(serial = "arn:aws:iam::111122223333:mfa/grace")),
      )
    val store = { cluster: String ->
      object : CredentialStore {
        override fun read() = stored[cluster]

        override fun write(credentials: CloudCredentials?) = Unit
      }
    }
    val signIns = CloudSignIns(TestScope(), store, CloudClients(OkHttpClient()), "lookout-test:/back") {}
    assertNull("nothing was read", signIns.opened(ada, "key", 0))
    stored.keys.forEach { val _ = signIns.session(it, CloudPlugin.Eks(it, "us-west-2")) }
    assertEquals("long" to stored["long"], signIns.opened(ada, "key", 0))
    // Its own session is what a cluster that asks again was refused with.
    assertEquals("short", signIns.opened(ada, "long", 0)?.first)
    // Half an hour before its end, a session is not offered any more.
    assertNull(signIns.opened(ada, "key", 20_000 - CloudSignIns.SPARE))
    signIns.forget(listOf("long"))
    assertEquals("short", signIns.opened(ada, "key", 0)?.first)
    assertFalse("AKIDEXAMPLE" in ada.toString())
  }
}
