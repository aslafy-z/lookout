package casa.nerds.lookout.ui.onboarding

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.kube.Access
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.ExecPluginException
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.ServerAddress
import casa.nerds.lookout.store.ClusterColor
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.launch

/** The pages of the first run, in order. */
enum class FirstRunStep {
  WELCOME,
  SOURCE,
  FOUND,
  ADDED;

  /** The page one back, null where there is none. Once clusters are [added], another kubeconfig goes back to them. */
  fun back(added: Boolean): FirstRunStep? =
    when (this) {
      FOUND -> SOURCE
      SOURCE -> if (added) ADDED else WELCOME
      WELCOME, ADDED -> null
    }
}

/**
 * A context of the kubeconfig before it is stored: whether it is added, and the name, the address
 * and the color it takes then. [execProgram] is the exec plugin that keeps it out, one this device cannot run.
 *
 * Contexts that differ by their [namespace] only, one person's way in to one cluster, are one row:
 * it is stored as the context of its [line], and reads the [namespaces] of all of them ([contexts]).
 */
@Stable
class FoundCluster(val line: ConfigPreview.Line, val auth: Auth?, val execProgram: String?, val namespace: String? = null, proposed: String = proposedName(line.name), val contexts: List<FoundCluster> = emptyList()) {
  /** Whether it can be added: one that cannot open says why in its place. */
  val opens: Boolean
    get() = line.problem == null

  var ticked by mutableStateOf(opens)
  var name by mutableStateOf(proposed)
  var color by mutableStateOf<ClusterColor?>(null)

  /** Where it is reached: what the kubeconfig says until the person writes another. */
  var address by mutableStateOf(line.where)

  /** The address the person gave in place of the kubeconfig's. */
  val given: String?
    get() = address.takeIf { it != line.where }

  /** Its host, when that is this device itself and no proxy takes it elsewhere: a kubeconfig written for the computer the cluster runs on. */
  val here: String?
    get() = address?.takeIf { line.way?.proxy == null && ServerAddress.here(it) }?.let(ServerAddress::host)

  /** The namespaces its [contexts] name, in the order of the file; empty for a context alone. */
  val namespaces: List<String>
    get() = contexts.mapNotNull { it.namespace }.filter(Access::isNamespaceName).distinct()

  companion object {
    /** The rows of [preview], given what is [stored]: a context already on this device stays the one its cluster goes by. */
    fun of(preview: ConfigPreview.Kube, stored: List<StoredCluster> = emptyList()): List<FoundCluster> {
      val config = Kubeconfig.parse(preview.text)
      val known = preview.plan(stored).known
      return preview.contexts
        .map { line ->
          val resolved = runCatching { config.resolve(line.name) }
          val context = resolved.getOrNull()
          // The way in: all that a context gives but its name and its namespace.
          (context?.copy(name = "", namespace = null) ?: line) to FoundCluster(line, context?.auth, (resolved.exceptionOrNull() as? ExecPluginException)?.program, context?.namespace)
        }
        .groupBy({ it.first }, { it.second })
        .values
        .flatMap { same -> joined(same, known, config)?.let(::listOf) ?: same }
        .also(::tellApart)
    }

    /** [same], the contexts of one way in, as one row; null when they do not differ by their namespace, or when several are on this device already. */
    private fun joined(same: List<FoundCluster>, known: Set<String>, config: Kubeconfig): FoundCluster? {
      if (same.map { it.namespace }.distinct().size < 2 || same.count { it.line.name in known } > 1) return null
      val whole = same.firstOrNull { it.namespace == null }
      val first = same.firstOrNull { it.line.name in known } ?: whole ?: same.firstOrNull { it.line.name == config.currentContext } ?: same.first()
      // A context for each namespace is named after it: the cluster has its own name in the file.
      val proposed = whole?.name ?: config.contexts.firstOrNull { it.name == first.line.name }?.let { proposedName(it.context.cluster) } ?: first.name
      return FoundCluster(first.line, first.auth, first.execProgram, first.namespace, proposed, same)
    }

    /** [rows] with a row for each context of [cluster]. */
    fun split(rows: List<FoundCluster>, cluster: FoundCluster): List<FoundCluster> = rows.flatMap { if (it === cluster) it.contexts else listOf(it) }.also(::tellApart)

    /** Rows that would have one name take the one of their context, which no other has. */
    private fun tellApart(rows: List<FoundCluster>) {
      do {
        val same = rows.groupBy { it.name }.values.filter { it.size > 1 }.flatten().filter { it.name != it.line.name }
        same.forEach { it.name = it.line.name }
      } while (same.isNotEmpty())
    }
  }
}

