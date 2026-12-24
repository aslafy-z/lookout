package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.AlertObjects
import casa.nerds.lookout.integrations.AlertmanagerModule
import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.objects.Link

/** What an alert links to: the objects it names, and the web addresses it carries. */
object AlertTargets {

  /** The labels that name an object with a page, in the order their chips show, each with its chip's word. */
  private val named =
    listOf(
      "namespace" to txt(R.string.link_namespace),
      "persistentvolumeclaim" to txt(R.string.link_claim),
      "deployment" to txt(R.string.link_deployment),
      "statefulset" to txt(R.string.link_statefulset),
      "daemonset" to txt(R.string.link_daemonset),
      "cronjob" to txt(R.string.link_cronjob),
      "job_name" to txt(R.string.link_job),
      "pod" to txt(R.string.link_pod),
      "node" to txt(R.string.link_node),
    )

  private val moreKinds = mapOf("namespace" to ("Namespace" to false), "cronjob" to ("CronJob" to true), "job_name" to ("Job" to true))

  /**
   * Every object [alert] names, as links to their pages; a namespaced one needs the alert's namespace. The machine
   * among [nodes] that it names only by the `instance` it was read from comes first. None for an alert of another cluster.
   */
  fun objects(alert: AmAlert, nodes: List<KubeNode> = emptyList()): List<Link> {
    if (alert.elsewhere != null) return emptyList()
    val machine = alert.machine?.let { host -> nodes.firstOrNull { it.metadata.name == host || it.address == host } }
    val links =
      named.mapNotNull { (label, word) ->
        val name = alert.subject(label) ?: return@mapNotNull null
        val (kind, namespaced) = AlertObjects.kinds[label] ?: moreKinds.getValue(label)
        val namespace = if (namespaced) alert.targetNamespace ?: return@mapNotNull null else null
        Link(word, name, ObjectKey(kind, namespace, name))
      }
    return (listOfNotNull(machine?.metadata?.name?.let { Link(txt(R.string.link_node), it, ObjectKey("Node", null, it)) }) + links).distinctBy { it.target }
  }

  /** The annotation of [alert] told under its summary. */
  private fun detail(alert: AmAlert): String = if ("description" in alert.annotations) "description" else "message"

  /** What [alert] says at length, under its summary. */
  fun description(alert: AmAlert): String? = alert.annotations[detail(alert)]

  /** The annotations of [alert] the page tells nowhere else: neither its summary and description, nor the runbook a button opens. */
  fun annotations(alert: AmAlert): Map<String, String> =
    alert.annotations.filterKeys { it != "summary" && it != detail(alert) && (it != RUNBOOK || runbook(alert) == null) }.toSortedMap()

  /** The address of the runbook of [alert] a browser opens. */
  fun runbook(alert: AmAlert): String? = webUrl(alert.annotations[RUNBOOK])

  /** The addresses the buttons of the page open, to copy. */
  fun addresses(alert: AmAlert): List<PageCopy> =
    listOfNotNull(runbook(alert)?.let { PageCopy(txt(R.string.copy_runbook), it) }, webUrl(alert.generatorURL)?.let { PageCopy(txt(R.string.copy_generator), it) })

  /** [text] when it is a web address a browser opens, else null. */
  fun webUrl(text: String?): String? = text?.trim()?.takeIf { WEB.matches(it) }

  private const val RUNBOOK = "runbook_url"
  private val WEB = Regex("""https?://[^\s/]\S*""", RegexOption.IGNORE_CASE)
}

/**
 * The alerts about the object at [key] ([AlertObjects.about]), none when no Alertmanager is in
 * use; [hosts] are the names of a machine. They come from the shared list, kept read while this is shown.
 */
@Composable
fun rememberAlertsAbout(key: ObjectKey, hosts: Set<String> = emptySet()): List<AmAlert> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  if (found.orEmpty().none { it.kind == IntegrationKind.ALERTMANAGER && it.id !in disabled }) return emptyList()
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return emptyList()
  val loaded by app.data(cluster).alertsRead.collectOnPage()
  val alerts = loaded.value?.of(AlertmanagerModule)?.second ?: return emptyList()
  return remember(alerts, key, hosts) { AlertObjects.about(alerts, key, hosts) }
}
