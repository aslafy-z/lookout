package casa.nerds.lookout.data

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ImpersonationInvalidException
import casa.nerds.lookout.kube.ImpersonationRefusedException
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeletWay
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.RoleRefusal
import casa.nerds.lookout.kube.ServerAddress
import casa.nerds.lookout.oidc.SignInRequired
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.TimeoutCancellationException

/**
 * What stopped a read, in the kinds a person acts on differently; [OTHER] is told in the words of
 * the failure. [withoutVpn] is the sentence of one that a VPN turned on may mend, while none is.
 */
enum class FailureKind(@param:StringRes val sentence: Int?, @param:StringRes val withoutVpn: Int? = null) {
  /** The phone has no network. */
  OFFLINE(R.string.read_offline),

  /** The server's name does not resolve: most often a VPN that is off. */
  NO_NAME(R.string.read_no_name, withoutVpn = R.string.read_no_name_no_vpn),

  /** Nothing listens at the server's address. */
  REFUSED(R.string.read_refused, withoutVpn = R.string.read_refused_no_vpn),

  /** No answer in time, or no route to the server. */
  NO_ANSWER(R.string.read_no_answer, withoutVpn = R.string.read_no_answer_no_vpn),

  /** The server's certificate is not signed by an authority the config trusts. */
  UNTRUSTED(R.string.read_untrusted),

  /** The server's certificate is for another name. */
  WRONG_NAME(R.string.read_wrong_name),

  /** The server's certificate has expired. */
  SERVER_EXPIRED(R.string.read_server_expired),

  /** The server's certificate is not valid yet by the clock of the device: that clock is late, most often. */
  CLOCK_LATE(R.string.read_clock_late),

  /** The handshake failed for another reason. */
  TLS(R.string.read_tls),

  /** The server refused the client certificate during the handshake. */
  CLIENT_REFUSED(R.string.read_client_refused),

  /** The kubeconfig's client certificate has ended: what makes the API server answer 401, or refuse the handshake. */
  CERTIFICATE_ENDED(R.string.read_certificate_ended),

  /** Nobody is signed in to a cluster that signs people in, or it answered 401. */
  SIGN_IN(R.string.read_sign_in),

  /** A 401 for the credentials written in the kubeconfig. */
  CREDENTIALS(R.string.read_credentials),

  /** Talos refused the certificate of the talosconfig. */
  TALOS_CREDENTIALS(R.string.read_talos_credentials),

  /** Allowed to connect, not to read this. */
  FORBIDDEN(R.string.read_forbidden),

  /** The API server did not get an answer from the kubelet of the machine this is read from: [KubeletWay] says why. */
  KUBELET(null),

  /** The API server refused to let the credentials act as the cluster's Act as user or groups: every call fails the same. */
  IMPERSONATION(R.string.read_impersonation),

  /** Act as holds a value no request can carry: nothing was sent, the setting is mended on the cluster's page. */
  ACT_AS_INVALID(R.string.read_act_as_invalid),

  /** The API server answered 5xx, or turned the read away as it is busy or starting (429). */
  SERVER(R.string.read_server),

  OTHER(null);

  /** Whether the failure is about the way to the server or the credentials, the same for every read, as opposed to the thing read. */
  val connection: Boolean
    get() = this != OTHER && this != FORBIDDEN && this != KUBELET

  /** Whether the failure is the way to the server cut off: no network, a name that does not resolve, nothing listening, no answer. */
  val cutsOff: Boolean
    get() = this == OFFLINE || this == NO_NAME || this == REFUSED || this == NO_ANSWER

  /**
   * Whether the failure passes by itself: the way or the server failing, which a later read may
   * get past. A failure of no known kind (a 404, a body that does not decode) is not counted: it
   * is read again at its own poll.
   */
  val passes: Boolean
    get() = this == OFFLINE || this == NO_NAME || this == REFUSED || this == NO_ANSWER || this == SERVER || this == KUBELET
}

