package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketImpl
import java.nio.channels.SocketChannel
import java.util.Base64
import javax.net.SocketFactory
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Dns

/** How the connection to an `https://` proxy is secured: the TLS of the proxy itself, under the one of the API server. */
class ProxyTls(val sockets: SSLSocketFactory, val verifier: HostnameVerifier)

/**
 * Sockets that reach where they connect to through [proxy]: each one dials the proxy, asks it
 * for a tunnel to the address it was told to connect to (HTTP `CONNECT`, or SOCKS5 `CONNECT`
 * with the user and password of RFC 1929), and is then the tunnel. The proxy resolves the
 * name, so the client uses [ProxyResolves] as its DNS.
 */
class ProxySocketFactory(private val proxy: ProxyConfig, private val tls: ProxyTls? = null) : SocketFactory() {

  override fun createSocket(): Socket =
    if (proxy.scheme == ProxyScheme.HTTPS) TlsProxySocket(proxy, checkNotNull(tls) { "An https proxy needs its TLS settings" }) else PlainProxySocket(proxy)

  override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress.createUnresolved(host, port)) }

  override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket = createSocket(host, port)

  override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }

  override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket = createSocket(address, port)
}

/**
 * Resolves nothing: the address it gives is a placeholder that carries the name to the socket
 * of [ProxySocketFactory], which hands it to the proxy.
 */
object ProxyResolves : Dns {
  override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByAddress(hostname, ByteArray(4)))
}

/** A proxy that cannot be reached, refuses, or does not speak as its scheme says. The password is never part of it. */
class ProxyException(txt: Txt, cause: Throwable? = null) : TxtIOException(txt, cause)

/** Over plain TCP to an `http://` or `socks5://` proxy. A real socket, so the TLS of the API server runs on its file descriptor. */
private class PlainProxySocket(private val proxy: ProxyConfig) : Socket() {

  override fun connect(endpoint: SocketAddress) = connect(endpoint, 0)

  override fun connect(endpoint: SocketAddress, timeout: Int) {
    val target = endpoint as InetSocketAddress
    dial(proxy) { super.connect(InetSocketAddress(proxy.host, proxy.port), timeout) }
    negotiating(this, proxy, timeout) { ProxyHandshake.open(proxy, target.hostString, target.port, getInputStream(), getOutputStream()) }
  }
}

/**
 * Over TLS to an `https://` proxy. It has no socket of its own and hands everything to the TLS
 * socket of the proxy, so the TLS of the API server is layered on its streams.
 */
private class TlsProxySocket(private val proxy: ProxyConfig, private val tls: ProxyTls) : Socket(null as SocketImpl?) {
  private val plain = Socket()
  @Volatile private var secure: SSLSocket? = null
  @Volatile private var tunnelled = false

  private val socket: Socket
    get() = secure ?: plain

  override fun connect(endpoint: SocketAddress) = connect(endpoint, 0)

  override fun connect(endpoint: SocketAddress, timeout: Int) {
    val target = endpoint as InetSocketAddress
    dial(proxy) { plain.connect(InetSocketAddress(proxy.host, proxy.port), timeout) }
    negotiating(plain, proxy, timeout) {
      val ssl = tls.sockets.createSocket(plain, proxy.host, proxy.port, true) as SSLSocket
      secure = ssl
      ssl.startHandshake()
      if (!tls.verifier.verify(proxy.host, ssl.session)) throw ProxyException(txt(R.string.proxy_certificate_name, proxy.address))
      ProxyHandshake.open(proxy, target.hostString, target.port, ssl.inputStream, ssl.outputStream)
    }
    tunnelled = true
  }

  override fun getInputStream(): InputStream = socket.getInputStream()

  override fun getOutputStream(): OutputStream = socket.getOutputStream()

  override fun close() = socket.close()

  override fun isConnected() = tunnelled

  override fun isClosed() = socket.isClosed

  override fun isBound() = plain.isBound

  override fun isInputShutdown() = plain.isInputShutdown

  override fun isOutputShutdown() = plain.isOutputShutdown

  // A TLS connection cannot be shut down by half; the tunnel ends when it closes.
  override fun shutdownInput() = Unit

  override fun shutdownOutput() = Unit

  override fun getInetAddress(): InetAddress? = plain.inetAddress

  override fun getLocalAddress(): InetAddress = plain.localAddress

  override fun getPort() = plain.port

  override fun getLocalPort() = plain.localPort

  override fun getRemoteSocketAddress(): SocketAddress? = plain.remoteSocketAddress

  override fun getLocalSocketAddress(): SocketAddress? = plain.localSocketAddress

  override fun getChannel(): SocketChannel? = null

