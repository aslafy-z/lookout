package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException

/** A path that is no file to read, with the reason in plain words. */
class TalosFileRefused(path: String, why: Txt) : TxtException(txt(R.string.talos_file_refused, path, why))

/**
 * Which files of a machine hold credentials, and which paths are no files at all. The Talos
 * API hands any file to an `os:admin` talosconfig, keys and the machine configuration
 * included: what counts as credentials is decided here, and nowhere else, and such a file is
 * shown, downloaded or shared only once the device unlock confirmed it, each time. A path is
 * judged before it is asked for, a symbolic link by where it leads, and what a text holds is
 * judged again as it is read. Only what is no file is refused outright: a device, a process's
 * raw memory and its open descriptors.
 */
object TalosFileGate {
  /** The most of one file that is read and shown. */
  const val READ_CAP = 256 * 1024

  private val SECRETS = txt(R.string.talos_file_secrets)
  private val CONFIG = txt(R.string.talos_file_config)
  private val CREDENTIALS = txt(R.string.talos_file_credentials)
  private val PROCESS = txt(R.string.talos_file_process)
  private val DEVICE = txt(R.string.talos_file_device)
  private val MEMORY = txt(R.string.talos_file_memory)
  private val DESCRIPTOR = txt(R.string.talos_file_descriptor)

  /** Credentials wherever they appear in a path, so a view of the root under `/proc/1/root` is covered too. */
  private val SENSITIVE_TREES =
    listOf(
      listOf("system", "secrets") to SECRETS,
      listOf("system", "state") to CONFIG,
      listOf("var", "lib", "etcd") to txt(R.string.talos_file_etcd),
      listOf("var", "lib", "kubelet", "pki") to SECRETS,
      listOf("etc", "kubernetes", "pki") to SECRETS,
    )

  /** `kubernetes.io~projected` volumes hold service account tokens. */
  private val SENSITIVE_SEGMENTS = setOf("pki", "kubernetes.io~projected")
  private val SENSITIVE_EXTENSIONS = listOf(".key", ".p12", ".pfx", ".jks")
  private val SENSITIVE_NAMES =
    setOf("token", "admin.conf", "kubelet.conf", "controller-manager.conf", "scheduler.conf", "super-admin.conf", "id_rsa", "id_ed25519", "id_ecdsa", "id_dsa", ".netrc", "shadow")
  private val SENSITIVE_PROC = setOf("environ", "kmem", "root", "cwd", "exe", "fd", "map_files", "pagemap", "auxv")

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

  private fun segments(path: String) = normalize(path).lowercase().split('/').filter { it.isNotEmpty() }

  /** What follows the directory of a process or of one of its threads in [segments], or null when they name none. */
  private fun underProcess(segments: List<String>): List<String>? {
    if (segments.size < 2 || segments[0] != "proc") return null
    val rest = segments.drop(2)
    return if (rest.size >= 2 && rest[0] == "task") rest.drop(2) else rest
  }

  /** [segments] from the machine's root: a process's `root` or `cwd` may lead there, so `/proc/1/root/proc/kcore` is `/proc/kcore`. */
  private tailrec fun fromRoot(segments: List<String>): List<String> {
    val rest = underProcess(segments) ?: return segments
    return if (rest.firstOrNull() in ROOT_VIEWS) fromRoot(rest.drop(1)) else segments
  }

  /**
   * Why [path] is no file to read, or null when it may be one: what is under `/dev` is a device,
   * `/proc/kcore` and a process's `mem` are raw memory, and what is under its `fd` are open
   * descriptors.
   */
  fun refusal(path: String): Txt? {
    val segments = fromRoot(segments(path))
    if (segments.firstOrNull() == "dev") return DEVICE
    if (segments == KCORE) return MEMORY
    val process = underProcess(segments) ?: return null
    return when {
      process == MEM -> MEMORY
      process.size >= 2 && process[0] == "fd" -> DESCRIPTOR
      else -> null
    }
  }

  /**
   * Why what is at [path] counts as credentials, or null when its name says nothing of the
   * kind: it then opens, downloads and shares only after the device unlock.
   */
  fun credentials(path: String): Txt? {
    val segments = segments(path)
    SENSITIVE_TREES.forEach { (tree, why) -> if (segments.windowed(tree.size).any { it == tree }) return why }
    if (segments.any { "secret" in it || it in SENSITIVE_SEGMENTS }) return SECRETS
    if (segments.firstOrNull() == "proc" && segments.drop(1).any { it in SENSITIVE_PROC }) return PROCESS
    val name = segments.lastOrNull() ?: return null
    if (SENSITIVE_EXTENSIONS.any { name.endsWith(it) }) return SECRETS
    if (name in SENSITIVE_NAMES || "kubeconfig" in name || "talosconfig" in name) return CREDENTIALS
    return null
  }

