package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.MachineLinkKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.objects.ObjectScreen

/**
 * The machine a link names by its node. A link has the node's name only, and the Talos page is
 * reached by the node's address, so the node list is read first. A Talos node of a cluster with a
 * talosconfig paired gets its Talos page; any other node, and a name no node has, the Node page.
 */
@Composable
fun MachineLinkScreen(key: MachineLinkKey, onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  val nodes by data.nodes.state.collectAsStateWithLifecycle()
  val talos by produceState<Boolean?>(null, data) { value = data.hasTalos() }
  val list = nodes.value
  val paired = talos
  if (list == null || paired == null) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
      ScreenHeader(key.name, null, onBack, titleIsData = true)
      LoadContent(data.nodes) {}
    }
    return
  }
  val node = list.firstOrNull { it.metadata.name == key.name }
  val address = node?.internalIp
  if (paired && node?.runsTalos == true && address != null) {
    MachineScreen(MachineKey(address, key.name), onBack = onBack, navigate = navigate)
  } else {
    ObjectScreen(ObjectKey("Node", null, key.name), onBack = onBack, navigate = navigate, openTab = openTab)
  }
}
