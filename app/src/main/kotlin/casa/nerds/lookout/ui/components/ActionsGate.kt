package casa.nerds.lookout.ui.components

import androidx.compose.runtime.produceState
import casa.nerds.lookout.kube.NamespaceRules
import casa.nerds.lookout.kube.Right
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.machineScreen
import casa.nerds.lookout.navigation.rightToOpen
import casa.nerds.lookout.store.StoredCluster
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.data.ReachState
import casa.nerds.lookout.data.actionsOff
import casa.nerds.lookout.data.heldTo
import casa.nerds.lookout.data.logsOff
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.OwnedLog
import casa.nerds.lookout.ui.logs.holdsLog
import casa.nerds.lookout.ui.machines.loaded
import casa.nerds.lookout.ui.machines.rememberClusterData
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.talosReadOff
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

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
  return actionsOff(of?.key in readOnly, rememberReach(of), talos)
}

/** What may be changed of an object: [off] says why nothing may be now, [may] asks about one change. */
class Changes(val off: ActionsOff?, private val rules: NamespaceRules) {
  /** Whether the credentials have [right]; true while that is not known, and for a change whose request is not (null): the API server then tells in its sheet. */
  fun may(right: Right?): Boolean = right == null || rules.allows(right)

  /** Whether they have one of [rights]. */
  fun may(rights: List<Right>): Boolean = rights.any(rules::allows)
}

/**
 * The changes of an object of [namespace], null for one without a namespace: all off as
 * [rememberActionsOff] says, or because the credentials may only read there.
 */
@Composable
fun rememberChanges(namespace: String?): Changes {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  val data = rememberClusterData()
  val rules = loaded(remember(data, namespace) { data?.rules(namespace) }).value ?: NamespaceRules.UNKNOWN
  val off = actionsOff(selected?.key in readOnly, rememberReach(selected), mayWrite = rules.mayWrite)
  return remember(off, rules) { Changes(off, rules) }
}

/**
 * Why nothing can be created on the selected cluster now, asked from the page of an object whose changes are [here]: a copy may go to
 * another namespace, where the credentials may do more. Off for those held to a few namespaces that write in none of them.
 */
@Composable
fun rememberCreateOff(here: Changes): ActionsOff? {
  val off = rememberActionsOff()
  if (off != null || here.off == null) return off
  val data = rememberClusterData() ?: return null
  val read = loaded(data.access).value?.let(::heldTo) ?: return null
  val writes = read.map { namespace -> key(namespace) { loaded(remember(data, namespace) { data.rules(namespace) }).value?.mayWrite } }
  return ActionsOff.CREDENTIALS.takeIf { writes.all { it == false } }
}

/** Whether a row or a chip of the page opens what it names ([rememberOpens]); one that does not is a name to copy. */
val LocalOpens = compositionLocalOf<(NavKey) -> Boolean> { { true } }

/**
 * Whether the page of an object has something to show to the credentials of [changes]: false for
 * one outside every namespace that they may not read ([rightToOpen]). A machine paired with
 * Talos opens on what its API tells.
 */
@Composable
fun rememberOpens(changes: Changes): (NavKey) -> Boolean {
  val data = rememberClusterData()
  val talos by produceState(false, data) { (data?.talosPaired ?: flowOf(false)).collect { value = it } }
  val catalog = loaded(data?.catalog).value
  return remember(changes, talos, catalog) { { key -> key !is ObjectKey || changes.may(rightToOpen(key, catalog)) || (talos && machineScreen(key) != null) } }
}

/** Whether [of] can be reached now ([casa.nerds.lookout.data.Reach]); reachable when there is no cluster. */
@Composable
private fun rememberReach(of: StoredCluster?): ReachState {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val reachFlow = remember(of?.key) { of?.let { app.data(it).reach.state } ?: MutableStateFlow<ReachState>(ReachState.Reachable) }
  val reach by reachFlow.collectAsStateWithLifecycle()
  return reach
}

/**
 * Why the log a key opens (a [LogsKey], or an [OwnedLog] around one) is off now on the selected
 * cluster ([logsOff]), whether or not it is read-only: offline or not answering, unless the app
 * holds that log's lines. Null while it opens.
 */
@Composable
fun rememberLogsOff(): (NavKey) -> ActionsOff? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val reach = rememberReach(selected)
  return { key -> logsOff(reach) { ((key as? OwnedLog)?.log ?: key).let { it is LogsKey && app.holdsLog(it) } } }
}

/**
 * Why a read through the Talos API that changes nothing ([talosReadOff]: a machine's kernel log
 * and files, an etcd snapshot) is off now: only while the phone is offline.
 */
@Composable
fun rememberTalosReadOff(cluster: StoredCluster? = null): ActionsOff? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  return talosReadOff(rememberReach(cluster ?: selected))
}

/** The line an action bar puts over the actions this turned off, as the read-only switch words its own. */
@Composable
fun ActionsOff.reason(): String =
  stringResource(
    when (this) {
      ActionsOff.READ_ONLY -> R.string.read_only_reason
      ActionsOff.OFFLINE -> R.string.actions_offline_reason
      ActionsOff.UNREACHABLE -> R.string.actions_unreachable_reason
      ActionsOff.CREDENTIALS -> R.string.actions_credentials_reason
    }
  )
