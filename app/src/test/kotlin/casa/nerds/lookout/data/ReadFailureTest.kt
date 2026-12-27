package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.CloudSession
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.KubeTls
import casa.nerds.lookout.kube.RancherRoute
import casa.nerds.lookout.kube.ResolvedContext
import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.SignInRequired
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Failed reads put in their kinds. Where it can, a test makes the failure the way the app meets
 * it: OkHttp's own exception from a real call through [KubeTls.client] to a local server. The
 * shapes only Android's TLS stack (BoringSSL) gives are written as it words them.
 */
class ReadFailureTest {
  private val server = MockWebServer()

  @After fun stop() = server.close()

  private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("cluster-ca").build()

  private fun serve(certificate: HeldCertificate, clientCa: HeldCertificate? = null) {
    val handshake = HandshakeCertificates.Builder().heldCertificate(certificate).apply { clientCa?.let { addTrustedCertificate(it.certificate) } }.build()
    server.useHttps(handshake.sslSocketFactory())
    if (clientCa != null) server.requireClientAuth()
    server.start()
  }

  private fun context(auth: Auth = Auth.Token("t")) = ResolvedContext("lab", "https://127.0.0.1:${server.port}", caPem = ca.certificatePem(), insecureSkipTlsVerify = false, namespace = null, auth = auth, rancher = null)

  /** What a read through the app's client to [server] throws. */
  private fun failureOf(context: ResolvedContext): Throwable = runCatching { KubeTls.client(context).newCall(Request.Builder().url(context.server + "/api/v1/nodes").build()).execute().close() }.exceptionOrNull()!!

  private fun kind(e: Throwable, online: Boolean = true, signIn: Boolean = false, certificateEnded: Boolean = false) = ReadFailure.of(e, online, signIn, certificateEnded).kind

  @Test
  fun aVpnThatIsOffIsToldWhereItMayBeTheCause() {
    val timeout = SocketTimeoutException("failed to connect to /10.0.0.1 (port 6443) from /192.0.2.7 (port 41000) after 10000ms")
    val off = ReadFailure.of(timeout, onVpn = false)
    assertEquals(txt(R.string.read_no_answer_no_vpn), off.sentence)
    assertEquals(listOf(Fix.RETRY, Fix.VPN_SETTINGS), off.toNotice().fixes)
    // A name the DNS of the VPN alone knows.
    val name = ReadFailure.of(UnknownHostException("k8s.lab.internal"), onVpn = false)
    assertEquals(listOf(Fix.RETRY, Fix.VPN_SETTINGS, Fix.CLUSTER_SETTINGS), name.toNotice().fixes)
    // On a VPN, not known, offline, or a public server: nothing says a VPN is missing.
    for (f in listOf(
      ReadFailure.of(timeout, onVpn = true),
      ReadFailure.of(timeout),
      ReadFailure.of(timeout, online = false, onVpn = false),
      ReadFailure.of(SocketTimeoutException("failed to connect to /192.0.2.1 (port 6443) after 10000ms"), onVpn = false, server = "https://k8s.example.com:6443"),
      ReadFailure.of(KubeApiException(401, "Unauthorized"), onVpn = false, server = "https://10.0.0.1:6443"),
      ReadFailure.of(GrpcException(14, "connection error: desc = \"transport: Error while dialing: dial tcp 10.5.0.3:50000: i/o timeout\""), onVpn = false, server = "https://10.0.0.1:6443"),
    )) {
      assertEquals(f.kind.sentence, (f.sentence as Txt.Res).id)
      assertEquals(false, Fix.VPN_SETTINGS in f.toNotice().fixes)
    }
  }

  @Test
  fun nothingAtTheDeviceItselfIsTheAddressToChange() {
    val refused = ConnectException("Failed to connect to /127.0.0.1:6443")
    val f = ReadFailure.of(refused, onVpn = false, server = "https://127.0.0.1:6443", here = true)
    assertEquals(txt(R.string.read_here, "127.0.0.1"), f.sentence)
    assertEquals(listOf(Fix.RETRY, Fix.CLUSTER_SETTINGS), f.toNotice().fixes)
    assertEquals(txt(R.string.read_here, "kubernetes.docker.internal"), ReadFailure.of(UnknownHostException("kubernetes.docker.internal"), server = "https://kubernetes.docker.internal:6443", here = true).sentence)
    // The issuer of its sign-in is another server.
    assertEquals(txt(R.string.read_no_name), ReadFailure.of(UnknownHostException("sso.example.com"), server = "https://127.0.0.1:6443", here = true).sentence)
    // A tunnel that answers has another trouble.
    assertEquals(txt(R.string.read_credentials), ReadFailure.of(KubeApiException(401, "Unauthorized"), server = "https://127.0.0.1:6443", here = true).sentence)
  }