  /** [path] normalized, ready to be asked for. Throws [TalosFileRefused] when it is no file to read. */
  fun admit(path: String): String {
    val normal = normalize(path)
    refusal(normal)?.let { throw TalosFileRefused(normal, it) }
    return normal
  }

  /**
   * Why [text], read from a file whose name said nothing, holds credentials all the same, or
   * null when it does not: a key, a machine configuration, a kubeconfig or a registry login
   * under a name the path rules did not catch.
   */
  fun contentCredentials(text: String): Txt? = Scanner().apply { feed(text) }.finish()

  /**
   * The rules of [contentCredentials] over a text that comes in pieces, a line at a time, so a
   * file of any size is judged whole without being held. What it found only grows: once
   * [found] answers, it answers the same to the end.
   */
  class Scanner {
    private val carry = StringBuilder()
    private var privateKey = false
    private var machine = false
    private var cluster = false
    private var v1alpha1 = false
    private var clusters = false
    private var users = false
    private var credentialKey = false
    private var tomlCredential = false

    fun feed(text: String) {
      carry.append(text)
      var start = 0
      while (true) {
        val nl = carry.indexOf("\n", start)
        if (nl < 0) break
        line(carry.substring(start, nl))
        start = nl + 1
      }
      carry.delete(0, start)
      // A line without an end is judged in pieces that overlap, so a marker cut in two is still met.
      if (carry.length > MAX_LINE) {
        line(carry.toString())
        carry.delete(0, carry.length - OVERLAP)
      }
    }

    private fun line(line: String) {
      if ("PRIVATE KEY-----" in line) privateKey = true
      if ("version: v1alpha1" in line) v1alpha1 = true
      if ("clusters:" in line) clusters = true
      if ("users:" in line) users = true
      if (MACHINE_KEY.matches(line)) machine = true
      if (CLUSTER_KEY.matches(line)) cluster = true
      if (CREDENTIAL_KEY.containsMatchIn(line)) credentialKey = true
      if (TOML_CREDENTIAL.containsMatchIn(line)) tomlCredential = true
    }

    /** Why what was fed so far holds credentials, without its last, unfinished line. */
    fun found(): Txt? =
      when {
        privateKey -> txt(R.string.talos_file_private_key)
        machine && (cluster || v1alpha1) -> CONFIG
        clusters && users && credentialKey -> CREDENTIALS
        tomlCredential -> CREDENTIALS
        else -> null
      }

    /** Why the whole text holds credentials, its last line included. */
    fun finish(): Txt? {
      if (carry.isNotEmpty()) {
        line(carry.toString())
        carry.clear()
      }
      return found()
    }
  }

  /**
   * What the file at [path] may do, [kind] being what its name or its first bytes say it is.
   * What is no file, or a link that leads to one ([target]), gets nothing. A path that names
   * credentials, or a link to one, keeps every action, and each of them, the preview
   * included, first takes the device unlock. Any other text is judged whole by [Scanner] as it
   * leaves, whatever its size, so it needs no unlock until that finds something. An image or
   * other bytes cannot be judged: they leave the phone only once the device unlock confirmed
   * it. An image previews without it, since a preview stays on the screen.
   */
  fun actions(path: String, kind: FileKind, target: String? = null): FileActions {
    if (refusal(path) != null || target?.let(::refusal) != null) return FileActions.NONE
    val credentials = credentials(path) ?: target?.let(::credentials)
    return FileActions(preview = kind != FileKind.BINARY, export = true, unlock = kind != FileKind.TEXT || credentials != null, credentials = credentials)
  }

  /** Whether a file received as [received] still needs the unlock that [asked] says was or was not given. */
  fun unlockAfter(received: Received, asked: Boolean): Boolean = !received.text && !asked && received.credentials == null

  private val ROOT_VIEWS = setOf("root", "cwd")
  private val KCORE = listOf("proc", "kcore")
  private val MEM = listOf("mem")
  private const val MAX_LINE = 64 * 1024
  private const val OVERLAP = 64
  private val MACHINE_KEY = Regex("^machine:\\s*$")
  private val CLUSTER_KEY = Regex("^cluster:\\s*$")
  private val CREDENTIAL_KEY = Regex("^\\s*(client-key-data|token|password):\\s*\\S")

  /** Registry logins in a containerd configuration. */
  private val TOML_CREDENTIAL = Regex("(?i)^\\s*(password|identitytoken|auth)\\s*=\\s*[\"']")
}
