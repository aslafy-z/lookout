package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.talos.FolderSizes
import casa.nerds.lookout.talos.TalosPath
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The folder being counted, the [at]th of [of]. */
data class Counting(val name: String, val at: Int, val of: Int)

/** The sizes of the folders of a directory, asked for by a tap and counted one folder after the other: the machine walks each whole. */
@Stable
class FolderCount internal constructor(private val data: ClusterData?, private val node: String?, private val scope: CoroutineScope, private val held: MutableState<Map<String, Long>>) {
  /** The bytes under each folder counted, by its path; [UNREAD] for one the machine cannot read. */
  val sizes: Map<String, Long>
    get() = held.value

  var now: Counting? by mutableStateOf(null)
    private set

  /** Why the last count stopped before its end. */
  var failure: ReadFailure? by mutableStateOf(null)
    private set

  private var job: Job? = null

  fun start(dir: TalosPath.Directory) {
    if (data == null || job?.isActive == true) return
    forget()
    job = scope.launch {
      try {
        val folders = FolderSizes.counted(dir.entries)
        folders.forEachIndexed { i, folder ->
          now = Counting(folder.name, i + 1, folders.size)
          held.value += folder.path to (data.talosFolderSize(node, folder.path) ?: UNREAD)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // A cancelled call fails in its own words first: the cancellation is what happened.
        currentCoroutineContext().ensureActive()
        failure = data.failure(e)
      } finally {
        now = null
      }
    }
  }

  /** Ends the count; the folders counted so far keep their size. */
  fun stop() {
    job?.cancel()
  }

  /** Takes back why the last count failed, for what another action of the page has to say. */
  fun hush() {
    failure = null
  }

  fun forget() {
    stop()
    held.value = emptyMap()
    failure = null
  }

  companion object {
    const val UNREAD = -1L
  }
}

/** The sizes counted on one page. In memory: those of thousands of folders pass what Android lets a screen save. */
private class CountedFolders : ViewModel() {
  val sizes = mutableStateOf(emptyMap<String, Long>())
}

/** The count of the folders at [path] on the machine at [node]. What it found is there again on the way back from one of them. */
@Composable
fun rememberFolderCount(data: ClusterData?, node: String?, path: String): FolderCount {
  val scope = rememberCoroutineScope()
  val held = viewModel(key = "folders|$node|$path") { CountedFolders() }.sizes
  return remember(data, node, held) { FolderCount(data, node, scope, held) }
}

/** The count on its way, above the action bar that stops it. */
@Composable
fun CountLine(now: Counting) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(now.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    LinearProgressIndicator(progress = { (now.at - 1f) / now.of }, modifier = Modifier.fillMaxWidth())
    Text(stringResource(R.string.files_counting, now.at, now.of), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
