package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.data.SaysNextStep
import casa.nerds.lookout.oidc.OidcConfig
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.txt
import java.io.StringReader
import java.net.Proxy
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter

/** Builds an HTTP client that authenticates to one API server as a kubeconfig context does. */
object KubeTls {

  /**
   * [bearer] gives the token of a context that signs in: with OpenID Connect, or at its cloud. No
   * redirect is followed: a Service behind the API server's proxy answers what it likes, and a
   * `Location` on the API server would be asked, or deleted, with the person's credentials.
   */
  fun client(context: ResolvedContext, base: OkHttpClient = OkHttpClient(), bearer: Bearer? = null): OkHttpClient {
    val trustManager =
      when {
        context.insecureSkipTlsVerify -> TrustEverything
        context.caPem != null -> trustManagerFor(parseCertificates(context.caPem))
        else -> systemTrustManager()
      }
    val keyManagers =
      when (val auth = context.auth) {
        is Auth.ClientCertificate -> {
          val chain = parseCertificates(auth.certificatePem)
          val key = parsePrivateKey(auth.keyPem)
          val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
          store.setKeyEntry("client", key, CharArray(0), chain.toTypedArray())
          KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(store, CharArray(0)) }
            .keyManagers
        }
        is Auth.Token, is Auth.Oidc, is Auth.Cloud -> null
      }
    val ssl = SSLContext.getInstance("TLS").apply { init(keyManagers, arrayOf(trustManager), SecureRandom()) }

    // An IP address is never asked for: at one the person gave, the name of the kubeconfig is.
    val asked = context.tlsServerName ?: context.writtenHost?.takeIf { ServerAddress.host(context.server)?.isIpAddress() == true }
    val sockets = ssl.socketFactory.let { if (asked != null) ServerNameSocketFactory(it, asked) else it }