  override fun bind(bindpoint: SocketAddress?) = plain.bind(bindpoint)

  override fun setSoTimeout(timeout: Int) {
    plain.soTimeout = timeout
  }

  override fun getSoTimeout() = plain.soTimeout

  override fun setTcpNoDelay(on: Boolean) {
    plain.tcpNoDelay = on
  }

  override fun getTcpNoDelay() = plain.tcpNoDelay

  override fun setKeepAlive(on: Boolean) {
    plain.keepAlive = on
  }

  override fun getKeepAlive() = plain.keepAlive

  override fun setSoLinger(on: Boolean, linger: Int) = plain.setSoLinger(on, linger)

  override fun getSoLinger() = plain.soLinger

  override fun setOOBInline(on: Boolean) {
    plain.oobInline = on
  }

  override fun getOOBInline() = plain.oobInline

  override fun sendUrgentData(data: Int) = plain.sendUrgentData(data)

  override fun setSendBufferSize(size: Int) {
    plain.sendBufferSize = size
  }

  override fun getSendBufferSize() = plain.sendBufferSize

  override fun setReceiveBufferSize(size: Int) {
    plain.receiveBufferSize = size
  }

  override fun getReceiveBufferSize() = plain.receiveBufferSize

  override fun setTrafficClass(tc: Int) {
    plain.trafficClass = tc
  }

  override fun getTrafficClass() = plain.trafficClass

  override fun setReuseAddress(on: Boolean) {
    plain.reuseAddress = on
  }

  override fun getReuseAddress() = plain.reuseAddress

  override fun setPerformancePreferences(connectionTime: Int, latency: Int, bandwidth: Int) = plain.setPerformancePreferences(connectionTime, latency, bandwidth)

  override fun toString() = "TlsProxySocket(${proxy.address})"
}

private inline fun dial(proxy: ProxyConfig, connect: () -> Unit) =
  try {
    connect()
  } catch (e: IOException) {
    throw ProxyException(txt(R.string.proxy_unreachable, proxy.address, raw(e.message ?: e.javaClass.simpleName)), e)
  }

/** Runs [handshake] with the proxy under the connect timeout, and closes [socket] when it fails. */
private inline fun negotiating(socket: Socket, proxy: ProxyConfig, timeout: Int, handshake: () -> Unit) {
  try {
    val before = socket.soTimeout
    socket.soTimeout = if (timeout > 0) timeout else HANDSHAKE_TIMEOUT_MS
    handshake()
    socket.soTimeout = before
  } catch (e: IOException) {
    val _ = runCatching { socket.close() }
    throw (e as? ProxyException) ?: ProxyException(txt(R.string.proxy_no_tunnel, proxy.address, raw(e.message ?: e.javaClass.simpleName)), e)
  }
}

private const val HANDSHAKE_TIMEOUT_MS = 10_000

/** What is said to a proxy to open a tunnel, over streams that already reach it. */
internal object ProxyHandshake {

  fun open(proxy: ProxyConfig, host: String, port: Int, input: InputStream, output: OutputStream) =
    when (proxy.scheme) {
      ProxyScheme.HTTP, ProxyScheme.HTTPS -> httpConnect(proxy, host, port, input, output)
      ProxyScheme.SOCKS5 -> socks5(proxy, host, port, input, output)
    }

  /** The user and password go with the request, as Go sends them, without waiting for a 407. */
  private fun httpConnect(proxy: ProxyConfig, host: String, port: Int, input: InputStream, output: OutputStream) {
    val authority = authority(host, port)
    val head = StringBuilder("CONNECT $authority HTTP/1.1\r\nHost: $authority\r\nProxy-Connection: Keep-Alive\r\n")
    proxy.user?.let { head.append("Proxy-Authorization: Basic ").append(Base64.getEncoder().encodeToString("$it:${proxy.password.orEmpty()}".toByteArray())).append("\r\n") }
    output.write(head.append("\r\n").toString().toByteArray())
    output.flush()

    // Read byte by byte up to the empty line: what follows belongs to the tunnel.
    val answer = ByteArrayOutputStream()
    var ending = 0
    while (ending < 4) {
      val byte = input.read()
      if (byte < 0) throw closed(proxy)
      if (answer.size() >= MAX_HEAD) throw notSpeaking(proxy, "HTTP")
      answer.write(byte)
      ending = if (byte == "\r\n\r\n"[ending].code) ending + 1 else if (byte == '\r'.code) 1 else 0
    }
    val status = answer.toString(Charsets.ISO_8859_1.name()).lineSequence().first().trim()
    val code = status.split(' ').getOrNull(1)?.toIntOrNull()
    when {
      !status.startsWith("HTTP/") || code == null -> throw notSpeaking(proxy, "HTTP")
      code == 407 -> throw login(proxy)
      code !in 200..299 -> throw ProxyException(txt(R.string.proxy_refused, proxy.address, authority, raw(status.substringAfter(' '))))
    }
  }

