package casa.nerds.lookout.store

/** Which kind of config a pasted text is, read from its top-level keys. */
enum class PastedConfig {
  KUBECONFIG,
  TALOSCONFIG,
  UNKNOWN;

  companion object {
    private val kubeconfig = Regex("""^(kind:\s*Config\b|clusters:)""", RegexOption.MULTILINE)
    private val talosconfig = Regex("""^contexts:""", RegexOption.MULTILINE)
    private val endpoints = Regex("""^\s+endpoints:""", RegexOption.MULTILINE)

    fun of(text: String): PastedConfig =
      when {
        kubeconfig.containsMatchIn(text) -> KUBECONFIG
        talosconfig.containsMatchIn(text) && endpoints.containsMatchIn(text) -> TALOSCONFIG
        else -> UNKNOWN
      }
  }
}
