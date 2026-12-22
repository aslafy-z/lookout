package casa.nerds.lookout.ui.machines

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.SnapshotDocument
import casa.nerds.lookout.talos.EtcdSnapshotSaved
import casa.nerds.lookout.talos.EtcdSnapshots
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.OnCluster
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** A control plane whose etcd member can take the snapshot: its [name], the [node] its calls go through, and its database's size when known. */
data class SnapshotSource(val name: String, val node: String?, val dbSize: Long? = null)

/**
 * Saves an etcd snapshot of one of [sources] (the one at [initial] first) to a file the person
 * picks. It says before anything that the snapshot holds every Secret of the cluster; the
 * device unlock comes first, each time, then the system's file picker, then the snapshot,
 * written straight into the picked file with its progress and a Cancel, and checked against
 * the hash etcd appends. A save that fails or is cancelled, the sheet left included, deletes
 * the file. The restore steps are text under Details: a restore is `talosctl bootstrap
 * --recover-from` from a computer. [onDone] gets what to tell on the page, or null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EtcdSnapshotSheet(sources: List<SnapshotSource>, initial: Int, onDone: (Notice?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val uri = LocalUriHandler.current
  val cluster = remember { app.clusters.selected.value } ?: return
  val data = remember { app.data(cluster) }
  val clusterLabel = clusterName(cluster)
  var chosen by remember { mutableStateOf(initial.coerceIn(sources.indices)) }
  val source = sources.getOrNull(chosen) ?: return
  // Database sizes the sheet read itself, for a machine whose page did not know it.
  val sizes = remember { mutableStateMapOf<Int, Long>() }
  val dbSize = source.dbSize ?: sizes[chosen]
  LaunchedEffect(chosen) { if (source.dbSize == null && chosen !in sizes) data.etcdDbSize(source.node)?.let { sizes[chosen] = it } }

  var job by remember { mutableStateOf<Job?>(null) }
  val running = job?.isActive == true
  var written by remember { mutableStateOf<Long?>(null) }
  var saved by remember { mutableStateOf<EtcdSnapshotSaved?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var cancelled by remember { mutableStateOf(false) }
  // The partial file a failed or cancelled save could not remove, by name, for the person to delete.
  var leftBehind by remember { mutableStateOf<String?>(null) }

  val picked = remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      val made = result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK }
      val waiting = picked.value
      picked.value = null
      // A document made for a save that is no longer there to fill it is removed.
      if (waiting == null || !waiting.complete(made)) made?.let { discard(context, it) }
    }

  val save = {
    job =
      scope.launch {
        error = null
        cancelled = false
        leftBehind = null
        saved = null
        written = null
        var shown = 0L
        try {
          // A partial file the last process left is removed before another save is recorded.
          app.snapshotSweep.join()
          saved =
            EtcdSnapshots.save(
              source.name,
              unlock = { unlockSnapshot(context, clusterLabel, source.name) },
              pick = { name ->
                val answer = CompletableDeferred<Uri?>()
                picked.value = answer
                // The picker is a screen of the app's own: coming back must not lock it.
                app.lock.ownTrip()
                picker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(TalosFiles.BYTES).putExtra(Intent.EXTRA_TITLE, name))
                answer.await()?.let { withContext(Dispatchers.IO) { SnapshotDocument(context, it) } }
              },
              call = { data.etcdSnapshot(source.node) },
              progress = { bytes ->
                if (shown == 0L || bytes - shown >= STEP) {
                  shown = bytes
                  written = bytes
                }
              },
              left = { leftBehind = it },
            )
        } catch (e: CancellationException) {
          throw e
        } catch (e: UnlockException) {
          error = txt(R.string.etcd_snapshot_not_started, e.txt).resolve(context.resources)
        } catch (e: Exception) {
          val why = data.failure(e).onTalos().told()
          error = txt(if (leftBehind == null) R.string.etcd_snapshot_not_saved else R.string.etcd_snapshot_not_started, why).resolve(context.resources)
        } finally {
          written = null
          job = null
        }
      }
  }
  val close = { onDone(saved?.let { ActionNotices.done(txt(R.string.etcd_snapshot_saved_notice, fileSize(it.bytes), it.machine)) }) }

  // While the snapshot is written the sheet closes with Cancel only: a swipe would leave the file half written.
  val pinned by rememberUpdatedState(running)
  val sheet = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned })
  Sheet(onDismissRequest = { if (!running) close() }, sheetState = sheet, marked = cluster) {
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(R.string.etcd_snapshot_title), style = MaterialTheme.typography.headlineSmall)
          OnCluster(cluster)
          CredentialsMark(txt(R.string.etcd_snapshot_holds))
          if (sources.size > 1) {
            Text(stringResource(R.string.etcd_snapshot_from), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
              sources.forEachIndexed { i, s ->
                SourceRow(s, s.dbSize ?: sizes[i], selected = i == chosen, enabled = !running) { chosen = i }
              }
            }
          } else {
            Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Selectable { Text(source.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
                Text(
                  listOfNotNull(stringResource(R.string.talos_debug_target), source.node, dbSize?.let { stringResource(R.string.etcd_snapshot_db, fileSize(it)) }).joinToString(" · "),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
          Text(stringResource(R.string.etcd_snapshot_effect), style = MaterialTheme.typography.bodyMedium)
          Text(stringResource(R.string.etcd_snapshot_stopped_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Details {
            val small = MaterialTheme.typography.bodySmall
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Selectable {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.etcd_snapshot_restore_intro), style = small, color = muted)
                Text(stringResource(R.string.etcd_snapshot_restore_quorum), style = small, color = muted)
                Text(stringResource(R.string.etcd_snapshot_restore_wipe), style = small, color = muted)
                Text(stringResource(R.string.etcd_snapshot_restore_wait), style = small, color = muted)
                Text(stringResource(R.string.etcd_snapshot_restore_bootstrap, saved?.name ?: RESTORE_PLACEHOLDER), style = small, color = muted)
                Text(stringResource(R.string.etcd_snapshot_restore_join), style = small, color = muted)
              }
            }
            TextButton(onClick = { uri.openUri(EtcdSnapshots.RECOVERY_DOCS) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.etcd_snapshot_restore_docs)) }
          }
        }
      }
      written?.let { bytes ->
        Text(
          if (dbSize != null) stringResource(R.string.etcd_snapshot_saving_of, fileSize(bytes), fileSize(dbSize + EtcdSnapshots.HASH), source.name) else stringResource(R.string.etcd_snapshot_saving, fileSize(bytes), source.name),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // The database's size bounds the snapshot without telling it: its free pages past the last one used are not sent.
        ProgressBar(null)
      }
      error?.let { Selectable { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      if (cancelled && leftBehind == null) Text(stringResource(R.string.etcd_snapshot_cancelled), style = MaterialTheme.typography.bodyMedium)
      leftBehind?.let { name -> Selectable { Text(EtcdSnapshots.leftBehind(name).text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      saved?.let { s ->
        Text(stringResource(R.string.etcd_snapshot_saved, fileSize(s.bytes), s.machine, TAKEN.format(s.taken.atZone(ZoneId.systemDefault()))), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthOk)
        Selectable { Text(s.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      }
      when {
        running ->
          OutlinedButton(
            onClick = {
              job?.takeIf { it.isActive }?.let {
                cancelled = true
                it.cancel()
              }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
          ) {
            Text(stringResource(R.string.write_cancel))
          }
        saved != null -> Button(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.drain_close)) }
        else -> {
          Button(onClick = save, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(if (error != null || cancelled) R.string.etcd_snapshot_retry else R.string.etcd_snapshot_save))
          }
          TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
        }
      }
    }
  }
}

/** One control plane to take the snapshot from: the whole row is the radio button. */
@Composable
private fun SourceRow(source: SnapshotSource, dbSize: Long?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Corners.inset).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null, enabled = enabled)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(source.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
      Text(
        listOfNotNull(source.node, dbSize?.let { stringResource(R.string.etcd_snapshot_db, fileSize(it)) }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * The device unlock before a snapshot, asked each time, with a prompt that names the cluster
 * whose Secrets it holds and the machine. A phone without a screen lock cannot save one.
 */
private suspend fun unlockSnapshot(context: Context, cluster: String, machine: String) {
  if (!canUnlock(context)) throw UnlockException(txt(R.string.etcd_snapshot_no_screen_lock))
  val confirmed = authenticate(context, context.getString(R.string.etcd_snapshot_unlock), context.getString(R.string.etcd_snapshot_unlock_subtitle, cluster, machine))
  if (!confirmed) throw UnlockException(txt(R.string.files_unlock_not_confirmed))
}

/** Removes the document the picker made at [uri] for a save that is gone, empty since nothing was written to it. */
private fun discard(context: Context, uri: Uri) {
  val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
}

/** When the snapshot was taken, in the phone's own words and zone. */
private val TAKEN: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)

/** The file the restore step names before a snapshot is saved: the name the Talos guide uses. */
private const val RESTORE_PLACEHOLDER = "db.snapshot"

/** How far a save goes between two updates of its progress. */
private const val STEP = 256L * 1024
