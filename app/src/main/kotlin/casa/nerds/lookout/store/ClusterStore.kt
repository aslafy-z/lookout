package casa.nerds.lookout.store

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import android.content.Context
import android.content.SharedPreferences
import casa.nerds.lookout.cloud.CloudProvider
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.CertificateEnd
import casa.nerds.lookout.kube.ConfigException
import casa.nerds.lookout.kube.KubeWay
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.ExecPluginException
import casa.nerds.lookout.kube.Impersonation
import casa.nerds.lookout.kube.KubeconfigException
import casa.nerds.lookout.kube.ResolvedContext
import casa.nerds.lookout.kube.ServerAddress
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** A kubeconfig context the user imported, addressed by the file it came from. */
data class StoredCluster(
  val fileId: String,
  val context: String,
  val server: String?,
  /** What keeps the context from opening, with its line in the file when known. */
  val problem: Txt?,
  /** What to do about [problem], in one sentence. */
  val fix: Txt? = null,
  /** The program of an exec plugin a phone cannot run, nor Lookout do in its place, when that is the [problem]: an identity of its own is the way in. */
  val execProgram: String? = null,
  /** The OpenID Connect issuer this context signs in at, when it does. */
  val oidcIssuer: String? = null,
  /** The cloud this context signs in at in place of its exec plugin, when it does. */
  val cloud: CloudProvider? = null,
  /** How its kubeconfig has it reached; null for a context that cannot be opened, and for the demo. */
  val way: KubeWay? = null,
  /** When the client certificate or the token of the kubeconfig ends, for a context that signs in with one that tells it. */
  val ends: CertificateEnd? = null,
  /** Who the kubeconfig's user acts as (`as`, `as-groups`, `as-uid`, `as-user-extra`): the Act as setting until the person changes it. */
  val kubeconfigActAs: Impersonation = Impersonation.NONE,
  /** The server its kubeconfig names, known for a context with a [problem] too; [server] is another one when the person gave it. */
  val address: String? = server,
  /** The namespaces its kubeconfig names for the same server and user ([Kubeconfig.namespacesBeside]). */
  val namespacesBeside: List<String> = emptyList(),
) {
  /** True when [problem] is an exec plugin Lookout does not know. */
  val execPlugin: Boolean
    get() = execProgram != null

  /** True when it takes a sign-in, at a cloud or an issuer, before it opens. */
  val signsIn: Boolean
    get() = cloud != null || oidcIssuer != null

  /** True when the person gave it another address than its kubeconfig's. */
  val moved: Boolean
    get() = server != null && server != address

  /** True when its address is the device itself, which only a tunnel on it makes right, and no proxy takes it elsewhere. */
  val here: Boolean
    get() = way?.proxy == null && server?.let(ServerAddress::here) == true

  /** Stable id for what is kept per cluster: recents, pins, integrations, Talos pairing. */
  val key: String
    get() = "$fileId/$context"

  /** The demo cluster, held in the app: read-only, with no server and no network. */
  val demo: Boolean
    get() = fileId == ClusterStore.DEMO_FILE
}

/** A stored kubeconfig file Lookout cannot open: it stays on the phone, unlisted among the clusters, until removed. */
data class UnreadableFile(
  val fileId: String,
  val why: Why,
  /** When it was stored, in milliseconds since the epoch. */
  val stored: Long,
) {
  enum class Why(@param:StringRes val reason: Int) {
    /** The box does not open: the key that sealed it is gone (a restore to another phone, a reset) or the file is damaged. */
    SEALED(R.string.cluster_unreadable_sealed),

    /** It opens, but does not read as a kubeconfig with a context. */
    NOT_KUBECONFIG(R.string.cluster_unreadable_not_kubeconfig),
  }
}

/**
 * Imported kubeconfigs, encrypted at rest, and which context is in use. The files are kept in
 * [dir], sealed by [box]; the selection, the read-only set, the added namespaces, the names, the
 * colors, the addresses given and who each cluster acts as in [prefs].
 */
class ClusterStore internal constructor(private val dir: File, private val prefs: SharedPreferences, private val box: SecretBox) {

  constructor(context: Context, box: SecretBox = KeystoreBox()) : this(File(context.filesDir, "kubeconfigs"), context.getSharedPreferences("clusters", Context.MODE_PRIVATE), box)