  @Test
  fun aNameThatDoesNotResolveIsTheVpnOrTheDns() {
    val http = OkHttpClient.Builder().dns(Dns { host -> throw UnknownHostException("Unable to resolve host \"$host\": No address associated with hostname") }).build()
    val e = runCatching { http.newCall(Request.Builder().url("https://k8s.lab.internal:6443/version").build()).execute() }.exceptionOrNull()!!
    assertEquals(FailureKind.NO_NAME, kind(e))
    assertEquals("The server's name does not resolve: check the VPN, or the DNS of this network.", ReadFailure.of(e).sentence.en())
    assertEquals("Unable to resolve host \"k8s.lab.internal\": No address associated with hostname", ReadFailure.of(e).said.en())
  }

  @Test
  fun withoutANetworkEveryFailureOfTheWayIsThePhoneOffline() {
    assertEquals(FailureKind.OFFLINE, kind(UnknownHostException("k8s.lab.internal"), online = false))
    assertEquals(FailureKind.OFFLINE, kind(ConnectException("Failed to connect to /10.0.0.1:6443"), online = false))
    assertEquals(FailureKind.OFFLINE, kind(SocketTimeoutException("timeout"), online = false))
    // A refusal is the server's, network or not.
    assertEquals(FailureKind.CREDENTIALS, kind(KubeApiException(401, "Unauthorized"), online = false))
  }

  @Test
  fun anUnusedPortRefuses() {
    val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
    val e = runCatching { OkHttpClient().newCall(Request.Builder().url("http://127.0.0.1:$port/version").build()).execute() }.exceptionOrNull()!!
    assertEquals(ConnectException::class.java, e::class.java)
    assertEquals(FailureKind.REFUSED, kind(e))
  }

  @Test
  fun androidsWordsForADialThatFailed() {
    // OkHttp wraps what the socket said.
    fun wrapped(cause: Throwable) = ConnectException("Failed to connect to /10.0.0.1:6443").apply { initCause(cause) }
    assertEquals(FailureKind.REFUSED, kind(wrapped(ConnectException("failed to connect to /10.0.0.1 (port 6443) from /10.0.2.16 (port 41234) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)"))))
    assertEquals(FailureKind.NO_ANSWER, kind(wrapped(ConnectException("failed to connect to /10.0.0.1 (port 6443): connect failed: ENETUNREACH (Network is unreachable)"))))
    assertEquals(FailureKind.NO_ANSWER, kind(wrapped(SocketTimeoutException("failed to connect to /10.0.0.1 (port 6443) from /10.0.2.16 (port 41234) after 10000ms"))))
    assertEquals(FailureKind.NO_ANSWER, kind(java.net.NoRouteToHostException("No route to host")))
  }

