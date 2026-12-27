package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Bearer
import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.oidc.SignInRequired
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A bearer token made from stored credentials, and when the API server stops taking it (epoch seconds; null: never known). */
data class MintedToken(val token: String, val expiresAt: Long?) {
  override fun toString() = "MintedToken(expiresAt=$expiresAt, <redacted>)"
}

/** A token, and the credentials to keep in place of the stored ones when the cloud renewed a part of them (a rotated refresh token). */
data class Mint(val token: MintedToken, val renewed: CloudCredentials? = null)

/**
 * Makes the bearer token of a cluster from its credentials, as the exec plugin would. Throws
 * [CredentialsRefused] when the cloud refuses them, another [IOException] when it cannot be
 * reached. [now] is in epoch seconds.
 */
fun interface Minter {
  fun mint(credentials: CloudCredentials, now: Long): Mint

  /** Drops what was kept of the credentials used so far. */
  fun forget() {}
}

/** Where the credentials of one cluster are kept. */
interface CredentialStore {
  fun read(): CloudCredentials?

  /** Null removes them. */
  fun write(credentials: CloudCredentials?)
}

/**
 * The cloud sign-in of one cluster: its credentials, and the token made from them, made again
 * [MARGIN_SECONDS] before it expires. One call at a time, so requests that go out together
 * share one token. The token is kept in memory only.
 */
class CloudSession(
  val plugin: CloudPlugin,
  private val minter: Minter,
  private val store: CredentialStore,
  private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) : Bearer {
  /** Set last, once [credentials] and [status] are: [load] asks it before it takes the lock. */
  @Volatile private var loaded = false
  @Volatile private var credentials: CloudCredentials? = null
  private var minted: MintedToken? = null
  private var mintedAt: Long? = null
  private var lapsed = false
  /** Whether [lapsed] credentials had their time, where the others were refused. */
  private var ended = false

  /** Held for each write of [store], and by nothing that waits for the network. */
  private val writing = Any()
  private var removed = false

  private val _status = MutableStateFlow<OidcStatus>(OidcStatus.SignedOut)

  /** Signed out, signed in until the token's expiry (renewed on its own), or lapsed. */
  val status: StateFlow<OidcStatus> = _status.asStateFlow()

  /** Which kind of credentials are stored, for the page to name; null when none. Read without the lock, which [token] holds while it waits for the cloud. */
  val method: CloudCredentials?
    get() = credentials

  /** Reads the stored credentials once; those of another provider are ignored. Once they are, it does not wait for the lock, which [token] holds while it waits for the cloud. */
  fun load() {
    if (!loaded) read()
  }

  @Synchronized
  private fun read() {
    if (loaded) return
    credentials = store.read()?.takeIf { it.provider == plugin.provider }
    tell()
    loaded = true
  }

  @Synchronized
  override fun token(rejected: String?): String {
    load()
    val current = credentials ?: throw SignInRequired(NOT_SIGNED_IN)
    if (lapsed) throw SignInRequired(why())
    val cached = minted
    val fresh = mintedAt?.let { now() - it < MARGIN_SECONDS } == true
    // A token made a moment ago and refused all the same is not made again in a loop: the 401 is the answer.
    if (rejected != null && rejected == cached?.token && fresh) return cached.token
    val refused = rejected != null && rejected == cached?.token
    if (cached != null && !refused && !expiring(cached)) return cached.token
    val mint =
      try {
        minter.mint(current, now())
      } catch (e: CredentialsRefused) {
        throw lapse(e.ended)
      } catch (e: IOException) {
        if (cached != null && !refused && cached.expiresAt?.let { it > now() } != false) return cached.token
        throw TxtIOException(txt(R.string.cloud_renewal_failed, e.message.orEmpty()), e)
      }
    // The same token again for one the API server refused: only other credentials can help.
    if (refused && mint.token.token == rejected) throw lapse()
    mint.renewed?.let {
      credentials = it
      keep(it)
    }
    minted = mint.token
    mintedAt = now()
    tell()
    return mint.token.token
  }

  /** Keeps the credentials of a sign-in that just succeeded, with the token it made to check them. */
  @Synchronized
  fun signedIn(fresh: CloudCredentials, token: MintedToken?) {
    credentials = fresh
    minted = token
    mintedAt = token?.let { now() }
    lapsed = false
    keep(fresh)
    tell()
    loaded = true
  }

  /** Deletes the credentials from the phone, and forgets the token. */
  @Synchronized
  fun signOut() {
    credentials = null
    minted = null
    mintedAt = null
    lapsed = false
    minter.forget()
    keep(null)
    tell()
    loaded = true
  }

  /** The cluster leaves the device: a renewal on its way stores nothing any more. Does not wait for it. */
  fun remove() = synchronized(writing) { removed = true }

  private fun keep(credentials: CloudCredentials?) = synchronized(writing) { if (!removed) store.write(credentials) }

  private fun expiring(token: MintedToken) = token.expiresAt != null && token.expiresAt - now() <= MARGIN_SECONDS

  /** The credentials no longer make a token: they stay stored until the person signs in again or out. */
  private fun lapse(ended: Boolean = false): SignInRequired {
    lapsed = true
    this.ended = ended
    minted = null
    tell()
    return SignInRequired(why())
  }

  private fun why(): Txt = if (ended) OidcSession.LAPSED else LAPSED

  private fun tell() {
    val current = credentials
    _status.value =
      when {
        current == null -> OidcStatus.SignedOut
        lapsed -> OidcStatus.Lapsed(current.who, ended)
        else -> OidcStatus.SignedIn(current.who, minted?.expiresAt, renews = true)
      }
  }

  companion object {
    /** A token this close to its expiry is made again before it is sent: an EKS token, good for 15 minutes, is made every 14. */
    const val MARGIN_SECONDS = 60L

    val NOT_SIGNED_IN: Txt = txt(R.string.cloud_not_signed_in)
    val LAPSED: Txt = txt(R.string.cloud_lapsed)
  }
}