/**
 * Why a read failed: its [kind], [sentence], the one plain sentence that says it with the next
 * step, and [said], the failure in its own words, kept for the page of the thing that failed.
 * With [vpnOff], a VPN that is off may be the cause: its notice opens the VPN settings.
 */
data class ReadFailure(val kind: FailureKind, val sentence: Txt, val said: Txt, val vpnOff: Boolean = false) {
  /**
   * The one plain sentence a person reads: its kind's, with the next step. A failure of no known
   * kind is told in its own words, after [other] when given ("Not downloaded: …").
   */
  fun told(@StringRes other: Int? = null): Txt = if (kind == FailureKind.OTHER && other != null) txt(other, said) else sentence

  /**
   * This failure of a read of the Talos API: a client certificate it refused is the
   * talosconfig's, whatever the kubeconfig's has come to (the diagnosis of a cluster's reads
   * judges by the kubeconfig).
   */
  fun onTalos(): ReadFailure = if (kind == FailureKind.CERTIFICATE_ENDED) ReadFailure(FailureKind.CLIENT_REFUSED, txt(R.string.read_client_refused), said) else this

  companion object {
    private const val GRPC_DEADLINE_EXCEEDED = 4
    private const val GRPC_PERMISSION_DENIED = 7
    private const val GRPC_UNAVAILABLE = 14
    private const val GRPC_UNAUTHENTICATED = 16

    /**
     * [e] put in its kind. [online] is false when the phone has no network; [signIn] when the
     * cluster signs people in (OpenID Connect, a cloud) rather than using the credentials of the
     * kubeconfig; [certificateEnded] when the kubeconfig's client certificate has ended. [onVpn]
     * is false when the calls of the app go through no VPN, null when that is not known, and
     * [server] the address of the cluster, [here] true when that is this device itself.
     */
    fun of(e: Throwable, online: Boolean = true, signIn: Boolean = false, certificateEnded: Boolean = false, onVpn: Boolean? = null, server: String? = null, here: Boolean = false): ReadFailure {
      val chain = generateSequence(e) { it.cause }.take(MAX_CAUSES).toList()
      chain.firstNotNullOfOrNull { (it as? ReadFailedException)?.failure }?.let { return it }
      // Its words say what to allow; the API server's are kept as said.
      chain.firstNotNullOfOrNull { it as? ImpersonationRefusedException }?.let { return ReadFailure(FailureKind.IMPERSONATION, it.txt, raw(it.refusal.message)) }
      chain.firstNotNullOfOrNull { it as? ImpersonationInvalidException }?.let { return ReadFailure(FailureKind.ACT_AS_INVALID, it.txt, it.txt) }
      val refusedList = chain.firstNotNullOfOrNull { it as? ListRefusedException }
      val said = refusedList?.cause?.txt() ?: e.txt()
      var kind = kindOf(chain)
      if (!online && kind in WAY) kind = FailureKind.OFFLINE
      if (kind == FailureKind.CREDENTIALS && signIn) kind = FailureKind.SIGN_IN
      if (certificateEnded && (kind == FailureKind.CREDENTIALS || kind == FailureKind.CLIENT_REFUSED)) kind = FailureKind.CERTIFICATE_ENDED
      val talosRefused = kind == FailureKind.FORBIDDEN && chain.any { it is GrpcException }
      // A machine that apid could not reach was asked by a machine that answered: the phone's VPN has no part in it.
      val relayed = chain.any { it is GrpcException && it.code >= 0 }
      val hereItself = server?.let(ServerAddress::host)?.takeIf { here && !relayed && (kind == FailureKind.NO_NAME || kind == FailureKind.REFUSED) && it in words(chain) }
      val withoutVpn = kind.withoutVpn?.takeIf { hereItself == null && onVpn == false && !relayed && e !is SaysNextStep && (kind == FailureKind.NO_NAME || PrivateAddress.dialed(words(chain), server)) }
      val sentence =
        when {
          // Lookout's own words for this way to the server already say what to do.
          e is SaysNextStep -> said
          talosRefused -> txt(R.string.talos_api_role)
          kind == FailureKind.FORBIDDEN -> refusedList?.txt ?: chain.firstNotNullOfOrNull { (it as? KubeApiException)?.message?.let(RoleRefusal::told) } ?: txt(R.string.read_forbidden)
          kind == FailureKind.KUBELET -> chain.firstNotNullOfOrNull { (it as? KubeApiException)?.message?.let(KubeletWay::said) } ?: said
          hereItself != null -> txt(R.string.read_here, hereItself)
          withoutVpn != null -> txt(withoutVpn)
          else -> kind.sentence?.let(::txt) ?: said
        }
      return ReadFailure(kind, sentence, said, vpnOff = withoutVpn != null)
    }

    /** The kinds a phone without a network gives, whatever the server. */
    private val WAY = setOf(FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.TLS)

    private const val MAX_CAUSES = 12

    private const val ANONYMOUS = "\"system:anonymous\""

    private fun kindOf(chain: List<Throwable>): FailureKind {
      for (c in chain) {
        when (c) {
          // Refused without a 403 of its own (an access review said so); with one, the 403 tells its kind.
          is ListRefusedException -> if (c.cause == null) return FailureKind.FORBIDDEN
          is SignInRequired -> return FailureKind.SIGN_IN
          is KubeApiException ->
            return when {
              c.code in 500..599 && KubeletWay.said(c.message.orEmpty()) != null -> FailureKind.KUBELET
              c.code == 401 -> FailureKind.CREDENTIALS
              // No credentials reached the API server: it read the request as anonymous.
              c.code == 403 && ANONYMOUS in c.message.orEmpty() -> FailureKind.CREDENTIALS
              // A service behind the API server's proxy refusing (its own auth proxy) says nothing of what the credentials may read.
              c.code == 403 && c.byService -> FailureKind.OTHER
              c.code == 403 -> FailureKind.FORBIDDEN
              // A service behind the API server's proxy answers its own 5xx: that is the service, not the API server.
              c.code in 500..599 && !c.proxied -> FailureKind.SERVER
              c.code == 429 && !c.proxied && !c.budget -> FailureKind.SERVER
              else -> FailureKind.OTHER
            }
          is GrpcException ->
            when (c.code) {
              GRPC_UNAUTHENTICATED -> return FailureKind.TALOS_CREDENTIALS
              GRPC_PERMISSION_DENIED -> return FailureKind.FORBIDDEN
              GRPC_DEADLINE_EXCEEDED -> return FailureKind.NO_ANSWER
              // apid's dial to another machine: its words say how it failed.
              GRPC_UNAVAILABLE -> return dialWords(c.message.orEmpty()) ?: FailureKind.NO_ANSWER
              // A transport failure carries its cause further down the chain.
              -1 -> Unit
              else -> return FailureKind.OTHER
            }
          is UnknownHostException -> return FailureKind.NO_NAME
          is NoRouteToHostException -> return FailureKind.NO_ANSWER
          is ConnectException -> {
            val rest = chain.dropWhile { it !== c }
            // OkHttp wraps the socket's own failure: a timeout or no route under it is no answer, not a refusal.
            if (rest.any { it is InterruptedIOException || it is NoRouteToHostException }) return FailureKind.NO_ANSWER
            return dialWords(words(rest)) ?: FailureKind.REFUSED
          }
          // A connect, read or call timeout of OkHttp, and a deadline of a coroutine.
          is InterruptedIOException -> if (c.message?.contains("cancel", ignoreCase = true) != true) return FailureKind.NO_ANSWER
          is TimeoutCancellationException -> return FailureKind.NO_ANSWER
          // OkHttp's hostname check, after a handshake that passed.
          is SSLPeerUnverifiedException -> return if (c.message.orEmpty().startsWith("Hostname")) FailureKind.WRONG_NAME else FailureKind.UNTRUSTED
          is SSLException -> return chain.dropWhile { it !== c }.let { if (cut(words(it))) FailureKind.NO_ANSWER else tlsKind(it) }
          // A connection that was up and is gone: the phone changed networks, the server or a proxy dropped it.
          is SocketException, is EOFException -> return FailureKind.NO_ANSWER
          is IOException -> if (cut(c.message.orEmpty())) return FailureKind.NO_ANSWER
        }
      }
      return FailureKind.OTHER
    }

    /** A handshake that failed: on the server's certificate, or on the client's, which the server refused with an alert. */
    private fun tlsKind(chain: List<Throwable>): FailureKind {
      val said = words(chain).uppercase()
      return when {
        chain.any { it is CertificateExpiredException } -> FailureKind.SERVER_EXPIRED
        chain.any { it is CertificateNotYetValidException } -> FailureKind.CLOCK_LATE
        // The phone's own check of the server's certificate failed.
        chain.any { it is CertificateException } -> FailureKind.UNTRUSTED
        // The alerts a server sends about the client's certificate, as BoringSSL (Android) and the JDK name them.
        CLIENT_ALERTS.any { it in said } -> FailureKind.CLIENT_REFUSED
        else -> FailureKind.TLS
      }
    }

    /** Whether [said] is of a connection cut on the way, in the words of the socket, of the TLS layer over it, or of OkHttp for a stream the server never judged. */
    private fun cut(said: String): Boolean = said.lowercase().let { s -> CUT.any { it in s } }

    private val CUT = listOf("connection abort", "connection reset", "broken pipe", "i/o error during system call", "unexpected end of stream", "stream was reset: cancel", "stream was reset: refused_stream")

    private val CLIENT_ALERTS = listOf("CERTIFICATE_EXPIRED", "BAD_CERTIFICATE", "UNKNOWN_CA", "CERTIFICATE_REQUIRED", "CERTIFICATE_REVOKED", "CERTIFICATE_UNKNOWN")

    /** What a failed dial's words say: refused, or no route or no answer; null when they say neither. */
    private fun dialWords(said: String): FailureKind? {
      val s = said.lowercase()
      return when {
        "refused" in s -> FailureKind.REFUSED
        "no such host" in s -> FailureKind.NO_NAME
        listOf("unreachable", "no route", "timed out", "timeout").any { it in s } -> FailureKind.NO_ANSWER
        else -> null
      }
    }

    private fun words(chain: List<Throwable>): String = chain.joinToString(" ") { it.message.orEmpty() }
  }
}

/** A failure whose words already say what to do next: a read that fails with it keeps them as its sentence, and takes its kind from its cause. */
interface SaysNextStep

/** A failure already put in its kind, carried through code that throws: [ReadFailure.of] gives it back as it is. */
class ReadFailedException(val failure: ReadFailure) : TxtException(failure.sentence)

/**
 * How the reads of a scope put their failures in kinds: [of] knows the phone's network and the
 * credentials of the cluster the scope reads. A scope without one uses [ReadFailure.of] alone.
 */
class ReadDiagnosis(private val diagnose: (Throwable) -> ReadFailure) : AbstractCoroutineContextElement(ReadDiagnosis) {
  companion object Key : CoroutineContext.Key<ReadDiagnosis>

  fun of(e: Throwable): ReadFailure = diagnose(e)
}

/**
 * What a write that failed with [e], put in its kind as [failure], throws: the plain sentence
 * when the way to the server or the credentials failed, else [e] as it is. A 5xx stays in the
 * API server's words, which name the webhook or the admission that refused.
 */
fun writeFailure(e: Exception, failure: ReadFailure): Exception =
  if (failure.kind.connection && failure.kind != FailureKind.SERVER) ReadFailedException(failure) else e
