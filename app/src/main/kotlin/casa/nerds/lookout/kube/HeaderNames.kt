package casa.nerds.lookout.kube

/** What the name of a header or of a query parameter tells of its value. */
internal object HeaderNames {
  private val CREDENTIAL = Regex("token|secret|passw|pwd|auth|cred|signature|verify|cookie|session|apikey|key$|(^|[-_.])(sig|pass)$", RegexOption.IGNORE_CASE)

  /** Whether the value of [name] may be what lets a request in. A name too many costs a tap to see the value. */
  fun mayLetIn(name: String): Boolean = CREDENTIAL.containsMatchIn(name)
}
