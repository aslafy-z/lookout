package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.cloud.rememberSignInStatus
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.deviceFixes
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.oidc.needsSignIn
import kotlinx.coroutines.launch

/** A cluster that is tried: what it says ([answer], null once it failed), why it does not answer ([failure]), what may be read of it once it answers ([access], null until that is known) and how to [retry]. */
class Tried(val answer: ClusterAnswer?, val failure: ReadFailure?, val access: AccessView?, val retry: () -> Unit)

/** What [cluster] says when it is tried: its version, how many nodes and the namespaces read when it is not read whole, or why it does not answer. Null while it waits for a sign-in. */
@Composable
fun rememberTried(cluster: StoredCluster): Tried? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val signIn = rememberSignInStatus(cluster)
  if (signIn?.needsSignIn(System.currentTimeMillis() / 1000) == true) return null
  return key(cluster.key, cluster.server) {
    val data = app.data(cluster)
    val version by data.version.collectOnPage()
    val nodes by data.nodes.collectOnPage()
    val access by data.access.collectOnPage()
    val scope = rememberCoroutineScope()
    // What was read before now may have been with other credentials: it is asked again.
    val since = remember { System.currentTimeMillis() }
    LaunchedEffect(Unit) { data.refresh(data.version, data.nodes, data.access) }
    val told = tried(version, since)
    val read = access.value?.takeIf { told == TryState.ANSWERS && access.fetchedAt >= since }
    Tried(
      answer =
        when (told) {
          TryState.ANSWERS -> ClusterAnswer.Answers(listOfNotNull(stringResource(R.string.first_run_answers, version.value.orEmpty()), nodes.value?.takeIf { nodes.fetchedAt >= since }?.let { pluralStringResource(R.plurals.kp_nodes, it.size, it.size) }, read?.let(::readsOnly)?.text()).joinToString(" · "), if (read != null && asksNamespace(read)) Health.WARN else Health.OK)
          TryState.TRYING -> ClusterAnswer.Trying
          TryState.FAILED -> null
        },
      failure = version.error.takeIf { told == TryState.FAILED },
      access = read,
      retry = { scope.launch { data.refresh(data.version, data.nodes, data.access) } },
    )
  }
}

/** Whether [access] reads nothing with namespaces until the person names one. */
internal fun asksNamespace(access: AccessView): Boolean = !access.everyNamespace && access.closed.containsAll(access.namespaces)

/** What of the cluster is read, when that is not all of it. */
internal fun readsOnly(access: AccessView): Txt? {
  val open = access.namespaces - access.closed
  return when {
    access.everyNamespace -> null
    open.isNotEmpty() -> txt(R.string.first_run_reads, open.joinToString(", "))
    access.namespaces.isEmpty() -> txt(R.string.first_run_reads_none)
    else -> txt(R.string.first_run_reads_closed, access.namespaces.joinToString(", "))
  }
}

internal enum class TryState {
  TRYING,
  ANSWERS,
  FAILED,
}

/** How a try begun at [since] goes by [read], which keeps its last good value when it fails: only an answer read since then is one. */
internal fun tried(read: Loaded<*>, since: Long): TryState {
  val answered = read.value != null && read.error == null && read.fetchedAt >= since
  return if (answered) TryState.ANSWERS else if (read.error != null && !read.refreshing) TryState.FAILED else TryState.TRYING
}

/**
 * The row of [cluster] among those just added ([ClusterPickRow]) and, once it was [tried] in vain,
 * why, with what helps: another address, when nothing of the cluster answers at this one. One that
 * answers but lists nothing, across the cluster or in the namespace of its context, asks for the one to read.
 */
@Composable
internal fun TriedRow(cluster: StoredCluster, isSelected: Boolean, tried: Tried?, radio: Boolean, onSelect: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  var moving by rememberSaveable(cluster.key) { mutableStateOf(false) }
  Column {
    ClusterPickRow(cluster, isSelected, radio = radio, answer = tried?.answer, onSelect = onSelect)
    if (tried?.failure != null) NoticeView(tried.failure.toNotice(Scope.SECTION), Modifier.padding(bottom = 8.dp), fixes = deviceFixes(LocalContext.current) + (Fix.RETRY to tried.retry))
    tried?.access?.takeIf(::asksNamespace)?.let { FirstNamespace(app, cluster, it) }
    if (tried?.failure?.kind in ELSEWHERE && !cluster.demo) TextButton(onClick = { moving = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cluster_address_change)) }
  }
  if (moving) AddressDialog(app, cluster) { moving = false }
}

/** What an address that is not the cluster's gives. */
private val ELSEWHERE = setOf(FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.WRONG_NAME, FailureKind.UNTRUSTED)