  init {
    dir.mkdirs()
  }

  private val _clusters = MutableStateFlow<List<StoredCluster>>(emptyList())
  val clusters: StateFlow<List<StoredCluster>> = _clusters.asStateFlow()

  private val _unreadable = MutableStateFlow<List<UnreadableFile>>(emptyList())

  /** The stored files that cannot be opened, to remove. */
  val unreadable: StateFlow<List<UnreadableFile>> = _unreadable.asStateFlow()

  private val _selected = MutableStateFlow<StoredCluster?>(null)
  val selected: StateFlow<StoredCluster?> = _selected.asStateFlow()

  private val _readOnly = MutableStateFlow<Set<String>>(prefs.getStringSet(KEY_READ_ONLY, null).orEmpty().toSet())

  /** Keys of the clusters set read-only: Lookout sends those no change and opens no shell in them. */
  val readOnly: StateFlow<Set<String>> = _readOnly.asStateFlow()

  private val _namespaces = MutableStateFlow(namespacesUnder(KEY_NAMESPACES))

  /**
   * The namespaces the person added to each cluster, by its key: read, after the one of the
   * kubeconfig context, when the credentials cannot list across the cluster.
   */
  val namespaces: StateFlow<Map<String, List<String>>> = _namespaces.asStateFlow()

  /** Keeps [namespaces] for the cluster [clusterKey], in the order given. */
  fun setNamespaces(clusterKey: String, namespaces: List<String>) = keepNamespaces(_namespaces, KEY_NAMESPACES, clusterKey, namespaces)

  private val _namedNamespaces = MutableStateFlow(namespacesUnder(KEY_NAMED_NAMESPACES))

  /** The namespaces the imports of each cluster named beside the one of its context, by its key: one it does not read was removed by hand. */
  val namedNamespaces: StateFlow<Map<String, List<String>>> = _namedNamespaces.asStateFlow()

  /**
   * An import names [namespaces] for the cluster [clusterKey]: it reads those from now on, but for the ones an
   * earlier import named, which it reads already unless the person removed them. Whether there was any to add.
   */
  fun takeNamespaces(clusterKey: String, namespaces: List<String>): Boolean {
    val named = _namedNamespaces.value[clusterKey].orEmpty()
    val new = namespaces - named.toSet()
    if (new.isEmpty()) return false
    keepNamespaces(_namedNamespaces, KEY_NAMED_NAMESPACES, clusterKey, named + new)
    setNamespaces(clusterKey, _namespaces.value[clusterKey].orEmpty() + new)
    return true
  }