    return base
      .newBuilder()
      // OkHttp's limits (64 calls, 5 per host name) counted for this connection alone: calls an API server holds
      // without an answer never hold those of another cluster, even on the same host (behind a Rancher, adb reverse).
      .dispatcher(Dispatcher())
      .followRedirects(false)
      .sslSocketFactory(sockets, trustManager)
      .apply { serverVerifier(context)?.let(::hostnameVerifier) }
      .apply {
        // Who the calls act as goes on every call to the API server, the access reviews included, and nowhere else.
        Impersonation.refusal(context.impersonation)?.let(::addInterceptor)
        Impersonation.interceptor(context.server, context.impersonation)?.let(::addInterceptor)
        Impersonation.stripElsewhere(context.server, context.impersonation)?.let(::addNetworkInterceptor)
      }
      .apply {
        // The proxy of the kubeconfig stands in for the one of the system, as with kubectl and its environment.
        context.proxy?.let {
          proxy(Proxy.NO_PROXY)
          dns(ProxyResolves)
          socketFactory(ProxySocketFactory(it, if (it.scheme == ProxyScheme.HTTPS) proxyTls(context) else null))
        }
      }
      .apply {
        // Rancher wrote the CA of the authorized cluster endpoint: a certificate it does not cover is worded as that, with the way round it.
        if (context.rancher is RancherRoute.Direct) {
          val host = context.server.toHttpUrlOrNull()?.host ?: context.server
          fun ace(e: Exception): Nothing = throw RancherTlsException(txt(R.string.rancher_ace_tls, host, raw(e.message ?: e::class.simpleName.orEmpty())), e)
          addInterceptor { chain ->
            try {
              chain.proceed(chain.request())
            } catch (e: SSLHandshakeException) {
              ace(e)
            } catch (e: SSLPeerUnverifiedException) {
              ace(e)
            }
          }
        }
      }
      .apply {
        val auth = context.auth
        if (auth is Auth.Token) {
          addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer ${auth.token}").build())
          }
        }
        if (auth is Auth.Oidc || auth is Auth.Cloud) {
          val signedIn = bearer ?: refuse(txt(R.string.oidc_needs_session))
          addInterceptor { chain ->
            val token = signedIn.token(null)
            val response = chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $token").build())
            // A 401 is answered once with another token: the ID token may have been revoked or expired on the way.
            val other = if (response.code == 401) signedIn.token(token).takeIf { it != token } else null
            if (other == null) return@addInterceptor response
            response.close()
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $other").build())
          }
        }
      }
      .addInterceptor(BusyServer())
      .connectTimeout(10, TimeUnit.SECONDS)
      // A whole-cluster list on a phone link can stall for long stretches before it completes.
      .readTimeout(60, TimeUnit.SECONDS)
      .build()
  }

  /**
   * The client of a connection's WebSockets (exec, port-forward): no read timeout, a ping every
   * [pingSeconds], and no redirect followed, as in [client].
   */
  fun sockets(http: OkHttpClient, pingSeconds: Long): OkHttpClient = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(pingSeconds, TimeUnit.SECONDS).followRedirects(false).build()

  /**
   * Checks the API server's certificate against `tls-server-name` when the context has one,
   * against the address the person gave or the host of the kubeconfig when it has the first, and
   * not at all with `insecure-skip-tls-verify`. Null leaves the check to the host of `server:`.
   */
  internal fun serverVerifier(context: ResolvedContext): HostnameVerifier? =
    when {
      context.insecureSkipTlsVerify -> HostnameVerifier { _, _ -> true }
      context.tlsServerName != null -> HostnameVerifier { _, session -> OkHostnameVerifier.verify(context.tlsServerName, session) }
      context.writtenHost != null -> HostnameVerifier { host, session -> OkHostnameVerifier.verify(host, session) || OkHostnameVerifier.verify(context.writtenHost, session) }
      else -> null
    }

  /**
   * TLS to an `https://` proxy: its certificate is checked against its own host, with the CA
   * of the cluster and the CAs of the system, and not at all with `insecure-skip-tls-verify`.
   * The client certificate of the user is never shown to the proxy.
   */
  private fun proxyTls(context: ResolvedContext): ProxyTls {
    val trustManager =
      when {
        context.insecureSkipTlsVerify -> TrustEverything
        context.caPem != null -> EitherTrust(trustManagerFor(parseCertificates(context.caPem)), systemTrustManager())
        else -> systemTrustManager()
      }
    val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), SecureRandom()) }
    return ProxyTls(ssl.socketFactory, if (context.insecureSkipTlsVerify) HostnameVerifier { _, _ -> true } else OkHostnameVerifier)
  }

  /** An HTTP client for the issuer of [config]: the system CAs, and the CA the kubeconfig gives for it. */
  fun issuerClient(config: OidcConfig, base: OkHttpClient = OkHttpClient()): OkHttpClient {
    val trustManager =
      when {
        config.insecureSkipTlsVerify -> TrustEverything
        config.caPem != null -> EitherTrust(trustManagerFor(parseCertificates(config.caPem)), systemTrustManager())
        else -> return base.newBuilder().connectTimeout(10, TimeUnit.SECONDS).build()
      }
    val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), SecureRandom()) }
    return base
      .newBuilder()
      .sslSocketFactory(ssl.socketFactory, trustManager)
      .apply { if (config.insecureSkipTlsVerify) hostnameVerifier { _, _ -> true } }
      .connectTimeout(10, TimeUnit.SECONDS)
      .build()
  }

  fun parseCertificates(pem: String): List<X509Certificate> {
    val certificates =
      CertificateFactory.getInstance("X.509").generateCertificates(pem.byteInputStream()).map { it as X509Certificate }
    if (certificates.isEmpty()) throw KubeconfigException(txt(R.string.kubeconfig_pem_no_certificate))
    return certificates
  }

  /** Reads PKCS#8, PKCS#1 (RSA) and SEC1 (EC) private keys. */
  fun parsePrivateKey(pem: String): PrivateKey {
    val parsed = PEMParser(StringReader(pem)).use { it.readObject() }
    val info =
      when (parsed) {
        is PEMKeyPair -> parsed.privateKeyInfo
        is PrivateKeyInfo -> parsed
        null -> throw KubeconfigException(txt(R.string.kubeconfig_pem_no_key))
        else -> throw KubeconfigException(txt(R.string.kubeconfig_pem_key_format, parsed::class.simpleName.orEmpty()))
      }
    return JcaPEMKeyConverter().getPrivateKey(info)
  }

  private fun trustManagerFor(certificates: List<X509Certificate>): X509TrustManager {
    val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
    certificates.forEachIndexed { i, cert -> store.setCertificateEntry("ca-$i", cert) }
    return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
      .apply { init(store) }
      .trustManagers
      .filterIsInstance<X509TrustManager>()
      .first()
  }

  private fun systemTrustManager(): X509TrustManager =
    TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
      .apply { init(null as KeyStore?) }
      .trustManagers
      .filterIsInstance<X509TrustManager>()
      .first()

  /** Trusts what [first] or [second] trusts. */
  private class EitherTrust(private val first: X509TrustManager, private val second: X509TrustManager) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = first.checkClientTrusted(chain, authType)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
      try {
        first.checkServerTrusted(chain, authType)
      } catch (e: CertificateException) {
        second.checkServerTrusted(chain, authType)
      }

    override fun getAcceptedIssuers(): Array<X509Certificate> = first.acceptedIssuers + second.acceptedIssuers
  }

  /** Only for contexts that set insecure-skip-tls-verify; the UI says so. */
  private object TrustEverything : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
  }
}

/** A certificate the CA Rancher wrote for its authorized cluster endpoint does not cover, worded with the way round it. */
class RancherTlsException(txt: Txt, cause: Throwable) : TxtIOException(txt, cause), SaysNextStep
