package casa.nerds.lookout.ui.machines

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.talos.TalosFleet
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.ui.components.collectOnPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How long a row stands before its type is read: typing passes over types nobody asked for. */
private const val SETTLE = 500L

/**
 * How many resources of the type [id] [TalosFleetScreen] lists under [filter], from the reads that
 * screen shows, so opening it reads nothing again. Null until every machine answered, for a type
 * that holds secrets (it is read only after the device unlock), and past [MAX_MACHINES] machines,
 * which that screen does not read at once.
 */
@Composable
fun talosCount(id: String, filter: String): Int? {
  var settled by remember(id) { mutableStateOf(false) }
  LaunchedEffect(id) {
    delay(SETTLE)
    settled = true
  }
  val data = rememberClusterData()
  val type = loaded(data?.talosCatalog).value?.find(id)
  val nodes = loaded(data?.nodes).value
  val machines = remember(nodes) { nodes?.let { Fleet.talosMachines(it) }.orEmpty().map { it.address.orEmpty() } }
  if (!settled || data == null || type == null || TalosGate.locked(type) != null || machines.size > MAX_MACHINES) return null
  val reads = remember(data, type, machines) { machines.map { it to data.talosFleetResources(it, type) } }
  val answers = reads.map { (address, read) -> key(address) { read.collectOnPage().value.let { l -> l.value.takeIf { l.error == null } } } }
  val count by produceState<Int?>(null, type, answers, filter) { value = withContext(Dispatchers.Default) { TalosFleet.count(type, answers, filter) } }
  return count
}
