package casa.nerds.lookout.kube

import java.io.StringReader
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter

/** Builds an HTTP client that authenticates to one API server as a kubeconfig context does. */
object KubeTls {

  fun client(context: ResolvedContext, base: OkHttpClient = OkHttpClient()): OkHttpClient {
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
        is Auth.Token -> null
      }
    val ssl = SSLContext.getInstance("TLS").apply { init(keyManagers, arrayOf(trustManager), SecureRandom()) }

    return base
      .newBuilder()
      .sslSocketFactory(ssl.socketFactory, trustManager)
      .apply { if (context.insecureSkipTlsVerify) hostnameVerifier { _, _ -> true } }
      .apply {
        val auth = context.auth
        if (auth is Auth.Token) {
          addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer ${auth.token}").build())
          }
        }
      }
      .connectTimeout(10, TimeUnit.SECONDS)
      // A whole-cluster list on a phone link can stall for long stretches before it completes.
      .readTimeout(60, TimeUnit.SECONDS)
      .build()
  }

  fun parseCertificates(pem: String): List<X509Certificate> {
    val certificates =
      CertificateFactory.getInstance("X.509").generateCertificates(pem.byteInputStream()).map { it as X509Certificate }
    if (certificates.isEmpty()) throw KubeconfigException("No certificate found in PEM data")
    return certificates
  }

  /** Reads PKCS#8, PKCS#1 (RSA) and SEC1 (EC) private keys. */
  fun parsePrivateKey(pem: String): PrivateKey {
    val parsed = PEMParser(StringReader(pem)).use { it.readObject() }
    val info =
      when (parsed) {
        is PEMKeyPair -> parsed.privateKeyInfo
        is PrivateKeyInfo -> parsed
        null -> throw KubeconfigException("No private key found in PEM data")
        else -> throw KubeconfigException("Unsupported private key format: ${parsed::class.simpleName}")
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

  /** Only for contexts that set insecure-skip-tls-verify; the UI says so. */
  private object TrustEverything : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
  }
}