/** Has [cluster], just stored as [found], read the namespaces of its other contexts too, after those it reads already. */
internal fun readNamespaces(app: LookoutApplication, cluster: StoredCluster, found: FoundCluster) {
  val others = found.namespaces.filter { it != found.namespace }
  if (others.isEmpty()) return
  app.clusters.setNamespaces(cluster.key, app.clusters.namespaces.value[cluster.key].orEmpty() + others)
  // The one in use may have been read since it was stored. On the application's scope: the lists are read again even when the page closes meanwhile.
  if (app.clusters.selected.value?.key == cluster.key) app.appScope.launch { app.data(cluster).namespacesChanged() }
}

/** The name a context starts with: the cluster's own for an EKS ARN, a GKE context and `user@cluster`, else the context's. */
fun proposedName(context: String): String =
  when {
    context.startsWith("arn:aws:eks:") && "cluster/" in context -> context.substringAfterLast("cluster/")
    context.startsWith("gke_") && context.count { it == '_' } >= 3 -> context.substringAfterLast('_')
    context.count { it == '@' } == 1 && !context.endsWith('@') -> context.substringAfter('@')
    else -> context
  }

/** What the first run holds between its pages: the kubeconfig read, what is ticked in it, then the keys of the clusters added. */
class FirstRunViewModel(private val app: LookoutApplication) : ViewModel() {
  var step by mutableStateOf(FirstRunStep.WELCOME)
    private set

  var found by mutableStateOf<List<FoundCluster>>(emptyList())
    private set

  /** What is wrong with the file that keeps no cluster out of it. */
  var note by mutableStateOf<Txt?>(null)
    private set

  var readOnly by mutableStateOf(true)

  var added by mutableStateOf<List<String>>(emptyList())
    private set

  var busy by mutableStateOf(false)
    private set

  var failure by mutableStateOf<Txt?>(null)
    private set

  private var text: String? = null

  fun chooseSource() {
    step = FirstRunStep.SOURCE
  }

  /** Shows what the kubeconfig [preview] holds, wherever the first run was. */
  fun take(preview: ConfigPreview.Kube) {
    text = preview.text
    note = preview.note
    found = FoundCluster.of(preview, app.clusters.clusters.value)
    failure = null
    step = FirstRunStep.FOUND
  }

  /** Has each context of [cluster] added as a cluster of its own. */
  fun split(cluster: FoundCluster) {
    found = FoundCluster.split(found, cluster)
  }

  /** One page back; a kubeconfig that was not added is forgotten. */
  fun back() {
    step = step.back(added.isNotEmpty()) ?: return
    text = null
    found = emptyList()
  }

  /**
   * Stores the ticked clusters with their names, colors, addresses and the read-only switch. The one put in
   * use is one that opens without a sign-in, when there is one: the next page tries it.
   */
  fun add() {
    val config = text ?: return
    val ticked = found.filter { it.ticked }
    if (busy || ticked.isEmpty()) return
    busy = true
    failure = null
    viewModelScope.launch {
      try {
        val before = app.clusters.clusters.value.map { it.key }.toSet()
        val stored = app.importKubeconfig(Kubeconfig.keeping(config, ticked.map { it.line.name }.toSet()), readOnly)
        stored.forEach { cluster -> ticked.firstOrNull { it.line.name == cluster.context }?.let { readNamespaces(app, cluster, it) } }
        val fresh = stored.filter { it.key !in before }.ifEmpty { stored }
        // The next page has a Sign in button per cluster: no sheet asks over it.
        app.cloudToAsk.value = null
        fresh.forEach { cluster ->
          val chosen = ticked.firstOrNull { it.line.name == cluster.context } ?: return@forEach
          app.clusters.setName(cluster.key, chosen.name)
          app.clusters.setColor(cluster.key, chosen.color)
          app.clusters.setReadOnly(cluster.key, readOnly)
          chosen.given?.let { app.setServer(cluster, it) }
        }
        val keys = fresh.map { it.key }
        val settled = app.clusters.clusters.value.filter { it.key in keys }
        val inUse = app.clusters.selected.value
        if (inUse == null || inUse.key !in keys || inUse.signsIn) (settled.firstOrNull { !it.signsIn } ?: settled.firstOrNull())?.let(app.clusters::select)
        added = (added + keys).distinct()
        text = null
        found = emptyList()
        step = FirstRunStep.ADDED
      } catch (e: Exception) {
        failure = e.txt()
      }
      busy = false
    }
  }
}
