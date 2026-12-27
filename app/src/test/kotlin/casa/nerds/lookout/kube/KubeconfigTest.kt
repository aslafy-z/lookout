package casa.nerds.lookout.kube

import casa.nerds.lookout.cloud.AzureCloud
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.text.en
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KubeconfigTest {

  private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

  private val certPem = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"
  private val keyPem = "-----BEGIN EC PRIVATE KEY-----\nBBBB\n-----END EC PRIVATE KEY-----\n"

  private val text =
    """
    apiVersion: v1
    kind: Config
    current-context: admin@lab
    clusters:
    - name: lab
      cluster:
        server: https://10.0.0.1:6443/
        certificate-authority-data: ${b64(certPem)}
    - name: far
      cluster:
        server: https://10.0.0.1:6443
        tls-server-name: kubernetes.default.svc
        proxy-url: socks5://jo:hunter2@bastion.example.com:1080
    - name: lost
      cluster:
        server: https://10.0.0.1:6443
        proxy-url: bastion.example.com:1080
    users:
    - name: admin@lab
      user:
        client-certificate-data: ${b64(certPem)}
        client-key-data: ${b64(keyPem)}
    - name: eks
      user:
        exec:
          apiVersion: client.authentication.k8s.io/v1beta1
          command: aws
          args: [eks, get-token]
    - name: robot
      user:
        token: abc123
    - name: oidc
      user:
        exec:
          apiVersion: client.authentication.k8s.io/v1
          command: kubectl
          args:
          - oidc-login
          - get-token
          - --oidc-issuer-url=https://dex.example.com
          - --oidc-client-id=lookout
          - --oidc-extra-scope=email
          interactiveMode: IfAvailable
          env:
          - name: KUBELOGIN_DEBUG
            value: "0"
    - name: azure
      user:
        exec:
          command: kubelogin
          args: [get-token, --login, devicecode, --server-id, abc]
    contexts:
    - name: admin@lab
      context: {cluster: lab, user: admin@lab, namespace: media}
    - name: work
      context: {cluster: lab, user: eks}
    - name: robot
      context: {cluster: lab, user: robot}
    - name: people
      context: {cluster: lab, user: oidc}
    - name: aks
      context: {cluster: lab, user: azure}
    - name: far
      context: {cluster: far, user: robot}
    - name: lost
      context: {cluster: lost, user: robot}
    preferences: {}
    """
      .trimIndent()

  @Test
  fun resolvesClientCertificateContext() {
    val config = Kubeconfig.parse(text)
    assertEquals("admin@lab", config.currentContext)
    val ctx = config.resolve("admin@lab")
    assertEquals("https://10.0.0.1:6443", ctx.server)
    assertEquals("media", ctx.namespace)
    // An empty one names none, as kubectl takes it.
    assertNull(Kubeconfig.parse(text.replace("namespace: media", "namespace: ''")).resolve("admin@lab").namespace)
    assertEquals(certPem, ctx.caPem)
    val auth = ctx.auth as Auth.ClientCertificate
    assertEquals(keyPem, auth.keyPem)
  }

  @Test
  fun resolvesTokenContext() {
    assertEquals(Auth.Token("abc123"), Kubeconfig.parse(text).resolve("robot").auth)
  }

  @Test
  fun readsTheServerNameAndTheProxyOfACluster() {
    val ctx = Kubeconfig.parse(text).resolve("far")
    assertEquals("kubernetes.default.svc", ctx.tlsServerName)
    assertEquals(ProxyConfig(ProxyScheme.SOCKS5, "bastion.example.com", 1080, "jo", "hunter2"), ctx.proxy)
    assertTrue("hunter2" !in ctx.toString())
    val plain = Kubeconfig.parse(text).resolve("robot")
    assertEquals(null, plain.tlsServerName)
    assertEquals(null, plain.proxy)
  }

  @Test
  fun usesACredentialInTheFileBeforeThePluginBesideIt() {
    fun auth(user: String) =
      Kubeconfig.parse("""
        clusters: [{name: c, cluster: {server: "https://10.0.0.1:6443"}}]
        users: [{name: u, user: {$user}}]
        contexts: [{name: x, context: {cluster: c, user: u}}]
        """.trimIndent()).resolve("x").auth
    assertEquals(Auth.Token("abc123"), auth("token: abc123, exec: {command: tsh}"))
    assertTrue(auth("client-certificate-data: ${b64(certPem)}, client-key-data: ${b64(keyPem)}, exec: {command: tsh}") is Auth.ClientCertificate)
    assertTrue(runCatching { auth("token: '', exec: {command: tsh}") }.exceptionOrNull() is ExecPluginException)
    assertTrue(runCatching { auth("client-certificate-data: '', client-key-data: '', exec: {command: tsh}") }.exceptionOrNull() is ExecPluginException)
  }

  @Test
  fun readsTheAddressAsItIsWritten() {
    fun context(server: String) =
      Kubeconfig.parse("""
        clusters: [{name: c, cluster: {server: "$server"}}]
        users: [{name: u, user: {token: abc123}}]
        contexts: [{name: x, context: {cluster: c, user: u}}]
        """.trimIndent())
    fun server(written: String) = context(written).resolve("x").server
    assertEquals("https://10.0.0.1:6443", server("10.0.0.1:6443"))
    assertEquals("https://api.lab.example/k8s/clusters/c-1", server(" https://api.lab.example/k8s/clusters/c-1/ "))
    assertEquals("http://127.0.0.1:8001", server("http://127.0.0.1:8001"))
    assertEquals("https://10.0.0.1:6443", context("10.0.0.1:6443").servers["x"])
    assertEquals("the lab", context("the lab").servers["x"])
    fun refusal(written: String) = runCatching { server(written) }.exceptionOrNull()!!.en()
    assertEquals("Line 1: The server of cluster \"c\" is not an address: the lab. Add the address of its API server as server, such as https://10.0.0.1:6443.", refusal("the lab"))
    assertEquals("Line 1: Cluster \"c\" is reached over plain http://, where anyone on the way reads its credentials. Write the https:// address of its API server.", refusal("http://10.0.0.1:8080"))
  }

  @Test
  fun refusesAProxyUrlItCannotUse() {
    val error = runCatching { Kubeconfig.parse(text).resolve("lost") }.exceptionOrNull()
    assertTrue(error is KubeconfigException)
    assertEquals("Line 17: Cluster \"lost\" has a proxy-url Lookout cannot use: it takes http://, https:// or socks5:// and a host", error!!.en())
  }

  @Test
  fun explainsExecPlugins() {
    val error = runCatching { Kubeconfig.parse(text).resolve("work") }.exceptionOrNull()
    assertTrue(error is ExecPluginException)
    assertEquals("Line 27: User \"eks\" signs in with the exec plugin \"aws\", which this device cannot run. A token or a client certificate embedded in the kubeconfig works.", error!!.en())
  }

  @Test
  fun resolvesAKubeloginUserToItsIssuer() {
    val auth = Kubeconfig.parse(text).resolve("people").auth as Auth.Oidc
    assertEquals("https://dex.example.com", auth.config.issuer)
    assertEquals("lookout", auth.config.clientId)
    assertEquals(listOf("email"), auth.config.extraScopes)
  }

  @Test
  fun resolvesAzureKubeloginToItsCloud() {
    val auth = Kubeconfig.parse(text).resolve("aks").auth as Auth.Cloud
    assertEquals(CloudPlugin.Aks("abc", null, null, AzureCloud.PUBLIC, "devicecode"), auth.plugin)
  }

  @Test
  fun explainsAKubeloginItCannotSignInFrom() {
    val config =
      Kubeconfig.parse(
        """
        clusters: [{name: c, cluster: {server: "https://k"}}]
        users: [{name: half, user: {exec: {command: kubelogin, args: [get-token, --oidc-client-id=x]}}}]
        contexts: [{name: x, context: {cluster: c, user: half}}]
        """.trimIndent()
      )
    val error = runCatching { config.resolve("x") }.exceptionOrNull()
    assertTrue(error is KubeconfigException)
    assertTrue(error!!.en().contains("User \"half\" runs kubelogin without --oidc-issuer-url"))
  }

  @Test
  fun keepsTheContextsAskedForAndNoCredentialOfTheOthers() {
    val text =
      """
      apiVersion: v1
      kind: Config
      current-context: home
      clusters:
      - name: home
        cluster: {server: "https://192.0.2.10:6443", insecure-skip-tls-verify: true}
      - name: work
        cluster: {server: "https://k8s.example.com"}
      users:
      - name: me
        user:
          token: "0123"
          as: "true"
      - name: them
        user: {token: their-token}
      contexts:
      - name: home
        context: {cluster: home, user: me, namespace: null}
      - name: work
        context: {cluster: work, user: them}
      """.trimIndent()
    val kept = Kubeconfig.keeping(text, setOf("home"))
    assertFalse(kept.contains("their-token"))
    assertFalse(kept.contains("k8s.example.com"))
    val config = Kubeconfig.parse(kept)
    assertEquals(listOf("home"), config.contexts.map { it.name })
    assertEquals(Kubeconfig.parse(text).resolve("home"), config.resolve("home"))
    // Nothing to leave out: the file as it came, so a problem names the lines its owner sees.
    assertEquals(text, Kubeconfig.keeping(text, setOf("home", "work")))
  }

  @Test
  fun keepsACertificateLongerThanAYamlKey() {
    val ca = Base64.getEncoder().encodeToString(("-----BEGIN CERTIFICATE-----\n" + "A".repeat(4000) + "\n-----END CERTIFICATE-----\n").toByteArray())
    val text =
      """
      clusters: [{name: c, cluster: {server: "https://k", certificate-authority-data: $ca}}]
      users: [{name: u, user: {token: t}}]
      contexts: [{name: x, context: {cluster: c, user: u}}, {name: y, context: {cluster: c, user: u}}]
      """.trimIndent()
    assertEquals(Kubeconfig.parse(text).resolve("x"), Kubeconfig.parse(Kubeconfig.keeping(text, setOf("x"))).resolve("x"))
  }

  @Test
  fun rejectsGarbage() {
    val error = runCatching { Kubeconfig.parse("clusters: [this is: not, valid") }.exceptionOrNull()
    assertTrue(error is KubeconfigException)
  }

  @Test
  fun redactsSecretsInToString() {
    assertEquals("Token(<redacted>)", Auth.Token("abc123").toString())
  }

  @Test
  fun theNamespacesOfTheOtherContextsOfAPersonAreKnown() {
    val config =
      Kubeconfig.parse(
        """
        apiVersion: v1
        kind: Config
        clusters:
        - {name: lab, cluster: {server: "https://10.0.0.1:6443/"}}
        - {name: lab-too, cluster: {server: "https://10.0.0.1:6443"}}
        - {name: other, cluster: {server: "https://10.0.0.2:6443"}}
        users:
        - {name: jo, user: {token: a}}
        - {name: ci, user: {token: b}}
        contexts:
        - {name: shop, context: {cluster: lab, user: jo, namespace: shop}}
        - {name: billing, context: {cluster: lab-too, user: jo, namespace: billing}}
        - {name: plain, context: {cluster: lab, user: jo}}
        - {name: deploys, context: {cluster: lab, user: ci, namespace: deploys}}
        - {name: far, context: {cluster: other, user: jo, namespace: far}}
        """
          .trimIndent()
      )
    assertEquals(listOf("billing"), config.namespacesBeside("shop"))
    assertEquals(listOf("shop", "billing"), config.namespacesBeside("plain"))
    assertEquals(emptyList<String>(), config.namespacesBeside("deploys"))
  }
}
