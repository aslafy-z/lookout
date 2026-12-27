package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.talos.FolderSizes
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.navigation.LocalReopened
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
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.canUnlock
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A directory or a file of a machine, read through the Talos API. Each path is a page of its
 * own, so Back goes to the directory it was opened from. A device shows dimmed in a directory
 * with the reason, is never asked for, and gets no action. Any other file can be previewed,
 * downloaded or shared, from its row and from its page. One that holds credentials, by what
 * [TalosFileGate] says of its path or of its text, carries a mark and takes the device unlock
 * each time, before it is read: its page asks at once, shows it only behind [SecureWindow],
 * and forgets it when left.
 */
@Composable
fun TalosFilesScreen(key: TalosFilesKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val path = remember(key.path) { TalosFileGate.normalize(key.path) }
  val refusal = remember(path) { TalosFileGate.refusal(path) }
  val node = rememberMachineAddress(key.machine, key.node)
  val read = remember(data, node, path, refusal) { if (refusal == null) data?.talosPath(node, path) else null }
  val pull = rememberPull(read)
  val open: (String) -> Unit = { navigate(TalosFilesKey(node, key.machine, TalosFileGate.normalize(it))) }
  val count = rememberFolderCount(data, node, path)
  // The action bar says what the last of the two came to.
  val transfer = rememberFileTransfer(data, node, key.machine, onStart = count::hush)
  var goTo by rememberSaveable { mutableStateOf(false) }
  // The file whose sheet is open: one of a directory that has no preview.
  var sheet by remember { mutableStateOf<FileTarget?>(null) }
  val found = loaded(read).value
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val locked = ((found as? TalosPath.File)?.content as? FileContent.Credentials)
  // The file as read after the unlock, held by this page only and dropped with it.
  var revealed by remember(path) { mutableStateOf<TalosPath.File?>(null) }
  var revealing by remember(path) { mutableStateOf(false) }
  var revealFailure by remember(path) { mutableStateOf<ReadFailure?>(null) }
  // A page reopened after an update waits for Preview: the unlock never comes before the person is back.
  val reopened = LocalReopened.current
  var askedOnce by rememberSaveable(path) { mutableStateOf(reopened) }
  val unlockable = remember(locked != null) { canUnlock(context) }
  val file = (found as? TalosPath.File)?.let { FileTarget(it.path, it.size, it.content.type, locked?.why) }
  val reveal: () -> Unit = {
    val target = file
    if (target != null && data != null && !revealing) {
      revealing = true
      revealFailure = null
      scope.launch {
        try {
          unlockFile(context, key.machine, target.name, target.size, FileUse.SHOW, credentials = true)
          revealed = data.talosReveal(node, path) as? TalosPath.File
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          revealFailure = data.failure(e)
        } finally {
          revealing = false
        }
      }
    }
  }
  // Opening the page of such a file is asking for its preview: the unlock comes at once, one time.
  LaunchedEffect(locked != null) {
    if (locked != null && unlockable && !askedOnce) {
      askedOnce = true
      reveal()
    }
  }
  SecureWindow(revealed != null)
  val running = transfer.running

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.files_title), key.machine, onBack)
    PathLine(path) { goTo = true }
    Box(Modifier.weight(1f)) {
      if (refusal != null) {
        // Nothing to try again: the path is never asked for.
        Refusal(null, stringResource(R.string.files_refused, refusal.text()))
      } else {
        LoadContent(read, navigate, talos = true) { at ->
          when (at) {
            is TalosPath.Directory -> Directory(at, path, open, { sheet = it }, transfer, count)
            is TalosPath.File -> {
              val shown = revealed ?: at
              when (val content = shown.content) {
                is FileContent.Text -> TextFile(shown, content, credentials = revealed != null)
                is FileContent.Image -> ImageFile(shown, content)
                is FileContent.Binary -> FileFacts(FileTarget(shown.path, shown.size, content.type, locked?.why), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                is FileContent.Credentials -> LockedFile(FileTarget(shown.path, shown.size, content.type, content.why), unlockable, revealFailure)
              }
            }
            // Nothing to try again here either: the answer would be the same.
            is TalosPath.Refused -> Refusal(at.path.takeIf { it != path }, stringResource(R.string.files_refused, at.why.text()))
          }
        }
      }
    }
    if (running != null) TransferLine(running)
    count.now?.let { CountLine(it) }
    ActionBar(
      listOfNotNull(
        if (running != null) PageAction(stringResource(R.string.files_cancel), ActionRole.READ) { transfer.cancel() } else null,
        if (count.now != null) PageAction(stringResource(R.string.files_sizes_stop), ActionRole.READ) { count.stop() }
        else (found as? TalosPath.Directory)?.takeIf { FolderSizes.counted(it.entries).isNotEmpty() }?.let { dir ->
          PageAction(stringResource(R.string.files_sizes), ActionRole.READ, enabled = running == null) {
            transfer.hush()
            count.start(dir)
          }
        },
        if (locked != null && revealed == null) PageAction(stringResource(R.string.files_preview), ActionRole.READ, primary = true, enabled = unlockable && !revealing, onClick = reveal) else null,
        file?.let { PageAction(stringResource(R.string.files_download), ActionRole.READ, enabled = running == null && (locked == null || unlockable)) { transfer.download(it) } },
        file?.let { PageAction(stringResource(R.string.files_share), ActionRole.READ, enabled = running == null && (locked == null || unlockable)) { transfer.share(it) } },
        PageAction(stringResource(R.string.files_go_to), ActionRole.READ) { goTo = true },
        PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, enabled = refusal == null) {
          // What was shown after an unlock goes with the refresh: showing it again takes another.
          revealed = null
          count.forget()
          pull()
        },
      ),
      reason = if (refusal != null) stringResource(R.string.files_nothing_to_refresh) else null,
      notice = (transfer.failure?.let { raw(it) } ?: count.failure?.told(R.string.files_not_counted))?.let { ActionNotices.failed(it) } ?: transfer.notice?.let { ActionNotices.done(raw(it)) },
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
 * A path that is no file to show: why, under the path of the page. [target] is where a link
 * led, on a line of its own, when that is the place refused.
 */
@Composable
private fun Refusal(target: String?, why: String) {
  Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
    if (target != null) Selectable { Text(target, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)) }
    Text(why, style = MaterialTheme.typography.bodyMedium)
  }
}

