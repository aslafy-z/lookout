package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.talos.FileActions
import casa.nerds.lookout.talos.FileContent
import casa.nerds.lookout.talos.TalosFileEntry
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.talos.TalosPath
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/**
 * A directory or a file of a machine, read through the Talos API. Each path is a page of its
 * own, so Back goes to the directory it was opened from. What [TalosFileGate] refuses shows
 * dimmed in a directory with the reason, is never asked for, and gets no action. A file that
 * may be read can be downloaded or shared, from its row and from its page.
 */
@Composable
fun TalosFilesScreen(key: TalosFilesKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val path = remember(key.path) { TalosFileGate.normalize(key.path) }
  val refusal = remember(path) { TalosFileGate.refusal(path) }
  val read = remember(data, key.node, path, refusal) { if (refusal == null) data?.talosPath(key.node, path) else null }
  val (_, pull) = rememberPull(read)
  val open: (String) -> Unit = { navigate(TalosFilesKey(key.node, key.machine, TalosFileGate.normalize(it))) }
  val transfer = rememberFileTransfer(data, key.node, key.machine)
  var goTo by rememberSaveable { mutableStateOf(false) }
  // The file whose sheet is open: one of a directory that has no preview.
  var sheet by remember { mutableStateOf<FileTarget?>(null) }
  val found = loaded(read).value
  val file = (found as? TalosPath.File)?.let { FileTarget(it.path, it.size, it.content.type) }
  val running = transfer.running

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.files_title), key.machine, onBack)
    PathLine(path) { goTo = true }
    Box(Modifier.weight(1f)) {
      if (refusal != null) {
        // Nothing to try again: the path is never asked for.
        Refusal(null, stringResource(R.string.files_refused, refusal.text()), stringResource(R.string.files_gate_note))
      } else {
        LoadContent(read) { at ->
          when (at) {
            is TalosPath.Directory -> Directory(at, path, open, { sheet = it }, transfer)
            is TalosPath.File ->
              when (val content = at.content) {
                is FileContent.Text -> TextFile(at, content)
                is FileContent.Image -> ImageFile(at, content)
                is FileContent.Binary -> FileFacts(FileTarget(at.path, at.size, content.type), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
              }
            // Nothing to try again here either: the answer would be the same.
            is TalosPath.Refused ->
              Refusal(
                at.path.takeIf { it != path },
                stringResource(if (at.read) R.string.files_not_shown else R.string.files_refused, at.why.text()),
                if (at.guarded) stringResource(if (at.read) R.string.files_content_note else R.string.files_gate_note) else null,
              )
          }
        }
      }
    }
    if (running != null) TransferLine(running)
    ActionBar(
      listOfNotNull(
        if (running != null) PageAction(stringResource(R.string.files_cancel), ActionRole.READ) { transfer.cancel() } else null,
        file?.let { PageAction(stringResource(R.string.files_download), ActionRole.READ, enabled = running == null) { transfer.download(it) } },
        file?.let { PageAction(stringResource(R.string.files_share), ActionRole.READ, enabled = running == null) { transfer.share(it) } },
        PageAction(stringResource(R.string.files_go_to), ActionRole.READ) { goTo = true },
        PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, enabled = refusal == null, onClick = pull),
      ),
      reason = transfer.failure ?: if (refusal != null) stringResource(R.string.files_nothing_to_refresh) else null,
      notice = transfer.notice,
    )
  }
  if (goTo) {
    GoToSheet(path, onDismiss = { goTo = false }) {
      goTo = false
      if (TalosFileGate.normalize(it) != path) open(it)
    }
  }
  sheet?.let { target ->
    FileSheet(
      target,
      onDownload = {
        sheet = null
        transfer.download(target)
      },
      onShare = {
        sheet = null
        transfer.share(target)
      },
      onDismiss = { sheet = null },
    )
  }
}

/**
 * A path nothing is shown of: why, under the path of the page, and what the gate keeps away.
 * [target] is where a link led, on a line of its own, when that is the place refused.
 */
@Composable
private fun Refusal(target: String?, why: String, note: String?) {
  Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
    if (target != null) Selectable { Text(target, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)) }
    Text(why, style = MaterialTheme.typography.bodyMedium)
    if (note != null) Note(note, Modifier.padding(top = 12.dp))
  }
}

@Composable
private fun Directory(dir: TalosPath.Directory, path: String, open: (String) -> Unit, sheet: (FileTarget) -> Unit, transfer: FileTransfer) {
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 24.dp)) {
    if (path != "/") {
      item(key = "..") {
        Text("..", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().clickable { open("$path/..") }.padding(vertical = 12.dp))
      }
    }
    if (dir.entries.isEmpty()) item { Note(stringResource(R.string.files_empty)) }
    items(dir.entries, key = { it.name }) { e -> EntryRow(e, open, sheet, transfer) }
    if (dir.entries.any { it.refused != null }) item { Note(stringResource(R.string.files_gate_note), Modifier.padding(top = 12.dp, end = 12.dp)) }
  }
}

/**
 * One entry. A tap opens a directory, the place a link leads to, or the preview of a file; a
 * file without one opens its sheet. A regular file that may be read has its actions at the end
 * of its row, next to its size; a refused entry says why and has none.
 */
@Composable
private fun EntryRow(e: TalosFileEntry, open: (String) -> Unit, sheet: (FileTarget) -> Unit, transfer: FileTransfer) {
  val refused = e.refused
  val regular = !e.isDir && e.link == null
  val target = remember(e) { FileTarget(e.path, e.size, TalosFiles.guess(e.name)) }
  val actions = remember(e) { if (regular) TalosFileGate.actions(e.path, target.type.kind) else FileActions.NONE }
  val name = e.name + (if (e.isDir) "/" else "") + (e.link?.let { " → $it" } ?: "")
  val tap: (() -> Unit)? =
    when {
      refused != null -> null
      regular && !actions.preview -> ({ sheet(target) })
      else -> ({ open(e.target) })
    }
  Row(
    Modifier.fillMaxWidth().then(if (tap != null) Modifier.clickable(onClick = tap) else Modifier).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 8.dp, end = 8.dp)) {
      Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = if (refused == null) MaterialTheme.colorScheme.onSurface else LookoutTheme.colors.textTertiary)
      if (refused != null) Text(stringResource(R.string.files_refused, refused.text()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (regular) Text(fileSize(e.size), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (actions.export) {
      EntryActions(e.name, actions, transfer.running == null, onPreview = { open(e.target) }, onDownload = { transfer.download(target) }, onShare = { transfer.share(target) })
    } else {
      // The sizes of rows without actions line up with the others.
      Box(Modifier.size(if (regular) 48.dp else 12.dp))
    }
  }
}

/** What a file of a directory can do, behind one button at the end of its row. */
@Composable
private fun EntryActions(name: String, actions: FileActions, idle: Boolean, onPreview: () -> Unit, onDownload: () -> Unit, onShare: () -> Unit) {
  var menu by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
      Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.files_actions_of, name), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      @Composable
      fun item(label: Int, enabled: Boolean = true, run: () -> Unit) =
        DropdownMenuItem(
          text = { Text(stringResource(label)) },
          enabled = enabled,
          onClick = {
            menu = false
            run()
          },
        )
      if (actions.preview) item(R.string.files_preview, run = onPreview)
      item(R.string.files_download, idle, onDownload)
      item(R.string.files_share, idle, onShare)
    }
  }
}
