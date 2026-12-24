package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.cloud.rememberSignInStatus
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.deviceFixes
import casa.nerds.lookout.ui.oidc.needsSignIn
import kotlinx.coroutines.launch

/** A cluster that is tried: what it says ([answer], null once it failed), why it does not answer ([failure]) and how to [retry]. */
class Tried(val answer: ClusterAnswer?, val failure: ReadFailure?, val retry: () -> Unit)

/** What [cluster] says when it is tried: its version and how many nodes, or why it does not answer. Null while it waits for a sign-in. */
@Composable
fun rememberTried(cluster: StoredCluster): Tried? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val signIn = rememberSignInStatus(cluster)
  if (signIn?.needsSignIn(System.currentTimeMillis() / 1000) == true) return null
  return key(cluster.key) {
    val data = app.data(cluster)
    val version by data.version.collectOnPage()
    val nodes by data.nodes.collectOnPage()
    val scope = rememberCoroutineScope()
    // What was read before now may have been with other credentials: it is asked again.
    val since = remember { System.currentTimeMillis() }
    LaunchedEffect(Unit) { data.refresh(data.version, data.nodes) }
    val told = tried(version, since)
    Tried(
      answer =
        when (told) {
          TryState.ANSWERS -> ClusterAnswer.Answers(listOfNotNull(stringResource(R.string.first_run_answers, version.value.orEmpty()), nodes.value?.takeIf { nodes.fetchedAt >= since }?.let { pluralStringResource(R.plurals.kp_nodes, it.size, it.size) }).joinToString(" · "))
          TryState.TRYING -> ClusterAnswer.Trying
          TryState.FAILED -> null
        },
      failure = version.error.takeIf { told == TryState.FAILED },
      retry = { scope.launch { data.refresh(data.version, data.nodes) } },
    )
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

/** The row of [cluster] among those just added ([ClusterPickRow]) and, once it was [tried] in vain, why, with what helps. */
@Composable
internal fun TriedRow(cluster: StoredCluster, isSelected: Boolean, tried: Tried?, radio: Boolean, onSelect: () -> Unit) {
  Column {
    ClusterPickRow(cluster, isSelected, radio = radio, answer = tried?.answer, onSelect = onSelect)
    if (tried?.failure != null) NoticeView(tried.failure.toNotice(Scope.SECTION), Modifier.padding(bottom = 8.dp), fixes = deviceFixes(LocalContext.current) + (Fix.RETRY to tried.retry))
  }
}
