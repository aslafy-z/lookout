package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.talos.TalosFileEntry
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosPath
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/**
 * A directory or a file of a machine, read through the Talos API. Each path is a page of its
 * own, so Back goes to the directory it was opened from. What [TalosFileGate] refuses shows
 * dimmed in a directory with the reason, and is never asked for.
 */
@Composable
fun TalosFilesScreen(key: TalosFilesKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val path = remember(key.path) { TalosFileGate.normalize(key.path) }
  val refusal = remember(path) { TalosFileGate.refusal(path) }
  val read = remember(data, key.node, path, refusal) { if (refusal == null) data?.talosPath(key.node, path) else null }
  val (_, pull) = rememberPull(read)
  val open: (String) -> Unit = { navigate(TalosFilesKey(key.node, key.machine, TalosFileGate.normalize(it))) }
  var typed by rememberSaveable(path) { mutableStateOf(path) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.files_title), key.machine, onBack)
    PathField(typed, { typed = it }) { if (TalosFileGate.normalize(typed) != path) open(typed) }
    Box(Modifier.weight(1f)) {
      if (refusal != null) {
        // Nothing to try again: the path is never asked for.
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
          Selectable { Text(stringResource(R.string.files_refused_path, path, refusal.text()), style = MaterialTheme.typography.bodyMedium) }
          Note(stringResource(R.string.files_gate_note), Modifier.padding(top = 12.dp))
        }
      } else {
        LoadContent(read) { found ->
          when (found) {
            is TalosPath.Directory -> Directory(found, path, open)
            is TalosPath.File -> File(found)
            // Nothing to try again here either: the answer would be the same.
            is TalosPath.Refused ->
              Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Selectable { Text(stringResource(if (found.read) R.string.files_refused_content else R.string.files_refused_path, found.path, found.why.text()), style = MaterialTheme.typography.bodyMedium) }
                if (found.guarded) Note(stringResource(if (found.read) R.string.files_content_note else R.string.files_gate_note), Modifier.padding(top = 12.dp))
              }
          }
        }
      }
    }
    ActionBar(
      listOf(PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, enabled = refusal == null, onClick = pull)),
      reason = if (refusal != null) stringResource(R.string.files_nothing_to_refresh) else null,
    )
  }
}

/** The path on show, which can be typed over to go anywhere the gate lets through. */
@Composable
private fun PathField(value: String, onValueChange: (String) -> Unit, onGo: () -> Unit) {
  Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    TextField(
      value = value,
      onValueChange = onValueChange,
      placeholder = { Text(stringResource(R.string.files_path)) },
      singleLine = true,
      textStyle = TextStyle(fontFamily = Mono),
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
      keyboardActions = KeyboardActions(onGo = { onGo() }),
      colors =
        TextFieldDefaults.colors(
          focusedContainerColor = Color.Transparent,
          unfocusedContainerColor = Color.Transparent,
          focusedIndicatorColor = Color.Transparent,
          unfocusedIndicatorColor = Color.Transparent,
        ),
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun Directory(dir: TalosPath.Directory, path: String, open: (String) -> Unit) {
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
    if (path != "/") {
      item(key = "..") {
        Text("..", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().clickable { open("$path/..") }.padding(vertical = 10.dp))
      }
    }
    if (dir.entries.isEmpty()) item { Note(stringResource(R.string.files_empty)) }
    items(dir.entries, key = { it.name }) { e -> EntryRow(e, open) }
    if (dir.entries.any { it.refused != null }) item { Note(stringResource(R.string.files_gate_note), Modifier.padding(top = 12.dp)) }
  }
}

@Composable
private fun EntryRow(e: TalosFileEntry, open: (String) -> Unit) {
  val refused = e.refused
  val name = e.name + (if (e.isDir) "/" else "") + (e.link?.let { " → $it" } ?: "")
  Row(
    Modifier.fillMaxWidth().then(if (refused == null) Modifier.clickable { open(e.target) } else Modifier).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f).padding(end = 8.dp)) {
      Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = if (refused == null) MaterialTheme.colorScheme.onSurface else LookoutTheme.colors.textTertiary)
      if (refused != null) Text(stringResource(R.string.files_refused, refused.text()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!e.isDir && e.link == null) Text(size(e.size), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A file's size, to the byte while it is small. */
private fun size(bytes: Long): String = if (bytes < 1000) "$bytes B" else bytes(bytes.toDouble())

/**
 * The text of a file, a line per row so a long one scrolls without lag; a selection runs across
 * its lines. Its size and its copy button stay above the lines, outside what selects.
 */
@Composable
private fun File(file: TalosPath.File) {
  val lines = remember(file) { file.text.trimEnd('\n').lines() }
  Column(Modifier.fillMaxSize()) {
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(
        if (file.truncated) stringResource(R.string.files_truncated, TalosFileGate.READ_CAP / 1024) else if (file.bytes == 0) stringResource(R.string.files_empty_file) else size(file.bytes.toLong()),
        style = MaterialTheme.typography.bodySmall,
        color = if (file.truncated) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      CopyButton(file.path) { file.text }
    }
    Selectable(Modifier.weight(1f)) {
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        items(lines.size) { i -> Text(lines[i], fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      }
    }
  }
}
