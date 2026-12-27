package casa.nerds.lookout.kube

import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * TLS sockets that ask the server for [name] (SNI) whatever host they connect to: the
 * `tls-server-name` of a kubeconfig cluster. An IP address is never sent as SNI.
 */
internal class ServerNameSocketFactory(private val delegate: SSLSocketFactory, private val name: String) : SSLSocketFactory() {

  override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

  override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

  override fun createSocket(s: Socket, host: String?, port: Int, autoClose: Boolean): Socket = named(delegate.createSocket(s, name, port, autoClose))

  override fun createSocket(host: String?, port: Int): Socket = named(delegate.createSocket(host, port))

  override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = named(delegate.createSocket(host, port, localHost, localPort))

  override fun createSocket(host: InetAddress?, port: Int): Socket = named(delegate.createSocket(host, port))

  override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = named(delegate.createSocket(address, port, localAddress, localPort))

  private fun named(socket: Socket): Socket {
    val sni = if (name.isIpAddress()) null else runCatching { SNIHostName(name) }.getOrNull()
    if (socket is SSLSocket && sni != null) {
      val parameters = socket.sslParameters
      parameters.serverNames = listOf(sni)
      socket.sslParameters = parameters
    }
    return socket
  }
}

/** Whether a host is an IP address, IPv6 without its brackets. */
internal fun String.isIpAddress() = ':' in this || all { it.isDigit() || it == '.' }
