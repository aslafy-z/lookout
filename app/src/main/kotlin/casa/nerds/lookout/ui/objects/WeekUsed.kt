package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.SharedStore
import casa.nerds.lookout.integrations.StoreCircuit
import casa.nerds.lookout.integrations.WeekUse
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.NamespaceDefaults
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.text
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * What [container] of a pod of [obj] used of [resource] in the last 7 days, for the number a
 * person is about to give it; nothing while that is not known, or without a metrics store known to
 * answer for this cluster alone, as pods are found by their names. [limit] is the memory limit as it
 * is typed: under what a pod used, it warns that the kernel may kill it there.
 */
@Composable
internal fun WeekUsed(obj: JsonObject, container: String, resource: String, limit: String?) {
  val use = weekUse(obj, container, resource) ?: return
  Text(
    stringResource(R.string.edit_resource_week, MetricWindow.length(use.over), ContainerResources.showUse(resource, use.average), ContainerResources.showUse(resource, use.most)),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  val given = limit?.let(ContainerResources::quantity) ?: return
  if (given < use.most) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp), size = 10.dp)
      Text(stringResource(R.string.edit_resource_under_peak), style = MaterialTheme.typography.bodyMedium)
    }
  }
}

/** What takes the place of a [limit] of [resource], or of a request, on a container of [obj] with its [own] resources; nothing for a pod, which is given it once, when it is made. */
@Composable
internal fun NamespaceDefault(obj: JsonObject, own: Map<String, String>, resource: String, limit: Boolean) {
  val namespace = obj.text("metadata", "namespace") ?: return
  if (ObjectEdits.pod(obj)) return
  val ranges =
    rememberRead("limit-ranges|$namespace", ClusterData.SLOW_POLL) { kube().raw(KubeClient.collection("/api/v1", "limitranges", namespace)).list("items").mapNotNull { it as? JsonObject } }
      ?.collectOnPage()
      ?.value
      ?.value
  val instead = NamespaceDefaults.instead(own, ranges.orEmpty(), resource, limit) ?: return
  Text(instead.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun weekUse(obj: JsonObject, container: String, resource: String): WeekUse? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val held by app.integrations.storeClusters.collectAsStateWithLifecycle()
  val store = SharedStore.own(rememberMetricsStore(), held) ?: return null
  val namespace = obj.text("metadata", "namespace") ?: return null
  val pods = WeekUse.podsOf(obj.text("kind").orEmpty(), obj.text("metadata", "name").orEmpty()) ?: return null
  val queries = WeekUse.queries(resource, namespace, pods, container) ?: return null
  return rememberRead("week-use|${StoreCircuit.key(store)}|${queries.most}", ClusterData.SLOW_POLL) {
      val prom = Prom(kube(), store)
      app.integrations.metricsCircuit.call(StoreCircuit.key(store)) {
        suspend fun ask(query: String) = prom.range(query, MetricWindow.WEEK.duration, points = WeekUse.HOURS).firstOrNull()?.points.orEmpty()
        coroutineScope {
          val average = async { ask(queries.average) }
          val most = async { ask(queries.most) }
          listOfNotNull(WeekUse.of(average.await(), most.await()))
        }
      }
    }
    ?.collectOnPage()
    ?.value
    ?.value
    ?.firstOrNull()
}
