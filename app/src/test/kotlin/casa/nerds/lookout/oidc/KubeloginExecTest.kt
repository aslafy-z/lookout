package casa.nerds.lookout.oidc

import casa.nerds.lookout.text.en
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KubeloginExecTest {

  private fun config(command: String, vararg args: String) = (KubeloginExec.parse(command, args.toList()) as ExecUser.Oidc).config

  @Test
  fun readsTheFlagsOfTheKubectlPlugin() {
    val c =
      config(
        "kubectl",
        "oidc-login",
        "get-token",
        "--oidc-issuer-url=https://dex.example.com/",
        "--oidc-client-id=lookout",
        "--oidc-client-secret=s3cret",
        "--oidc-extra-scope=email",
        "--oidc-extra-scope=offline_access,groups",
      )
    assertEquals("https://dex.example.com", c.issuer)
    assertEquals("lookout", c.clientId)
    assertEquals("s3cret", c.clientSecret)
    assertEquals(listOf("email", "offline_access", "groups"), c.extraScopes)
    assertEquals(listOf("openid", "email", "offline_access", "groups"), c.scopes)
    assertEquals(GrantChoice.AUTO, c.grant)
    assertEquals(listOf(8000, 18000), c.redirectPorts)
  }

  @Test
  fun readsFlagsWithTheirValueInTheNextArgument() {
    val c = config("kubelogin", "get-token", "--oidc-issuer-url", "https://id.example.com", "--oidc-client-id", "cli", "--insecure-skip-tls-verify", "--grant-type", "authcode")
    assertEquals("https://id.example.com", c.issuer)
    assertEquals("cli", c.clientId)
    assertEquals(null, c.clientSecret)
    assertTrue(c.insecureSkipTlsVerify)
    assertEquals(GrantChoice.AUTHCODE, c.grant)
  }

  @Test
  fun knowsThePluginUnderItsThreeNamesAndWithAPath() {
    val flags = arrayOf("--oidc-issuer-url=https://id.example.com", "--oidc-client-id=cli")
    assertEquals("cli", config("/usr/local/bin/kubectl", "oidc-login", "get-token", *flags).clientId)
    assertEquals("cli", config("kubectl-oidc_login", "get-token", *flags).clientId)
    assertEquals("cli", config("C:\\tools\\kubelogin.exe", "get-token", *flags).clientId)
  }

  @Test
  fun leavesOtherPluginsAlone() {
    assertEquals(ExecUser.Other, KubeloginExec.parse("aws", listOf("eks", "get-token")))
    assertEquals(ExecUser.Other, KubeloginExec.parse("kubectl", listOf("get", "pods")))
    assertEquals(ExecUser.Other, KubeloginExec.parse("kubelogin", listOf("setup")))
    assertEquals(ExecUser.Other, KubeloginExec.parse("gke-gcloud-auth-plugin", emptyList()))
  }

  @Test
  fun saysWhatIsMissing() {
    fun reason(vararg args: String) = (KubeloginExec.parse("kubelogin", listOf("get-token") + args) as ExecUser.Unusable).reason.en()
    // Azure's kubelogin: same command, other flags.
    assertTrue("issuer" in reason("--login", "devicecode", "--server-id", "x"))
    assertTrue("client-id" in reason("--oidc-issuer-url=https://id.example.com"))
    assertTrue("https" in reason("--oidc-issuer-url=http://id.example.com", "--oidc-client-id=cli"))
    assertTrue("certificate-authority-data" in reason("--oidc-issuer-url=https://id.example.com", "--oidc-client-id=cli", "--certificate-authority=/etc/ca.pem"))
    assertTrue("PEM" in reason("--oidc-issuer-url=https://id.example.com", "--oidc-client-id=cli", "--certificate-authority-data=%%%"))
  }

  @Test
  fun readsTheIssuerCaAndTheListenPorts() {
    val pem = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"
    val c =
      config(
        "kubelogin",
        "get-token",
        "--oidc-issuer-url=https://id.example.com",
        "--oidc-client-id=cli",
        "--certificate-authority-data=" + Base64.getEncoder().encodeToString(pem.toByteArray()),
        "--listen-address=127.0.0.1:12345",
        "--listen-address=localhost:23456",
      )
    assertEquals(pem, c.caPem)
    assertEquals(listOf(12345, 23456), c.redirectPorts)
    assertFalse(c.insecureSkipTlsVerify)
  }

  @Test
  fun neverPrintsTheSecret() {
    val c = config("kubelogin", "get-token", "--oidc-issuer-url=https://id.example.com", "--oidc-client-id=cli", "--oidc-client-secret=s3cret")
    assertFalse("s3cret" in c.toString())
  }
}
