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

  /** Every object [alert] names, as links to their pages; a namespaced one needs the alert's namespace. None for an alert of another cluster. */
  fun objects(alert: AmAlert): List<Link> =
    named.takeIf { alert.elsewhere == null }.orEmpty().mapNotNull { (label, word) ->
      val name = alert.subject(label) ?: return@mapNotNull null
      val (kind, namespaced) = AlertObjects.kinds[label] ?: moreKinds.getValue(label)
      val namespace = if (namespaced) alert.targetNamespace ?: return@mapNotNull null else null
      Link(word, name, ObjectKey(kind, namespace, name))
    }

  /** [text] when it is a web address a browser opens, else null. */
  fun webUrl(text: String?): String? = text?.trim()?.takeIf { WEB.matches(it) }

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
