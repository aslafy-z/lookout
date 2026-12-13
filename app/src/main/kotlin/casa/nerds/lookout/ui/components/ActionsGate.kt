package casa.nerds.lookout.ui.components

import casa.nerds.lookout.store.StoredCluster
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.data.ReachState
import casa.nerds.lookout.data.actionsOff
import casa.nerds.lookout.data.talosReadOff
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Why the actions that need [cluster] (the selected one by default) are off now
 * ([actionsOff]): it is set read-only, the phone is offline, or its API server does not answer.
 * Null while they are on; they come back the moment the network or the server does. [talos] for
 * an action through the Talos API, which the API server not answering leaves on.
 */
@Composable
fun rememberActionsOff(talos: Boolean = false, cluster: StoredCluster? = null): ActionsOff? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  val of = cluster ?: selected
  val reachFlow = remember(of?.key) { of?.let { app.data(it).reach.state } ?: MutableStateFlow<ReachState>(ReachState.Reachable) }
  val reach by reachFlow.collectAsStateWithLifecycle()
  return actionsOff(of?.key in readOnly, reach, talos)
}

/**
 * Why a read through the Talos API that changes nothing ([talosReadOff]: a machine's kernel log
 * and files, an etcd snapshot) is off now: only while the phone is offline.
 */
@Composable
fun rememberTalosReadOff(cluster: StoredCluster? = null): ActionsOff? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val of = cluster ?: selected
  val reachFlow = remember(of?.key) { of?.let { app.data(it).reach.state } ?: MutableStateFlow<ReachState>(ReachState.Reachable) }
  val reach by reachFlow.collectAsStateWithLifecycle()
  return talosReadOff(reach)
}

/** The line an action bar puts over the actions this turned off, as the read-only switch words its own. */
@Composable
fun ActionsOff.reason(): String =
  stringResource(
    when (this) {
      ActionsOff.READ_ONLY -> R.string.read_only_reason
      ActionsOff.OFFLINE -> R.string.actions_offline_reason
      ActionsOff.UNREACHABLE -> R.string.actions_unreachable_reason
    }
  )