  @Test
  fun aServerThatDoesNotAnswerInTimeIsNoAnswer() {
    server.start()
    server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.Stall).build())
    val http = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
    val e = runCatching { http.newCall(Request.Builder().url(server.url("/version")).build()).execute() }.exceptionOrNull()!!
    assertEquals(SocketTimeoutException::class.java, e::class.java)
    assertEquals(FailureKind.NO_ANSWER, kind(e))
    assertEquals(FailureKind.NO_ANSWER, kind(InterruptedIOException("timeout")))
  }

  @Test
  fun aConnectionCutOnTheWayIsNoAnswer() {
    val cut =
      listOf(
        java.net.SocketException("Software caused connection abort"),
        java.net.SocketException("Connection reset"),
        IOException("unexpected end of stream on https://10.0.0.1:6443/...", java.io.EOFException("\\n not found: limit=0 content=")),
        IOException("stream was reset: CANCEL"),
        javax.net.ssl.SSLException("Read error: ssl=0x7b: I/O error during system call, Software caused connection abort"),
      )
    for (e in cut) assertEquals("$e", FailureKind.NO_ANSWER, kind(e))
    // A server that breaks the protocol is not the way failing.
    assertEquals(FailureKind.OTHER, kind(IOException("stream was reset: PROTOCOL_ERROR")))
  }

  @Test
  fun aCancelledCallIsNotATimeout() {
    assertEquals(FailureKind.OTHER, kind(IOException("Canceled")))
    assertEquals(FailureKind.OTHER, kind(InterruptedIOException("Canceled")))
  }

  @Test
  fun aDeadlineOfTheReadIsNoAnswer() = runTest {
    val e = runCatching { withTimeout(10) { awaitCancellation() } }.exceptionOrNull()!!
    assertEquals(FailureKind.NO_ANSWER, kind(e))
  }

  @Test
  fun aCertificateOfAnotherAuthorityIsNotTrusted() {
    val other = HeldCertificate.Builder().certificateAuthority(0).commonName("load-balancer-ca").build()
    serve(HeldCertificate.Builder().signedBy(other).addSubjectAlternativeName("127.0.0.1").build())
    val e = failureOf(context())
    assertEquals(SSLHandshakeException::class.java, e::class.java)
    assertEquals(FailureKind.UNTRUSTED, kind(e))
  }

  @Test
  fun aCertificateForAnotherNameSaysSo() {
    serve(HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName("k8s.lab.internal").build())
    val e = failureOf(context())
    assertEquals("javax.net.ssl.SSLPeerUnverifiedException", e::class.java.name)
    assertEquals(FailureKind.WRONG_NAME, kind(e))
    assertEquals("The server's certificate is for another name: use that name, or set tls-server-name in the kubeconfig.", ReadFailure.of(e).sentence.en())
  }

  @Test
  fun anExpiredServerCertificateIsTheServers() {
    val start = Instant.now().minus(Duration.ofDays(400))
    serve(HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName("127.0.0.1").validityInterval(start.toEpochMilli(), start.plus(Duration.ofDays(365)).toEpochMilli()).build())
    val e = failureOf(context())
    assertEquals(SSLHandshakeException::class.java, e::class.java)
    assertEquals(FailureKind.SERVER_EXPIRED, kind(e))
  }

  @Test
  fun aServerCertificateNotValidYetIsTheClockOfTheDevice() {
    val start = Instant.now().plus(Duration.ofDays(2))
    serve(HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName("127.0.0.1").validityInterval(start.toEpochMilli(), start.plus(Duration.ofDays(365)).toEpochMilli()).build())
    val e = failureOf(context())
    assertEquals(FailureKind.CLOCK_LATE, kind(e))
    assertEquals("The server's certificate is not valid yet by the clock of this device: check its date and time.", ReadFailure.of(e).sentence.en())
  }

  @Test
  fun androidsAlertsOnTheClientCertificateAreARefusal() {
    // BoringSSL's words for the alerts a Go server (kube-apiserver, apid) sends.
    val expired = SSLException("Read error: ssl=0x7b2c: Failure in SSL library, usually a protocol error\nerror:10000415:SSL routines:OPENSSL_internal:SSLV3_ALERT_CERTIFICATE_EXPIRED (external/boringssl/src/ssl/tls_record.cc:592 alert 45)")
    assertEquals(FailureKind.CLIENT_REFUSED, kind(expired))
    assertEquals(FailureKind.CERTIFICATE_ENDED, kind(expired, certificateEnded = true))
    assertEquals(FailureKind.CLIENT_REFUSED, kind(SSLHandshakeException("error:10000412:SSL routines:OPENSSL_internal:SSLV3_ALERT_BAD_CERTIFICATE")))
    assertEquals(FailureKind.TLS, kind(SSLHandshakeException("Connection closed by peer")))
  }

  @Test
  fun aTalosHandshakeIsNotTheKubeconfigsCertificate() {
    val expired = SSLException("error:10000415:SSL routines:OPENSSL_internal:SSLV3_ALERT_CERTIFICATE_EXPIRED")
    val talos = ReadFailure.of(expired, certificateEnded = true).onTalos()
    // The kubeconfig's certificate ended, but apid judged the talosconfig's.
    assertEquals(FailureKind.CLIENT_REFUSED, talos.kind)
    assertEquals(txt(R.string.read_client_refused).en(), talos.sentence.en())
    assertEquals(expired.message, talos.said.en())
    assertEquals(FailureKind.NO_ANSWER, ReadFailure.of(SocketTimeoutException("timeout")).onTalos().kind)
  }

  @Test
  fun anUnknownClientCertificateIsRefusedByTheServer() {
    val stranger = HeldCertificate.Builder().certificateAuthority(0).commonName("stranger-ca").build()
    val client = HeldCertificate.Builder().signedBy(stranger).commonName("admin").build()
    serve(HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName("127.0.0.1").build(), clientCa = ca)
    server.enqueue(MockResponse(body = "{}"))
    val e = failureOf(context(Auth.ClientCertificate(client.certificatePem(), client.privateKeyPkcs8Pem())))
    // The JDK names the alert in its message; TLS 1.3 may also tell it as the socket closing.
    val k = kind(e)
    assert(k == FailureKind.CLIENT_REFUSED || k == FailureKind.TLS || k == FailureKind.OTHER || k == FailureKind.NO_ANSWER) { "$k: $e" }
  }

  @Test
  fun aRancherEndpointKeepsItsOwnAdvice() {
    val other = HeldCertificate.Builder().certificateAuthority(0).commonName("load-balancer-ca").build()
    serve(HeldCertificate.Builder().signedBy(other).addSubjectAlternativeName("127.0.0.1").build())
    val e = failureOf(context().copy(rancher = RancherRoute.Direct("rancher.example.com", "c-m-abcd1234")))
    val failure = ReadFailure.of(e)
    assertEquals(FailureKind.UNTRUSTED, failure.kind)
    assert(failure.sentence.en().endsWith("Use the context through Rancher, or download the kubeconfig again once the endpoint's CA is set in Rancher.")) { failure.sentence.en() }
  }

  @Test
  fun httpCodesOfTheApiServer() {
    assertEquals(FailureKind.CREDENTIALS, kind(KubeApiException(401, "Unauthorized")))
    assertEquals("The cluster refused the credentials of the kubeconfig: import a new kubeconfig.", ReadFailure.of(KubeApiException(401, "Unauthorized")).sentence.en())
    assertEquals(FailureKind.SIGN_IN, kind(KubeApiException(401, "Unauthorized"), signIn = true))
    assertEquals(FailureKind.CERTIFICATE_ENDED, kind(KubeApiException(401, "Unauthorized"), certificateEnded = true))
    // Nobody signed in yet, or the sign-in ended: nothing was asked of the server, and the words of the session say which.
    for (words in listOf(OidcSession.NOT_SIGNED_IN, OidcSession.LAPSED, CloudSession.NOT_SIGNED_IN, CloudSession.LAPSED)) {
      val out = ReadFailure.of(IOException(SignInRequired(words)), signIn = true)
      assertEquals(FailureKind.SIGN_IN, out.kind)
      assertEquals(ReadFailure(FailureKind.SIGN_IN, words, words), ReadFailure.of(SignInRequired(words), online = false, signIn = true, onVpn = false))
    }
    assertEquals(FailureKind.FORBIDDEN, kind(KubeApiException(403, "nodes is forbidden: User \"jo\" cannot list resource \"nodes\" in API group \"\" at the cluster scope")))
    assertEquals(FailureKind.CREDENTIALS, kind(KubeApiException(403, "nodes is forbidden: User \"system:anonymous\" cannot list resource \"nodes\" in API group \"\" at the cluster scope")))
    // A list refused is told by its 403 when it had one: no credentials reaching the server is not a refusal.
    assertEquals(FailureKind.FORBIDDEN, kind(ListRefusedException(Listed.NODES)))
    assertEquals(FailureKind.FORBIDDEN, kind(ListRefusedException(Listed.NODES, KubeApiException(403, "nodes is forbidden: User \"jo\" cannot list resource \"nodes\""))))
    assertEquals(FailureKind.CREDENTIALS, kind(ListRefusedException(Listed.NODES, KubeApiException(403, "nodes is forbidden: User \"system:anonymous\" cannot list resource \"nodes\""))))
    assertEquals(FailureKind.SERVER, kind(KubeApiException(503, "HTTP 503: upstream connect error")))
    assertEquals(FailureKind.SERVER, kind(KubeApiException(500, "etcdserver: request timed out")))
    assertEquals(FailureKind.SERVER, kind(KubeApiException(429, "storage is (re)initializing")))
    assertEquals("a service behind the proxy", FailureKind.OTHER, kind(KubeApiException(429, "too many requests", proxied = true)))
    assertEquals("an eviction its budget holds", FailureKind.OTHER, kind(KubeApiException(429, "Cannot evict pod as it would violate the pod's disruption budget.", budget = true)))
    val gone = ReadFailure.of(KubeApiException(404, "pods \"web-1\" not found"))
    assertEquals(FailureKind.OTHER, gone.kind)
    assertEquals("pods \"web-1\" not found", gone.sentence.en())
  }

  @Test
  fun aRefusedReadNamesWhatTheRoleMayNotDo() {
    fun sentence(e: Throwable) = ReadFailure.of(e).sentence.en()
    val events = "events is forbidden: User \"jo\" cannot list resource \"events\" in API group \"\" at the cluster scope"
    val list = ReadFailure.of(ListRefusedException(Listed.EVENTS, KubeApiException(403, events)))
    assertEquals("These credentials may not list events.", list.sentence.en())
    assertEquals("the server's own words stay", events, list.said.en())
    assertEquals("an access review said so", "These credentials may not list events.", sentence(ListRefusedException(Listed.EVENTS)))
    assertEquals("These credentials may not list events.", sentence(KubeApiException(403, events)))
    assertEquals("These credentials may not get pods/log in shop.", sentence(KubeApiException(403, "pods \"web-1\" is forbidden: User \"jo\" cannot get resource \"pods/log\" in API group \"\" in the namespace \"shop\"")))
    assertEquals("These credentials may not read this.", sentence(KubeApiException(403, "forbidden: User \"jo\" cannot get path \"/metrics\"")))
  }

  @Test
  fun aKubeletTheApiServerDoesNotReachIsNoTroubleOfTheApiServer() {
    val words = "Get \"https://192.0.2.5:10250/containerLogs/shop/web/app?follow=true\": dial tcp 192.0.2.5:10250: i/o timeout"
    val failure = ReadFailure.of(KubeApiException(500, words))
    assertEquals(FailureKind.KUBELET, failure.kind)
    assertEquals("The API server does not reach the kubelet of this machine: the machine is off, or a firewall closes its port 10250.", failure.sentence.en())
    assertEquals(words, failure.said.en())
    assertEquals(false, failure.kind.connection)
    assertEquals(FailureKind.KUBELET, kind(KubeApiException(503, "error trying to reach service: dial tcp 192.0.2.5:10250: connect: no route to host", proxied = true)))
  }

  @Test
  fun aServiceBehindTheProxyAnswersForItself() {
    server.start()
    server.enqueue(MockResponse.Builder().code(503).body("no endpoints available for service \"vmselect\"").build())
    val e = OkHttpClient().newCall(Request.Builder().url(server.url("/api/v1/namespaces/monitoring/services/vmselect:8481/proxy/api/v1/query")).build()).execute().use { KubeApiException.from(it) }
    assertEquals(true, e.proxied)
    assertEquals(FailureKind.OTHER, kind(e))
  }

  @Test
  fun aServiceRefusingBehindTheProxyIsNotARefusalOfTheCredentials() {
    server.start()
    val url = server.url("/api/v1/namespaces/monitoring/services/alertmanager:9093/proxy/api/v2/alerts")
    fun answer(body: String) = run {
      server.enqueue(MockResponse.Builder().code(403).body(body).build())
      OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use { KubeApiException.from(it) }
    }
    // The service's own auth proxy says no: the credentials may read it.
    assertEquals(FailureKind.OTHER, kind(answer("Forbidden")))
    // The API server refuses the proxy itself: that is a refusal of the credentials.
    val apiServer = answer("""{"kind":"Status","apiVersion":"v1","status":"Failure","reason":"Forbidden","code":403,"message":"services \"alertmanager:9093\" is forbidden: User \"jo\" cannot get resource \"services/proxy\""}""")
    assertEquals(false, apiServer.byService)
    assertEquals(FailureKind.FORBIDDEN, kind(apiServer))
  }

  @Test
  fun talosCallsTakeTheSameKinds() = runTest {
    assertEquals(FailureKind.TALOS_CREDENTIALS, kind(GrpcException(16, "authentication handshake failed")))
    val role = ReadFailure.of(GrpcException(7, "not authorized"))
    assertEquals(FailureKind.FORBIDDEN, role.kind)
    assertEquals("The Talos API refused: the role of this talosconfig may not read this", role.sentence.en())
    assertEquals(FailureKind.REFUSED, kind(GrpcException(14, "connection error: desc = \"transport: Error while dialing: dial tcp 10.5.0.3:50000: connect: connection refused\"")))
    assertEquals(FailureKind.NO_ANSWER, kind(GrpcException(14, "connection error: desc = \"transport: Error while dialing: dial tcp 10.5.0.3:50000: i/o timeout\"")))
    assertEquals(FailureKind.NO_ANSWER, kind(GrpcException(4, "context deadline exceeded")))
    assertEquals(FailureKind.OTHER, kind(GrpcException(2, "lstat /nope: no such file or directory")))
    // talosCall words a failure in a few words and keeps what it was underneath.
    val worded = runCatching { talosCall<Unit> { throw GrpcException(16, "authentication handshake failed") } }.exceptionOrNull()!!
    assertEquals(FailureKind.TALOS_CREDENTIALS, kind(worded))
    val dial = runCatching { talosCall<Unit> { throw ConnectException("Failed to connect to /10.5.0.3:50000") } }.exceptionOrNull()!!
    assertEquals(FailureKind.REFUSED, kind(dial))
    assertEquals("Talos API unreachable (no connection to 10.5.0.3:50000)", ReadFailure.of(dial).said.en())
  }

  @Test
  fun lookoutsOwnWordsStayWhenNoKindFits() {
    val failure = ReadFailure.of(TxtException(raw("no metrics store")))
    assertEquals(FailureKind.OTHER, failure.kind)
    assertEquals("no metrics store", failure.sentence.en())
  }

  @Test
  fun aFailureAlreadyPutInItsKindComesBackAsItIs() {
    val first = ReadFailure.of(KubeApiException(401, "Unauthorized"), signIn = true)
    assertSame(first, ReadFailure.of(IllegalStateException("wrapped", ReadFailedException(first))))
  }

  @Test
  fun onlyTheWayAndTheCredentialsAreAboutTheConnection() {
    assertEquals(false, FailureKind.FORBIDDEN.connection)
    assertEquals(false, FailureKind.OTHER.connection)
    assertEquals(true, FailureKind.CERTIFICATE_ENDED.connection)
  }

  @Test
  fun aWriteThatCannotReachTheServerSaysItAsAReadDoes() {
    val e = ConnectException("Failed to connect to /10.0.0.1:6443")
    val thrown = writeFailure(e, ReadFailure.of(e))
    assertTrue(thrown is ReadFailedException)
    assertEquals(ReadFailure.of(e).sentence.en(), thrown.en())
    val unauthorized = KubeApiException(401, "Unauthorized")
    assertTrue(writeFailure(unauthorized, ReadFailure.of(unauthorized)) is ReadFailedException)
  }

  @Test
  fun aWriteTheApiServerRefusesKeepsItsWords() {
    for (e in listOf(KubeApiException(409, "the object has been modified"), KubeApiException(422, "is invalid"), KubeApiException(403, "forbidden: cannot delete"), KubeApiException(500, "failed calling webhook"), ReadOnlyException())) {
      assertSame(e, writeFailure(e, ReadFailure.of(e)))
    }
  }

  @Test
  fun `a failure of a known kind is told in its sentence, one of no known kind after the words of the place`() {
    val refused = ReadFailure.of(ConnectException("Failed to connect to /10.0.0.1:6443"))
    assertEquals(txt(R.string.read_refused).en(), refused.told(R.string.files_not_downloaded).en())
    val other = ReadFailure.of(IOException("stream was reset: PROTOCOL_ERROR"))
    assertEquals("Not downloaded: stream was reset: PROTOCOL_ERROR", other.told(R.string.files_not_downloaded).en())
    assertEquals("stream was reset: PROTOCOL_ERROR", other.told().en())
  }
}
