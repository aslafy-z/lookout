package casa.nerds.lookout.store

import casa.nerds.lookout.cloud.aws.AwsConfig
import casa.nerds.lookout.kube.YamlTree
import java.util.Base64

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
    private val endpoints = Regex("""^[ \t]+endpoints:""", RegexOption.MULTILINE)
    private val contexts = Regex("""^contexts:|"contexts"\s*:""", RegexOption.MULTILINE)
    private val secret = Regex("""\bkind"?\s*:\s*"?Secret\b""")

    fun of(text: String): PastedConfig =
      when {
        kubeconfig.containsMatchIn(text) || isJsonKubeconfig(text) -> KUBECONFIG
        talosconfig.containsMatchIn(text) && endpoints.containsMatchIn(text) -> TALOSCONFIG
        AwsConfig.looksLike(text) -> AWS
        else -> UNKNOWN
      }

    /** Whether [text], any value of a Secret, is a kubeconfig with clusters to add. */
    fun isKubeconfig(text: String): Boolean = (kubeconfig.containsMatchIn(text) || isJsonKubeconfig(text)) && contexts.containsMatchIn(text)

    /**
     * The config [text] holds: itself, what it says once its base64 is decoded, or what a Secret keeps
     * under one of its keys, as Cluster API, Kamaji and vcluster do for each cluster they make. [text]
     * itself when it holds none.
     */
    fun held(text: String): String = if (of(text) != UNKNOWN) text else (listOfNotNull(decoded(text)) + valuesOfSecret(text)).firstOrNull { of(it) != UNKNOWN } ?: text

    private fun decoded(base64: String): String? = runCatching { Base64.getDecoder().decode(base64.filterNot { it.isWhitespace() }).decodeToString() }.getOrNull()

    private fun valuesOfSecret(text: String): List<String> {
      if (!secret.containsMatchIn(text)) return emptyList()
      val root = runCatching { YamlTree.parse(text) }.getOrNull() as? YamlTree.Mapping ?: return emptyList()
      fun values(field: String) = (root[field] as? YamlTree.Mapping)?.entries.orEmpty().mapNotNull { (_, value) -> (value as? YamlTree.Scalar)?.content }
      return values("stringData") + values("data").mapNotNull { decoded(it) }
    }

    /** What `kubectl config view -o json` prints. */
    private fun isJsonKubeconfig(text: String): Boolean = text.trimStart().startsWith("{") && clustersKey.containsMatchIn(text)
  }
}
