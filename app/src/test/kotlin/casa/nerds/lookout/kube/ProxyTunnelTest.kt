package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.io.Closeable
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * An API server at `kube.internal`, a name only the proxy knows: every request has to go
 * through the proxy of the context, which here hands the bytes to a local server.
 */
class ProxyTunnelTest {
  private val ca = HeldCertificate.Builder().certificateAuthority(0).build()
  private val apiCertificate = HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName("kube.internal").build()
  private val server = MockWebServer()
  private val opened = mutableListOf<Closeable>()

  @Before
  fun start() {
    server.useHttps(HandshakeCertificates.Builder().heldCertificate(apiCertificate).build().sslSocketFactory())
    server.start()
  }

  @After
  fun stop() {
    opened.forEach { val _ = runCatching { it.close() } }
    server.close()
  }

  private fun context(proxyUrl: String, serverUrl: String = "https://kube.internal:6443", tlsServerName: String? = null, caPem: String? = ca.certificatePem(), insecure: Boolean = false) =
    ResolvedContext("lab", serverUrl, caPem = caPem, insecureSkipTlsVerify = insecure, namespace = null, auth = Auth.Token("t"), tlsServerName = tlsServerName, proxy = ProxyConfig.parse(proxyUrl)!!)

  private fun get(context: ResolvedContext) = KubeTls.client(context).newCall(Request.Builder().url(context.server + "/version").build()).execute().use { it.code }

