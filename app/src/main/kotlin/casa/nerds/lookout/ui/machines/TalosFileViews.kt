package casa.nerds.lookout.ui.machines

import android.graphics.BitmapFactory
import android.view.Window
import android.view.WindowManager
import java.util.WeakHashMap
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.talos.FileContent
import casa.nerds.lookout.talos.FileKind
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.talos.TalosPath
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file's size, to the byte while it is small. */
fun fileSize(bytes: Long): String = if (bytes < 1000) "$bytes B" else bytes(bytes.toDouble())

/**
 * Where the page is, whole: the path wraps over as many lines as it takes, its last step, the
 * directory or the file on show, in the color of what is read first. A tap opens [GoToSheet].
 */
@Composable
fun PathLine(path: String, onGoTo: () -> Unit) {
  val (above, name) = remember(path) { TalosFiles.split(path) }
  val dim = MaterialTheme.colorScheme.onSurfaceVariant
  val bright = MaterialTheme.colorScheme.onSurface
  Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.files_go_to), onClick = onGoTo).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      buildAnnotatedString {
        withStyle(SpanStyle(color = dim)) { append(above) }
        withStyle(SpanStyle(color = bright)) { append(name) }
      },
      fontFamily = Mono,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

/**
 * The way to another directory, at the bottom of the screen where the thumb is: every
 * directory above [path], the nearest first, and a field to type any path into.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoToSheet(path: String, onDismiss: () -> Unit, onGo: (String) -> Unit) {
  val above = remember(path) { TalosFiles.crumbs(path).dropLast(1).reversed() }
  var typed by rememberSaveable(path) { mutableStateOf(path) }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.files_go_to), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        CopyButton(stringResource(R.string.files_path_label)) { path }
      }
      Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        TextField(
          value = typed,
          // The field wraps so a long path shows whole; a line break is the Go of a keyboard with keys.
          onValueChange = { if ('\n' in it) onGo(typed) else typed = it },
          placeholder = { Text(stringResource(R.string.files_path)) },
          textStyle = TextStyle(fontFamily = Mono),
          keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
          keyboardActions = KeyboardActions(onGo = { onGo(typed) }),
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
      above.forEach { crumb ->
        Row(Modifier.fillMaxWidth().clickable { onGo(crumb.path) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(crumb.path, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
        }
      }
    }
  }
}

/**
 * The text of a file, a line per row so a long one scrolls without lag; a selection runs across
 * its lines. Its size and its copy button stay above the lines, outside what selects.
 */