/** The entries of [dir]. Once the sizes of its folders are counted the largest come first; the rows keep their place meanwhile. */
@Composable
private fun Directory(dir: TalosPath.Directory, path: String, open: (String) -> Unit, sheet: (FileTarget) -> Unit, transfer: FileTransfer, count: FolderCount) {
  val sizes = count.sizes
  val sized = sizes.isNotEmpty() && count.now == null
  val entries = remember(dir, sizes, sized) { if (sized) FolderSizes.largestFirst(dir.entries, sizes) else dir.entries }
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 24.dp)) {
    if (path != "/") {
      item(key = "..") {
        val up = stringResource(R.string.files_folder_above)
        Text("..", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().clickable { open("$path/..") }.padding(vertical = 12.dp).semantics { contentDescription = up })
      }
    }
    if (dir.entries.isEmpty()) item { EmptyNote(stringResource(R.string.files_empty)) }
    items(entries, key = { it.name }) { e -> EntryRow(e, open, sheet, transfer, sizes[e.path], if (sizes.isNotEmpty() && e.isDir) FolderSizes.leftOut(e.path) else null) }
    if (sizes.isNotEmpty()) item { Note(stringResource(if (FolderSizes.partial(path)) R.string.files_sizes_note_disks else R.string.files_sizes_note), Modifier.padding(top = 12.dp, end = 12.dp)) }
    if (dir.entries.any { it.credentials != null }) item { Note(stringResource(R.string.files_credentials_note), Modifier.padding(top = 12.dp, end = 12.dp)) }
  }
}

/**
 * One entry. A tap opens a directory, the place a link leads to, or the preview of a file; a
 * file without one opens its sheet. A regular file that may be read has its actions at the end
 * of its row, next to its size; a device says why it is not read and has none. An entry that
 * holds credentials, or leads to some, says so under its name before any tap. [counted] is the
 * size of a folder once it is known, [leftOut] why it has none.
 */
@Composable
private fun EntryRow(e: TalosFileEntry, open: (String) -> Unit, sheet: (FileTarget) -> Unit, transfer: FileTransfer, counted: Long?, leftOut: Txt?) {
  val refused = e.refused
  val regular = !e.isDir && e.link == null
  val target = remember(e) { FileTarget(e.path, e.size, TalosFiles.guess(e.name), e.credentials) }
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
      val uncounted = leftOut?.text() ?: if (counted == FolderCount.UNREAD) stringResource(R.string.files_size_unread) else null
      if (uncounted != null && refused == null) Text(stringResource(R.string.files_not_counted, uncounted), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      e.credentials?.let { CredentialsMark(it, Modifier.padding(top = 2.dp)) }
    }
    val size = entrySize(e, counted)
    if (size != null) Text(size.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (actions.export) {
      EntryActions(e.name, actions, transfer.running == null, onPreview = { open(e.target) }, onDownload = { transfer.download(target) }, onShare = { transfer.share(target) })
    } else {
      // The sizes of rows without actions line up with the others.
      Box(Modifier.size(if (size != null) 48.dp else 12.dp))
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