  private fun proxy(listener: ServerSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress()), speak: FakeProxy.(InputStream, OutputStream) -> Boolean) =
    FakeProxy(listener, server.port, speak).also { opened += it }

  private fun http(answer: String = "HTTP/1.1 200 Connection established", listener: ServerSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())) =
    proxy(listener) { input, output ->
      val head = StringBuilder()
      while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { check(it >= 0) }.toChar())
      seen += head.lines().filter { it.isNotEmpty() }
      output.write("$answer\r\n\r\n".toByteArray())
      output.flush()
      answer.startsWith("HTTP/1.1 200")
    }

  /** [login] is the user and password it asks for, or null when it asks for none. [reply] is its answer to the request. */
  private fun socks5(login: Pair<String, String>? = null, reply: Int = 0) =
    proxy { raw, output ->
      val input = DataInputStream(raw)
      check(input.readByte().toInt() == 5)
      val offered = ByteArray(input.readUnsignedByte()).also(input::readFully).toList()
      val method = if (login == null) 0 else 2
      if (method.toByte() !in offered) {
        output.write(byteArrayOf(5, 0xff.toByte()))
        return@proxy false
      }
      output.write(byteArrayOf(5, method.toByte()))
      if (login != null) {
        check(input.readByte().toInt() == 1)
        val user = ByteArray(input.readUnsignedByte()).also(input::readFully).decodeToString()
        val password = ByteArray(input.readUnsignedByte()).also(input::readFully).decodeToString()
        seen += "login $user $password"
        val right = user to password == login
        output.write(byteArrayOf(1, if (right) 0 else 1))
        if (!right) return@proxy false
      }
      check(input.readByte().toInt() == 5 && input.readByte().toInt() == 1 && input.readByte().toInt() == 0)
      val host =
        when (val type = input.readByte().toInt()) {
          1 -> InetAddress.getByAddress(ByteArray(4).also(input::readFully)).hostAddress
          3 -> "name " + ByteArray(input.readUnsignedByte()).also(input::readFully).decodeToString()
          else -> error("address type $type")
        }
      seen += "connect $host ${input.readUnsignedShort()}"
      output.write(byteArrayOf(5, reply.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
      output.flush()
      reply == 0
    }

  @Test
  fun anHttpProxyIsAskedForATunnelToTheNameOfTheServer() {
    val proxy = http()
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("http://127.0.0.1:${proxy.port}")))
    assertEquals(listOf("CONNECT kube.internal:6443 HTTP/1.1", "Host: kube.internal:6443", "Proxy-Connection: Keep-Alive"), proxy.seen)
    assertEquals("Bearer t", server.takeRequest().headers["Authorization"])
  }

  @Test
  fun anHttpProxyGetsTheUserAndPasswordWithTheRequest() {
    val proxy = http()
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("http://jo:p%40ss@127.0.0.1:${proxy.port}")))
    assertTrue("Proxy-Authorization: Basic " + Base64.getEncoder().encodeToString("jo:p@ss".toByteArray()) in proxy.seen)
  }

  @Test
  fun anHttpProxyThatWantsALoginSaysSo() {
    val none = http("HTTP/1.1 407 Proxy Authentication Required")
    val missing = assertThrows(ProxyException::class.java) { get(context("http://127.0.0.1:${none.port}")) }
    assertEquals("Proxy 127.0.0.1:${none.port} asks for a user and a password, and the proxy-url of the kubeconfig has none", missing.en())
    val wrong = assertThrows(ProxyException::class.java) { get(context("http://jo:hunter2@127.0.0.1:${none.port}")) }
    assertEquals("Proxy 127.0.0.1:${none.port} refuses the user and password of the kubeconfig", wrong.en())
  }

  @Test
  fun anHttpProxyThatRefusesIsQuoted() {
    val proxy = http("HTTP/1.1 403 Forbidden")
    val refused = assertThrows(ProxyException::class.java) { get(context("http://jo:hunter2@127.0.0.1:${proxy.port}")) }
    assertEquals("Proxy 127.0.0.1:${proxy.port} did not connect to kube.internal:6443: 403 Forbidden", refused.en())
    assertFalse("hunter2" in refused.toString() + refused.cause)
  }

  @Test
  fun aSocks5ProxyResolvesTheName() {
    val proxy = socks5()
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("socks5://127.0.0.1:${proxy.port}")))
    assertEquals(listOf("connect name kube.internal 6443"), proxy.seen)
  }

  @Test
  fun aSocks5ProxyGetsTheUserAndPassword() {
    val proxy = socks5(login = "jo" to "hunter2")
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("socks5://jo:hunter2@127.0.0.1:${proxy.port}")))
    assertEquals(listOf("login jo hunter2", "connect name kube.internal 6443"), proxy.seen)
  }

  @Test
  fun aSocks5ProxyThatWantsAnotherLoginSaysSo() {
    val proxy = socks5(login = "jo" to "hunter2")
    val wrong = assertThrows(ProxyException::class.java) { get(context("socks5://jo:other@127.0.0.1:${proxy.port}")) }
    assertEquals("Proxy 127.0.0.1:${proxy.port} refuses the user and password of the kubeconfig", wrong.en())
    val missing = assertThrows(ProxyException::class.java) { get(context("socks5://127.0.0.1:${proxy.port}")) }
    assertEquals("Proxy 127.0.0.1:${proxy.port} asks for a user and a password, and the proxy-url of the kubeconfig has none", missing.en())
  }

  @Test
  fun aSocks5ProxyThatCannotConnectSaysWhy() {
    val proxy = socks5(reply = 5)
    val refused = assertThrows(ProxyException::class.java) { get(context("socks5://127.0.0.1:${proxy.port}")) }
    assertEquals("Proxy 127.0.0.1:${proxy.port} did not connect to kube.internal:6443: connection refused", refused.en())
  }

  @Test
  fun anAddressGoesToTheProxyAsOneAndTheServerNameStillApplies() {
    val proxy = socks5()
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("socks5://127.0.0.1:${proxy.port}", serverUrl = "https://10.1.2.3:6443", tlsServerName = "kube.internal")))
    assertEquals(listOf("connect 10.1.2.3 6443"), proxy.seen)
    assertEquals(listOf("kube.internal"), server.takeRequest().handshakeServerNames)
  }

  @Test
  fun anHttpsProxyCarriesTheTlsOfTheServerInsideItsOwn() {
    val proxyCertificate = HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName("localhost").build()
    val listener = HandshakeCertificates.Builder().heldCertificate(proxyCertificate).build().sslContext().serverSocketFactory.createServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val proxy = http(listener = listener)
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("https://jo:hunter2@localhost:${proxy.port}")))
    assertEquals("CONNECT kube.internal:6443 HTTP/1.1", proxy.seen.first())
    assertEquals(listOf("kube.internal"), server.takeRequest().handshakeServerNames)

    // The proxy's certificate is checked against the proxy's own host, and against the CAs the context trusts.
    val name = assertThrows(ProxyException::class.java) { get(context("https://127.0.0.1:${proxy.port}")) }
    assertEquals("The certificate of proxy 127.0.0.1:${proxy.port} is for another name", name.en())
    assertThrows(ProxyException::class.java) { get(context("https://localhost:${proxy.port}", caPem = null)) }
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("https://127.0.0.1:${proxy.port}", caPem = null, insecure = true)))
  }

  @Test
  fun aWebSocketGoesThroughTheProxy() {
    val proxy = socks5()
    server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        webSocket.send("from the pod")
      }
    }).build())
    val heard = CountDownLatch(1)
    var message: String? = null
    val context = context("socks5://127.0.0.1:${proxy.port}")
    val socket =
      KubeTls.client(context).newWebSocket(
        Request.Builder().url(context.server + "/api/v1/namespaces/default/pods/p/exec").build(),
        object : WebSocketListener() {
          override fun onMessage(webSocket: WebSocket, text: String) {
            message = text
            heard.countDown()
          }
        },
      )
    assertTrue(heard.await(5, TimeUnit.SECONDS))
    socket.cancel()
    assertEquals("from the pod", message)
    assertEquals(listOf("connect name kube.internal 6443"), proxy.seen)
  }

  @Test
  fun aProxyThatIsNotThereIsNamed() {
    // A socket bound and not listening holds the port: a connection to it is refused, and no
    // other process can listen there while the test runs.
    Socket().use { held ->
      held.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0))
      val port = held.localPort
      val gone = assertThrows(ProxyException::class.java) { get(context("socks5://jo:hunter2@127.0.0.1:$port")) }
      assertTrue(gone.en(), gone.en().startsWith("Proxy 127.0.0.1:$port cannot be reached: "))
      assertFalse("hunter2" in gone.en())
    }
  }

  @Test
  fun aServerThatIsNoProxyIsToldApart() {
    val proxy = proxy { _, output ->
      output.write("SSH-2.0-OpenSSH_9.9\r\n".toByteArray())
      output.flush()
      false
    }
    val not = assertThrows(ProxyException::class.java) { get(context("socks5://127.0.0.1:${proxy.port}")) }
    assertEquals("127.0.0.1:${proxy.port} does not answer as a SOCKS5 proxy", not.en())
  }

  @Test
  fun withoutAProxyTheNameIsResolvedHere() {
    assertNull(context("http://127.0.0.1:1").copy(proxy = null).proxy)
    assertThrows(java.net.UnknownHostException::class.java) { get(context("http://127.0.0.1:1").copy(proxy = null)) }
  }

  /** Accepts connections, lets [speak] open each one as its protocol wants, and hands the rest to the server on [target]. */
  private class FakeProxy(private val listener: ServerSocket, private val target: Int, private val speak: FakeProxy.(InputStream, OutputStream) -> Boolean) : Closeable {
    val seen = CopyOnWriteArrayList<String>()
    val port: Int
      get() = listener.localPort

    private val sockets = CopyOnWriteArrayList<Socket>()

    init {
      thread(isDaemon = true) {
        while (true) {
          val client = runCatching { listener.accept() }.getOrNull() ?: break
          sockets += client
          thread(isDaemon = true) { val _ = runCatching { serve(client) } }
        }
      }
    }

    private fun serve(client: Socket) {
      val input = client.getInputStream()
      val output = client.getOutputStream()
      if (!runCatching { speak(input, output) }.getOrDefault(false)) return client.close()
      val upstream = Socket(InetAddress.getLoopbackAddress(), target).also { sockets += it }
      thread(isDaemon = true) {
        val _ = runCatching { upstream.getInputStream().copyTo(output) }
        val _ = runCatching { client.close() }
      }
      val _ = runCatching { input.copyTo(upstream.getOutputStream()) }
      upstream.close()
    }

    override fun close() {
      listener.close()
      sockets.forEach { val _ = runCatching { it.close() } }
    }
  }
}
