package casa.nerds.lookout.ui.onboarding

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.ExecPluginException
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.ServerAddress
import casa.nerds.lookout.store.ClusterColor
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
 */
@Stable
class FoundCluster(val line: ConfigPreview.Line, val auth: Auth?, val execProgram: String?) {
  /** Whether it can be added: one that cannot open says why in its place. */
  val opens: Boolean
    get() = line.problem == null

  var ticked by mutableStateOf(opens)
  var name by mutableStateOf(proposedName(line.name))
  var color by mutableStateOf<ClusterColor?>(null)

  /** Where it is reached: what the kubeconfig says until the person writes another. */
  var address by mutableStateOf(line.where)

  /** The address the person gave in place of the kubeconfig's. */
  val given: String?
    get() = address.takeIf { it != line.where }

  /** Its host, when that is this device itself and no proxy takes it elsewhere: a kubeconfig written for the computer the cluster runs on. */
  val here: String?
    get() = address?.takeIf { line.way?.proxy == null && ServerAddress.here(it) }?.let(ServerAddress::host)

  companion object {
    fun of(preview: ConfigPreview.Kube): List<FoundCluster> {
      val config = Kubeconfig.parse(preview.text)
      return preview.contexts.map { line ->
        val resolved = runCatching { config.resolve(line.name) }
        FoundCluster(line, resolved.getOrNull()?.auth, (resolved.exceptionOrNull() as? ExecPluginException)?.program)
      }
    }
  }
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
    found = FoundCluster.of(preview)
    failure = null
    step = FirstRunStep.FOUND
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