  private fun socks5(proxy: ProxyConfig, host: String, port: Int, input: InputStream, output: OutputStream) {
    val withLogin = proxy.user != null
    output.write(if (withLogin) byteArrayOf(VERSION, 2, NO_LOGIN, USER_PASSWORD) else byteArrayOf(VERSION, 1, NO_LOGIN))
    output.flush()
    val choice = input.exactly(2, proxy)
    if (choice[0] != VERSION) throw notSpeaking(proxy, "SOCKS5")
    when (choice[1]) {
      NO_LOGIN -> Unit
      USER_PASSWORD -> {
        if (!withLogin) throw login(proxy)
        val user = proxy.user.orEmpty().toByteArray()
        val password = proxy.password.orEmpty().toByteArray()
        output.write(byteArrayOf(1, user.size.toByte()) + user + byteArrayOf(password.size.toByte()) + password)
        output.flush()
        if (input.exactly(2, proxy)[1] != 0.toByte()) throw login(proxy)
      }
      else -> throw login(proxy)
    }

    val literal = ipLiteral(host)
    val name = host.toByteArray()
    val address =
      when {
        literal != null -> byteArrayOf(if (literal.size == 4) IPV4 else IPV6) + literal
        name.size <= 255 -> byteArrayOf(DOMAIN, name.size.toByte()) + name
        else -> throw socksRefused(proxy, host, port, ADDRESS_NOT_SUPPORTED)
      }
    output.write(byteArrayOf(VERSION, CONNECT, 0) + address + byteArrayOf((port shr 8).toByte(), port.toByte()))
    output.flush()
    val reply = input.exactly(4, proxy)
    if (reply[0] != VERSION) throw notSpeaking(proxy, "SOCKS5")
    if (reply[1] != 0.toByte()) throw socksRefused(proxy, host, port, reply[1].toInt() and 0xff)
    // The address the proxy bound, which nothing here uses.
    input.exactly(
      when (reply[3]) {
        IPV4 -> 4
        IPV6 -> 16
        DOMAIN -> input.exactly(1, proxy)[0].toInt() and 0xff
        else -> throw notSpeaking(proxy, "SOCKS5")
      } + 2,
      proxy,
    )
  }

  private fun authority(host: String, port: Int) = (if (':' in host) "[$host]" else host) + ":$port"

  private fun login(proxy: ProxyConfig) = ProxyException(txt(if (proxy.user == null) R.string.proxy_wants_login else R.string.proxy_refuses_login, proxy.address))

  private fun closed(proxy: ProxyConfig) = ProxyException(txt(R.string.proxy_closed, proxy.address))

  private fun notSpeaking(proxy: ProxyConfig, protocol: String) = ProxyException(txt(R.string.proxy_not_speaking, proxy.address, protocol))

  /** [reply] is the code of RFC 1928, section 6. */
  private fun socksRefused(proxy: ProxyConfig, host: String, port: Int, reply: Int) =
    ProxyException(
      txt(
        R.string.proxy_refused,
        proxy.address,
        authority(host, port),
        when (reply) {
          2 -> txt(R.string.proxy_socks_rules)
          3 -> txt(R.string.proxy_socks_network)
          4 -> txt(R.string.proxy_socks_host)
          5 -> txt(R.string.proxy_socks_port)
          else -> txt(R.string.proxy_socks_code, reply)
        },
      )
    )

  /** The bytes of [host] when it is an IP address as written, without asking a resolver. */
  private fun ipLiteral(host: String): ByteArray? =
    if (host.isNotEmpty() && (':' in host || host.all { it.isDigit() || it == '.' })) runCatching { InetAddress.getByName(host).address }.getOrNull() else null

  private fun InputStream.exactly(count: Int, proxy: ProxyConfig): ByteArray {
    val bytes = ByteArray(count)
    var read = 0
    while (read < count) {
      val n = read(bytes, read, count - read)
      if (n < 0) throw closed(proxy)
      read += n
    }
    return bytes
  }

  private const val MAX_HEAD = 16 * 1024
  private const val VERSION: Byte = 5
  private const val NO_LOGIN: Byte = 0
  private const val USER_PASSWORD: Byte = 2
  private const val CONNECT: Byte = 1
  private const val IPV4: Byte = 1
  private const val DOMAIN: Byte = 3
  private const val IPV6: Byte = 4
  private const val ADDRESS_NOT_SUPPORTED = 8
}