@Composable
fun TextFile(file: TalosPath.File, content: FileContent.Text, credentials: Boolean = false) {
  val lines = remember(content) { content.text.trimEnd('\n').lines() }
  Column(Modifier.fillMaxSize()) {
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(
        when {
          content.truncated -> stringResource(R.string.files_truncated, TalosFileGate.READ_CAP / 1024, fileSize(file.size))
          content.bytes == 0 -> stringResource(R.string.files_empty_file)
          else -> fileSize(content.bytes.toLong())
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (content.truncated) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      CopyButton(file.path, sensitive = credentials) { content.text }
    }
    Selectable(Modifier.weight(1f)) {
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        items(lines.size) { i -> Text(lines[i], fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      }
    }
  }
}

private class Preview(val image: ImageBitmap?, val width: Int, val height: Int)

/** [bytes] decoded no larger than [TalosFiles.PREVIEW_SIDE] on a side, with the size the image has on the machine. */
private fun decode(bytes: ByteArray): Preview {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return Preview(null, 0, 0)
  val sampled = BitmapFactory.Options().apply { inSampleSize = TalosFiles.sampleSize(bounds.outWidth, bounds.outHeight) }
  return Preview(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampled)?.asImageBitmap(), bounds.outWidth, bounds.outHeight)
}

/** An image of a machine, fitted to the width of the page under what it is; one too large to read whole shows its facts alone. */
@Composable
fun ImageFile(file: TalosPath.File, content: FileContent.Image) {
  val target = FileTarget(file.path, file.size, content.type)
  val bytes = content.bytes
  val preview by produceState<Preview?>(null, bytes) { value = bytes?.let { withContext(Dispatchers.Default) { decode(it) } } }
  val shown = preview
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
    val image = shown?.image
    FileFacts(
      target,
      dimensions = shown?.takeIf { it.image != null }?.let { stringResource(R.string.files_image_size, it.width, it.height) },
      note =
        when {
          bytes == null -> stringResource(R.string.files_image_too_large, TalosFiles.IMAGE_CAP / (1024 * 1024))
          shown != null && image == null -> stringResource(R.string.files_image_unreadable)
          else -> null
        },
    )
    if (image != null) Image(image, contentDescription = file.name, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
  }
}

/**
 * What a file is, when its content is not on show as text: its name on a line of its own,
 * then its size and type, then one sentence on what Lookout does with it.
 */
@Composable
fun FileFacts(target: FileTarget, modifier: Modifier = Modifier, dimensions: String? = null, note: String? = if (target.type.kind == FileKind.BINARY) stringResource(R.string.files_no_preview) else null) {
  Column(modifier) {
    Selectable { Text(target.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
    Text(
      listOfNotNull(fileSize(target.size), target.type.mime, dimensions).joinToString(" · "),
      fontFamily = Mono,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 4.dp),
    )
    if (target.credentials != null) {
      CredentialsMark(target.credentials, Modifier.padding(top = 12.dp))
      Note(stringResource(R.string.files_credentials_note), Modifier.padding(top = 4.dp))
    } else {
      if (note != null) Note(note, Modifier.padding(top = 12.dp))
      if (target.type.kind != FileKind.TEXT) Note(stringResource(R.string.files_unlock_note), Modifier.padding(top = 4.dp))
    }
  }
}

/** The mark of a file that holds credentials, the same on its row and on its page: a lock, the word, and why. */
@Composable
fun CredentialsMark(why: Txt, modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    Text(stringResource(R.string.files_credentials, why.text()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * A file that holds credentials, before the unlock: what it is and why it is held back, then
 * what happened to the last try, or that this phone has no screen lock to ask for.
 */
@Composable
fun LockedFile(target: FileTarget, unlockable: Boolean, failure: String?) {
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
    FileFacts(target)
    if (!unlockable) Text(stringResource(R.string.files_credentials_no_lock), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
    else if (failure != null) Selectable { Text(stringResource(R.string.files_not_shown, failure), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
  }
}

/**
 * Keeps the window out of screenshots and of the recent apps while [on]: what it shows is
 * credentials. Counted per window, so a screen that leaves does not clear the flag under the one
 * that comes in, both secure.
 */
@Composable
fun SecureWindow(on: Boolean) {
  val window = LocalActivity.current?.window ?: return
  DisposableEffect(window, on) {
    if (on) {
      val holders = (secureHolders[window] ?: 0) + 1
      secureHolders[window] = holders
      if (holders == 1) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    onDispose {
      if (on) {
        val holders = (secureHolders[window] ?: 1) - 1
        if (holders > 0) secureHolders[window] = holders
        else {
          secureHolders.remove(window)
          window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
      }
    }
  }
}

/** How many screens of each window ask for [SecureWindow]; touched on the main thread only. */
private val secureHolders = WeakHashMap<Window, Int>()

/** A file of a directory that has no preview: what it is, and the two things it can do. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSheet(target: FileTarget, onDownload: () -> Unit, onShare: () -> Unit, onDismiss: () -> Unit) {
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      FileFacts(target, Modifier.padding(bottom = 8.dp))
      Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.files_download)) }
      FilledTonalButton(onClick = onShare, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.files_share)) }
    }
  }
}

/** A transfer on its way, above the action bar that cancels it: the file by its name, a bar that fills, and how far it is. */
@Composable
fun TransferLine(running: TransferProgress) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(running.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    LinearProgressIndicator(progress = { if (running.size > 0) (running.received.toFloat() / running.size).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
    Text(
      stringResource(if (running.shared) R.string.files_reading_to_share else R.string.files_downloading, fileSize(running.received), fileSize(running.size)),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
