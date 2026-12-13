package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.objects.Link

object AlertTargets {

  /** The kinds an alert label can name that have an object page, and whether they live in a namespace. */
  private val kinds =
    mapOf(
      "persistentvolumeclaim" to ("PersistentVolumeClaim" to true),
      "deployment" to ("Deployment" to true),
      "statefulset" to ("StatefulSet" to true),
      "daemonset" to ("DaemonSet" to true),
      "pod" to ("Pod" to true),
      "node" to ("Node" to false),
    )

  /** The page of the object [alert] names, or null when it names none that has one. */
  fun keyOf(alert: AmAlert): ObjectKey? {
    val name = alert.target ?: return null
    val (kind, namespaced) = kinds[alert.targetLabel] ?: return null
    if (!namespaced) return ObjectKey(kind, null, name)
    return alert.targetNamespace?.let { ObjectKey(kind, it, name) }
  }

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

  /** Every object [alert] names, as links to their pages; a namespaced one needs the alert's namespace. */
  fun objects(alert: AmAlert): List<Link> =
    named.mapNotNull { (label, word) ->
      val name = alert.subject(label) ?: return@mapNotNull null
      val (kind, namespaced) = kinds[label] ?: moreKinds.getValue(label)
      val namespace = if (namespaced) alert.targetNamespace ?: return@mapNotNull null else null
      Link(word, name, ObjectKey(kind, namespace, name))
    }

  /** [text] when it is a web address a browser opens, else null. */
  fun webUrl(text: String?): String? = text?.trim()?.takeIf { WEB.matches(it) }

  private val WEB = Regex("""https?://[^\s/]\S*""", RegexOption.IGNORE_CASE)

  /** How many of [alerts] fire, neither silenced nor inhibited, about the object at [key]. */
  fun firingFor(alerts: List<AmAlert>, key: ObjectKey): Int =
    alerts.count { a -> a.firing && keyOf(a)?.let { it.kind == key.kind && it.namespace == key.namespace && it.name == key.name } == true }

  fun firingAbout(alerts: List<AmAlert>, key: ObjectKey): List<AmAlert> =
    alerts.filter { a -> a.firing && keyOf(a)?.let { it.kind == key.kind && it.namespace == key.namespace && it.name == key.name } == true }
}

/**
 * How many firing alerts name the object at [key], 0 when no Alertmanager is in use. The alerts
 * are the shared list, kept read while this is shown.
 */
@Composable
fun rememberFiringAlerts(key: ObjectKey): Int {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  if (found.orEmpty().none { it.kind == IntegrationKind.ALERTMANAGER && it.id !in disabled }) return 0
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return 0
  val loaded by app.data(cluster).alerts.collectOnPage()
  val alerts = loaded.value?.second ?: return 0
  return remember(alerts, key) { AlertTargets.firingFor(alerts, key) }
}

/** The firing alerts that name the object at [key], empty when no Alertmanager is in use (design study AL1). */
@Composable
fun rememberAlertsAbout(key: ObjectKey): List<AmAlert> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  if (found.orEmpty().none { it.kind == IntegrationKind.ALERTMANAGER && it.id !in disabled }) return emptyList()
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return emptyList()
  val loaded by app.data(cluster).alerts.collectOnPage()
  val alerts = loaded.value?.second ?: return emptyList()
  return remember(alerts, key) { AlertTargets.firingAbout(alerts, key) }
}
