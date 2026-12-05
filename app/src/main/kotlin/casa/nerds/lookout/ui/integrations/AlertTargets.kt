package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.ObjectKey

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

  /** How many of [alerts] fire, unsilenced, about the object at [key]. */
  fun firingFor(alerts: List<AmAlert>, key: ObjectKey): Int =
    alerts.count { a -> !a.silenced && keyOf(a)?.let { it.kind == key.kind && it.namespace == key.namespace && it.name == key.name } == true }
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
  val loaded by app.data(cluster).alerts.state.collectAsStateWithLifecycle()
  val alerts = loaded.value?.second ?: return 0
  return remember(alerts, key) { AlertTargets.firingFor(alerts, key) }
}
