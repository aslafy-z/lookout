package casa.nerds.lookout.talos

/**
 * A file or directory Lookout declines, with the reason in plain words: a path it does not ask
 * for, or, when [read], a file it read and does not show.
 */
class TalosFileRefused(path: String, why: String, read: Boolean = false) : IllegalStateException("Lookout does not ${if (read) "show" else "read"} $path: $why")

/**
 * Which files of a machine Lookout reads. The Talos API hands any file to an `os:admin`
 * talosconfig, keys and the machine configuration included: the decision to leave them alone
 * is taken here, and nowhere else. A path is judged before it is asked for, a symbolic link by
 * where it leads, and what came back is judged again before it is shown.
 */
object TalosFileGate {
  /** The most of one file that is read and shown. */
  const val READ_CAP = 256 * 1024

  private const val SECRETS = "it holds keys or secrets"
  private const val CONFIG = "it holds the machine configuration"
  private const val CREDENTIALS = "it holds credentials"
  private const val PROCESS = "it shows a process's memory, environment or files"
  private const val DEVICE = "devices are not files to read"

  /** Refused wherever they appear in a path, so a view of the root under `/proc/1/root` is covered too. */
  private val DENIED_TREES =
    listOf(
      listOf("system", "secrets") to SECRETS,
      listOf("system", "state") to CONFIG,
      listOf("var", "lib", "etcd") to "it holds the etcd database, Secrets included",
      listOf("var", "lib", "kubelet", "pki") to SECRETS,
      listOf("etc", "kubernetes", "pki") to SECRETS,
    )

  /** `kubernetes.io~projected` volumes hold service account tokens. */
  private val DENIED_SEGMENTS = setOf("pki", "kubernetes.io~projected")
  private val DENIED_EXTENSIONS = listOf(".key", ".p12", ".pfx", ".jks")
  private val DENIED_NAMES =
    setOf("token", "admin.conf", "kubelet.conf", "controller-manager.conf", "scheduler.conf", "super-admin.conf", "id_rsa", "id_ed25519", "id_ecdsa", "id_dsa", ".netrc", "shadow")
  private val DENIED_PROC = setOf("environ", "mem", "kcore", "kmem", "root", "cwd", "exe", "fd", "map_files", "pagemap", "auxv")

  /** [path] as an absolute path without `.`, `..` or doubled slashes. */
  fun normalize(path: String): String {
    val out = ArrayDeque<String>()
    path.trim().split('/').forEach {
      when (it) {
        "", "." -> Unit
        ".." -> out.removeLastOrNull()
        else -> out.addLast(it)
      }
    }
    return "/" + out.joinToString("/")
  }

  /** Where the symbolic link [target], found in the directory [dir], leads. */
  fun resolve(dir: String, target: String): String = normalize(if (target.startsWith("/")) target else "$dir/$target")

  /** Why [path] is not read, or null when it may be. */
  fun refusal(path: String): String? {
    val segments = normalize(path).lowercase().split('/').filter { it.isNotEmpty() }
    DENIED_TREES.forEach { (tree, why) -> if (segments.windowed(tree.size).any { it == tree }) return why }
    if (segments.any { "secret" in it || it in DENIED_SEGMENTS }) return SECRETS
    if (segments.firstOrNull() == "dev") return DEVICE
    if (segments.firstOrNull() == "proc" && segments.drop(1).any { it in DENIED_PROC }) return PROCESS
    val name = segments.lastOrNull() ?: return null
    if (DENIED_EXTENSIONS.any { name.endsWith(it) }) return SECRETS
    if (name in DENIED_NAMES || "kubeconfig" in name || "talosconfig" in name) return CREDENTIALS
    return null
  }

  /** [path] normalized, ready to be asked for. Throws [TalosFileRefused] when it is not read. */
  fun admit(path: String): String {
    val normal = normalize(path)
    refusal(normal)?.let { throw TalosFileRefused(normal, it) }
    return normal
  }

  private val MACHINE_KEY = Regex("(?m)^machine:\\s*$")
  private val CLUSTER_KEY = Regex("(?m)^cluster:\\s*$")
  private val CREDENTIAL_KEY = Regex("(?m)^\\s*(client-key-data|token|password):\\s*\\S")

  /** Registry logins in a containerd configuration. */
  private val TOML_CREDENTIAL = Regex("(?mi)^\\s*(password|identitytoken|auth)\\s*=\\s*[\"']")

  /**
   * Why [text], read from a file whose path was admitted, is still not shown, or null when it
   * may be: a key, a machine configuration, a kubeconfig or a registry login under a name the
   * path rules did not catch.
   */
  fun contentRefusal(text: String): String? =
    when {
      "PRIVATE KEY-----" in text -> "it holds a private key"
      MACHINE_KEY.containsMatchIn(text) && (CLUSTER_KEY.containsMatchIn(text) || "version: v1alpha1" in text) -> CONFIG
      "clusters:" in text && "users:" in text && CREDENTIAL_KEY.containsMatchIn(text) -> CREDENTIALS
      TOML_CREDENTIAL.containsMatchIn(text) -> CREDENTIALS
      else -> null
    }
}
