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
import casa.nerds.lookout.kube.GoneWays
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.objects.Link
import java.time.Duration
import java.time.Instant

/** What an alert links to: the objects it names, and the web addresses it carries. */
object AlertTargets {

  /** The labels that name an object with a page, in the order their chips show, each with its chip's word. */
  private val named =
    listOf(
      "namespace" to txt(R.string.link_ns),
      "persistentvolumeclaim" to txt(R.string.link_claim),
      "deployment" to txt(R.string.link_deployment),
      "statefulset" to txt(R.string.link_statefulset),
      "daemonset" to txt(R.string.link_daemonset),
      "cronjob" to txt(R.string.link_cronjob),
      "job_name" to txt(R.string.link_job),
      "horizontalpodautoscaler" to txt(R.string.guard_autoscaler),
      "poddisruptionbudget" to txt(R.string.guard_budget),
      "resourcequota" to txt(R.string.link_quota),
      "persistentvolume" to txt(R.string.link_volume),
      "pod" to txt(R.string.link_pod),
      "node" to txt(R.string.link_node),
      "service" to txt(R.string.link_svc),
    )

  /**
   * Every object [alert] names, as links to their pages; a namespaced one needs the alert's namespace. The machine
   * among [nodes] that it names only by the `instance` it was read from comes first, then the custom resource it is about.
   * The pod and the Service of the exporter that measured another object are none of them, nor is its namespace when that
   * object lives in none. None for an alert of another cluster.
   */
  fun objects(alert: AmAlert, nodes: List<KubeNode> = emptyList()): List<Link> {
    if (alert.elsewhere != null) return emptyList()
    val machine = alert.machine?.let { host -> nodes.firstOrNull { it.metadata.name == host || it.address == host } }
    val custom = alert.custom?.let { (kind, _) -> AlertObjects.keyOf(alert)?.let { Link(raw(kind.lowercase()), it.name, it) } }
    val links =
      named.mapNotNull { (label, word) ->
        val leftOut =
          when (label) {
            "pod" -> exporters(alert)
            "namespace" -> exporters(alert) && AlertObjects.kinds[alert.targetLabel]?.second == false
            "service" -> alert.targetLabel != label
            else -> false
          }
        if (leftOut) return@mapNotNull null
        val name = alert.subject(label) ?: return@mapNotNull null
        val (kind, namespaced) = AlertObjects.kinds.getValue(label)
        val namespace = if (namespaced) alert.targetNamespace ?: return@mapNotNull null else null
        Link(word, name, ObjectKey(kind, namespace, name))
      }
    return (listOfNotNull(machine?.metadata?.name?.let { Link(txt(R.string.link_node), it, ObjectKey("Node", null, it)) }, custom) + links).distinctBy { it.target }
  }

  /** Whether the `pod` of [alert] is the exporter it was read from, by its own name or by its scrape job, while another label names the object. */
  private fun exporters(alert: AmAlert): Boolean {
    if (alert.targetLabel == "pod") return false
    val job = alert.labels["job"]?.substringAfterLast('/')?.ifEmpty { null }
    return alert.measured || job != null && alert.subject("pod").orEmpty().contains(job)
  }

  /** The kinds with a log of their own, the narrowest first. */
  private val LOGGED = listOf("Pod", "Job", "Deployment", "StatefulSet", "DaemonSet")

  /** What is kept of a log after an alert started, to read what came next too. */
  private val AFTER = Duration.ofMinutes(5)

  /**
   * The log of what [alert] is about: the pod it names, or the workload of that pod once [pods]
   * holds it no longer, else the workload it names. It opens on what the log store kept up to
   * [AFTER] past the start of the alert, or on the live log when that is still to come at [now].
   * Null for an alert about nothing that logs.
   */
  fun log(alert: AmAlert, pods: List<PodSummary>?, now: Instant): LogsKey? {
    val key = objects(alert).mapNotNull { it.target as? ObjectKey }.filter { it.group == null && it.kind in LOGGED }.minByOrNull { LOGGED.indexOf(it.kind) } ?: return null
    val namespace = key.namespace ?: return null
    val until = alert.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.plus(AFTER)?.takeIf { it.isBefore(now) }?.epochSecond
    val opened = LogsKey(namespace, key.name, kind = key.kind, history = until != null, until = until)
    if (key.kind != "Pod") return opened
    val held = pods?.firstOrNull { it.namespace == namespace && it.name == key.name }
    val maker = if (pods == null || held != null) null else GoneWays.workload(namespace, key.name, pods.filter { it.namespace == namespace }.map { it.asPod() })?.takeIf { it.kind in LOGGED }
    return opened.copy(name = maker?.name ?: key.name, kind = maker?.kind ?: key.kind, container = alert.container, previous = held?.shownStatus == PodSummary.CRASH_LOOP)
  }

  /** The annotation of [alert] told under its summary. */
  private fun detail(alert: AmAlert): String = if ("description" in alert.annotations) "description" else "message"

  /** What [alert] says at length, under its summary. */
  fun description(alert: AmAlert): String? = alert.annotations[detail(alert)]

  /** The annotations of [alert] the page tells nowhere else: neither its summary and description, nor the runbook a button opens. */
  fun annotations(alert: AmAlert): Map<String, String> =
    alert.annotations.filterKeys { it != "summary" && it != detail(alert) && (it != RUNBOOK || runbook(alert) == null) }.toSortedMap()

  /** The labels of [alert] the page tells nowhere else: neither its name, which is the title, nor its severity. */
  fun labels(alert: AmAlert): Map<String, String> = alert.labels.filterKeys { it != "alertname" && it != "severity" }.toSortedMap()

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
 * The alerts about the object at [key] ([AlertObjects.about]), the silenced ones last, none when no Alertmanager is in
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
  return remember(alerts, key, hosts) { AlertObjects.about(alerts, key, hosts) + AlertObjects.silenced(alerts, key, hosts) }
}
