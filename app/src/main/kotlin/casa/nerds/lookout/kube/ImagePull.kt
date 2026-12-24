package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** Why an image cannot be pulled, from what the kubelet repeats of the container runtime and of the registry. */
object ImagePull {

  /**
   * [message], "rpc error: code = NotFound desc = failed to pull and unpack image …", in words that
   * name the [image] of the spec, else the one the message names. Null when Lookout has no words
   * for it, or no name. The events of the pod have it whole. For a registry that wants a login,
   * [logins], once read, tells which one it was given or why it was given none.
   */
  fun said(message: String, image: String?, logins: PullLogins? = null): Txt? {
    val name = (image?.ifBlank { null } ?: NAMED.find(message)?.groupValues?.get(1))?.let { it.substringBefore("@").ifEmpty { it } } ?: return null
    val reason = reason(message) ?: return null
    val given = logins?.given.orEmpty().joinToString()
    val lack = logins?.lack()
    return when {
      reason == R.string.pull_refused && given.isNotEmpty() -> txt(R.string.pull_refused_login, name, given)
      reason == R.string.pull_missing_or_private && given.isNotEmpty() -> txt(R.string.pull_missing_or_login, name, given)
      reason == R.string.pull_refused && lack != null -> txt(R.string.pull_refused_lack, name, lack)
      reason in WANT_LOGIN && lack != null -> txt(R.string.pull_lack, txt(reason, name), lack)
      else -> txt(reason, name)
    }
  }

  /** Whether another login, or one at all, may be what the pull that failed with [message] lacks. */
  fun wantsLogin(message: String): Boolean = reason(message) in WANT_LOGIN

  private fun reason(message: String): Int? {
    val text = QUOTED.replace(message, "").lowercase()
    return WORDS.firstOrNull { (_, marks) -> marks.any { it in text } }?.first
  }

  private val WANT_LOGIN = setOf(R.string.pull_refused, R.string.pull_missing_or_private, R.string.pull_limited)

  private val NAMED = Regex("image (?:tag |name )?\"([^\"]+)\"")

  /** The names and addresses in a message, which may read as anything. */
  private val QUOTED = Regex("\"[^\"]*\"")

  /** What tells each reason, in small letters. The first that fits is taken: a registry out of reach or that refuses is often said "not found" too. */
  private val WORDS =
    listOf(
      R.string.pull_limited to listOf("toomanyrequests", "too many requests"),
      R.string.pull_disk to listOf("no space left on device"),
      R.string.pull_platform to listOf("no match for platform", "no matching manifest", "no image found in"),
      R.string.pull_untrusted to listOf("x509:"),
      R.string.pull_silent to
        listOf(
          "no such host",
          "server misbehaving",
          "i/o timeout",
          "tls handshake timeout",
          "deadline exceeded",
          "connection refused",
          "connection reset",
          "no route to host",
          "network is unreachable",
          "502 bad gateway",
          "503 service unavailable",
          "504 gateway",
        ),
      R.string.pull_missing_or_private to listOf("repository does not exist or may require"),
      R.string.pull_refused to listOf("unauthorized", "authentication required", "authorization failed", "access denied", "denied:", "403 forbidden"),
      R.string.pull_name to listOf("couldn't parse image", "invalid reference format"),
      R.string.pull_missing to listOf("not found", "manifest unknown", "name unknown"),
    )
}
