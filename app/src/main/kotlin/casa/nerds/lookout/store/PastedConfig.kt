package casa.nerds.lookout.store

import casa.nerds.lookout.cloud.aws.AwsConfig

/** Which kind of config a pasted text is, read from its top-level keys, or from its sections for the AWS CLI's files. */
enum class PastedConfig {
  KUBECONFIG,
  TALOSCONFIG,
  /** `~/.aws/config`, `~/.aws/credentials`, or both as `scripts/lookout-qr.sh` sends them. */
  AWS,
  UNKNOWN;

  companion object {
    private val kubeconfig = Regex("""^(kind:\s*Config\b|clusters:)""", RegexOption.MULTILINE)
    private val clustersKey = Regex(""""clusters"\s*:""")
    private val talosconfig = Regex("""^contexts:""", RegexOption.MULTILINE)
    private val endpoints = Regex("""^\s+endpoints:""", RegexOption.MULTILINE)

    fun of(text: String): PastedConfig =
      when {
        kubeconfig.containsMatchIn(text) || isJsonKubeconfig(text) -> KUBECONFIG
        talosconfig.containsMatchIn(text) && endpoints.containsMatchIn(text) -> TALOSCONFIG
        AwsConfig.looksLike(text) -> AWS
        else -> UNKNOWN
      }

    /** What `kubectl config view -o json` prints. */
    private fun isJsonKubeconfig(text: String): Boolean = text.trimStart().startsWith("{") && clustersKey.containsMatchIn(text)
  }
}