  private fun namespacesUnder(prefix: String): Map<String, List<String>> =
    prefs.all.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }.mapValues { (it.value as? String).orEmpty().split(',').filter(String::isNotEmpty) }

  private fun keepNamespaces(held: MutableStateFlow<Map<String, List<String>>>, prefix: String, clusterKey: String, namespaces: List<String>) {
    val kept = namespaces.distinct()
    prefs.edit().apply { if (kept.isEmpty()) remove(prefix + clusterKey) else putString(prefix + clusterKey, kept.joinToString(",")) }.apply()
    held.value = if (kept.isEmpty()) held.value - clusterKey else held.value + (clusterKey to kept)
  }

  private val _names = MutableStateFlow(prefs.all.mapNotNull { (k, v) -> if (k.startsWith(KEY_NAME) && v is String) k.removePrefix(KEY_NAME) to v else null }.toMap())

  /**
   * The names the person gave clusters, by key, shown in place of the context name. Kept here
   * only: the kubeconfig is never changed.
   */
  val names: StateFlow<Map<String, String>> = _names.asStateFlow()

  /** What [cluster] is called: the name the person gave it, else its context name. */
  fun nameOf(cluster: StoredCluster): String = _names.value[cluster.key] ?: cluster.context

  /** Gives the cluster [clusterKey] the name [name]; a blank or null name goes back to the context name. */
  fun setName(clusterKey: String, name: String?) {
    val kept = name?.trim()?.takeIf { it.isNotEmpty() && it != clusterKey.substringAfter('/') }
    prefs.edit().apply { if (kept == null) remove(KEY_NAME + clusterKey) else putString(KEY_NAME + clusterKey, kept) }.apply()
    _names.value = if (kept == null) _names.value - clusterKey else _names.value + (clusterKey to kept)
  }

  private val _colors = MutableStateFlow(prefs.all.mapNotNull { (k, v) -> if (k.startsWith(KEY_COLOR) && v is String) ClusterColor.of(v)?.let { k.removePrefix(KEY_COLOR) to it } else null }.toMap())

  /** The colors the person gave clusters, by key. A cluster without one carries no mark. */
  val colors: StateFlow<Map<String, ClusterColor>> = _colors.asStateFlow()

  /** Gives the cluster [clusterKey] the color [color]; null takes it away. */
  fun setColor(clusterKey: String, color: ClusterColor?) {
    prefs.edit().apply { if (color == null) remove(KEY_COLOR + clusterKey) else putString(KEY_COLOR + clusterKey, color.id) }.apply()
    _colors.value = if (color == null) _colors.value - clusterKey else _colors.value + (clusterKey to color)
  }

  private val _actAs =
    MutableStateFlow(prefs.all.mapNotNull { (k, v) -> if (k.startsWith(KEY_ACT_AS) && v is String) runCatching { Json.decodeFromString(Impersonation.serializer(), v) }.getOrNull()?.let { k.removePrefix(KEY_ACT_AS) to it } else null }.toMap())

  /**
   * Who the person set each cluster to act as, by key, in place of the kubeconfig's `as`
   * fields; an empty one acts as the credentials themselves. Kept here only: the kubeconfig is
   * never changed.
   */
  val actAs: StateFlow<Map<String, Impersonation>> = _actAs.asStateFlow()

  /** Who [cluster]'s calls act as: the person's setting, else the kubeconfig's as stored now, which an import may have changed since [cluster] was read. */
  fun actAsOf(cluster: StoredCluster): Impersonation = _actAs.value[cluster.key] ?: (_clusters.value.firstOrNull { it.key == cluster.key } ?: cluster).kubeconfigActAs

  /**
   * Sets who the cluster [clusterKey] acts as. Null, or what its kubeconfig says already, goes
   * back to the kubeconfig's `as` fields.
   */
  fun setActAs(clusterKey: String, impersonation: Impersonation?) {
    val kubeconfig = _clusters.value.firstOrNull { it.key == clusterKey }?.kubeconfigActAs ?: Impersonation.NONE
    val kept = impersonation?.cleaned()?.takeIf { it != kubeconfig }
    prefs.edit().apply { if (kept == null) remove(KEY_ACT_AS + clusterKey) else putString(KEY_ACT_AS + clusterKey, Json.encodeToString(Impersonation.serializer(), kept)) }.apply()
    _actAs.value = if (kept == null) _actAs.value - clusterKey else _actAs.value + (clusterKey to kept)
  }

  private val _servers = MutableStateFlow(prefs.all.mapNotNull { (k, v) -> if (k.startsWith(KEY_SERVER) && v is String) k.removePrefix(KEY_SERVER) to v else null }.toMap())

  /**
   * Has the cluster [clusterKey] reached at [address] in place of the `server` of its
   * kubeconfig, which is never changed. Null, or what the kubeconfig says, goes back to it.
   */
  suspend fun setServer(clusterKey: String, address: String?) =
    withContext(Dispatchers.IO) {
      val written = _clusters.value.firstOrNull { it.key == clusterKey }?.address
      keepServer(clusterKey, address?.let(ServerAddress::typed)?.takeIf { it != written })
      refresh()
    }

  private fun keepServer(clusterKey: String, address: String?) {
    prefs.edit().apply { if (address == null) remove(KEY_SERVER + clusterKey) else putString(KEY_SERVER + clusterKey, address) }.apply()
    _servers.value = if (address == null) _servers.value - clusterKey else _servers.value + (clusterKey to address)
  }

  private val loaded = CompletableDeferred<Unit>()

  suspend fun load() =
    withContext(Dispatchers.IO) {
      refresh()
      loaded.complete(Unit)
    }

  /** Waits for the stored configs to be read at start-up, so screens never see a false "none". */
  suspend fun awaitLoaded() = loaded.await()

  /**
   * Validates and stores [text]; returns the clusters it added, [readOnly] when asked, and those it gave
   * new credentials to. Selects one if none or the demo is in use. A
   * context stored already for the same server takes its new credentials where it is, whatever
   * else either file holds ([KubeImport]), so what is kept per cluster stays. One stored for
   * another server under the name of a read-only cluster starts read-only: it may be that cluster, moved.
   */
  suspend fun import(text: String, readOnly: Boolean = false): List<StoredCluster> =
    withContext(Dispatchers.IO) {
      val config = Kubeconfig.parse(text)
      if (config.contexts.isEmpty()) throw KubeconfigException(txt(R.string.kubeconfig_no_context), fix = txt(R.string.kubeconfig_fix_export))
      val plan = KubeImport.plan(_clusters.value, config.servers, config.ways)
      // Every text is made before any is written: a file that cannot be read again leaves all as they are.
      val own = UUID.randomUUID().toString()
      val written =
        plan.taken.mapValues { (id, names) -> Kubeconfig.taking(open(id), text, if (id == plan.home) names + plan.added else names) } +
          (if (plan.added.isNotEmpty() && plan.home == null) mapOf(own to Kubeconfig.keeping(text, plan.added)) else emptyMap())
      written.forEach { (id, kept) -> File(dir, "$id.enc").writeWhole(box.seal(kept.toByteArray())) }
      // Before the list has them, so none is writable for a moment.
      val guarded = if (readOnly) plan.added else plan.namesakes.filterValues { same -> same.any { it.key in _readOnly.value } }.keys
      if (guarded.isNotEmpty()) keepReadOnly(_readOnly.value + guarded.map { "${plan.home ?: own}/$it" })
      refresh()
      // An imported cluster takes over from the demo in use.
      if (_selected.value?.demo != false) {
        // current-context when it opens, else the first context of the file that does.
        val usable = _clusters.value.filter { it.fileId in written && it.context in config.servers && it.problem == null }
        (usable.firstOrNull { it.context == config.currentContext } ?: usable.firstOrNull())?.let(::select)
      }
      _clusters.value.filter { plan.takes(it) || (it.fileId == (plan.home ?: own) && it.context in plan.added) }
    }

  /** Adds the demo cluster, if it is not there yet, and puts it in use. */
  suspend fun addDemo() =
    withContext(Dispatchers.IO) {
      prefs.edit().putBoolean(KEY_DEMO, true).apply()
      refresh()
      _clusters.value.firstOrNull { it.demo }?.let(::select)
    }

  fun select(cluster: StoredCluster) {
    prefs.edit().putString(KEY_SELECTED, cluster.key).apply()
    _selected.value = cluster
  }

  fun setReadOnly(clusterKey: String, readOnly: Boolean) = keepReadOnly(if (readOnly) _readOnly.value + clusterKey else _readOnly.value - clusterKey)

  private fun keepReadOnly(keys: Set<String>) {
    prefs.edit().putStringSet(KEY_READ_ONLY, keys).apply()
    _readOnly.value = keys
  }

  /**
   * Deletes the kubeconfig file [fileId] (all its contexts); returns their keys. Another cluster
   * takes over if the selected one went. The contexts of an [unreadable] file are not known: the
   * keys returned are those kept here under its id.
   */
  suspend fun remove(fileId: String): List<String> =
    withContext(Dispatchers.IO) {
      val listed = _clusters.value.filter { it.fileId == fileId }.map { it.key }
      val kept = (_readOnly.value + _namespaces.value.keys + _namedNamespaces.value.keys + _names.value.keys + _colors.value.keys + _actAs.value.keys + _servers.value.keys).filter { it.startsWith("$fileId/") }
      val gone = (listed + kept).distinct()
      if (fileId == DEMO_FILE) prefs.edit().putBoolean(KEY_DEMO, false).apply() else File(dir, "$fileId.enc").deleteWhole()
      val wasSelected = _selected.value?.fileId == fileId
      if (wasSelected) prefs.edit().remove(KEY_SELECTED).apply()
      keepReadOnly(_readOnly.value - gone.toSet())
      gone.forEach {
        setNamespaces(it, emptyList())
        keepNamespaces(_namedNamespaces, KEY_NAMED_NAMESPACES, it, emptyList())
        setName(it, null)
        setColor(it, null)
        setActAs(it, null)
        keepServer(it, null)
      }
      refresh()
      if (wasSelected) _clusters.value.firstOrNull { it.problem == null }?.let(::select)
      gone
    }

  suspend fun resolve(cluster: StoredCluster): ResolvedContext =
    withContext(Dispatchers.IO) {
      val written = read(cluster.fileId).resolve(cluster.context)
      _servers.value[cluster.key]?.let(written::movedTo) ?: written
    }

  private fun read(fileId: String): Kubeconfig = Kubeconfig.parse(open(fileId))

  /** The text of the stored file [fileId]. */
  private fun open(fileId: String): String = box.open(File(dir, "$fileId.enc").readBytes()).decodeToString()

  private fun refresh() {
    val unreadable = mutableListOf<UnreadableFile>()
    val all =
      dir.listFiles { f -> f.name.endsWith(".enc") }.orEmpty().sortedBy { it.lastModified() }.flatMap { file ->
        val id = file.name.removeSuffix(".enc")
        val opened = runCatching { box.open(file.readBytes()) }.getOrNull()
        val config = opened?.let { runCatching { Kubeconfig.parse(it.decodeToString()) }.getOrNull() }?.takeIf { it.contexts.isNotEmpty() }
        if (config == null) {
          unreadable += UnreadableFile(id, if (opened == null) UnreadableFile.Why.SEALED else UnreadableFile.Why.NOT_KUBECONFIG, file.lastModified())
          return@flatMap emptyList()
        }
        config.contexts.map { named ->
          val resolved = runCatching { config.resolve(named.name) }
          val failure = resolved.exceptionOrNull()
          StoredCluster(
            fileId = id,
            context = named.name,
            server = resolved.getOrNull()?.let { _servers.value["$id/${named.name}"] ?: it.server },
            problem = (failure as? ConfigException)?.what ?: failure?.txt(),
            fix = (failure as? ConfigException)?.fix,
            execProgram = (resolved.exceptionOrNull() as? ExecPluginException)?.program,
            oidcIssuer = (resolved.getOrNull()?.auth as? Auth.Oidc)?.config?.issuer,
            cloud = (resolved.getOrNull()?.auth as? Auth.Cloud)?.plugin?.provider,
            way = resolved.getOrNull()?.let(KubeWay::of),
            ends = CertificateEnd.of(resolved.getOrNull()?.auth),
            kubeconfigActAs = resolved.getOrNull()?.impersonation ?: Impersonation.NONE,
            address = config.servers[named.name],
            namespacesBeside = config.namespacesBeside(named.name),
          )
        }
      } + listOfNotNull(StoredCluster(DEMO_FILE, DEMO_CONTEXT, server = null, problem = null).takeIf { prefs.getBoolean(KEY_DEMO, false) })
    _clusters.value = all
    _unreadable.value = unreadable
    val wanted = prefs.getString(KEY_SELECTED, null)
    _selected.value = all.firstOrNull { it.key == wanted }
  }

  companion object {
    /** The file id of the demo cluster, which has no file: no kubeconfig is ever stored under it, their ids are UUIDs. */
    const val DEMO_FILE = "demo"
    const val DEMO_CONTEXT = "lookout-demo"

    private const val KEY_DEMO = "demo"
    private const val KEY_SELECTED = "selected"
    private const val KEY_READ_ONLY = "read_only"

    /** Followed by a cluster's key: its added namespaces, joined by commas, which no namespace name holds. */
    private const val KEY_NAMESPACES = "namespaces|"

    /** Followed by a cluster's key: the namespaces its imports named, joined the same way. */
    private const val KEY_NAMED_NAMESPACES = "named_namespaces|"

    /** Followed by a cluster's key: the address the person gave it. */
    private const val KEY_SERVER = "server|"

    /** Followed by a cluster's key: the name the person gave it. */
    private const val KEY_NAME = "name|"

    /** The color of a cluster, by key after the bar: its [ClusterColor.id]. */
    private const val KEY_COLOR = "color|"

    /** Followed by a cluster's key: who it acts as, an [Impersonation] as JSON. */
    private const val KEY_ACT_AS = "act_as|"
  }
}
