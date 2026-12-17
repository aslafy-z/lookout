package casa.nerds.lookout.ui.logs

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.copyToClipboard
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The menu of a log, the one place for what is done with its lines and for every switch of how
 * they show: Copy the lines on screen ([copy], asked at the tap), Share or Save to… them as a
 * file named from [nameParts], then the switches remembered for every log, "Wrap long lines" and
 * "Colors from the log" ([casa.nerds.lookout.store.LogSettings]), and "Structured" for this log
 * when its lines can be read apart ([structured] is its state, null when they cannot). A later
 * option is one more switch here. At a large font the clock's choices ([time]) lead the menu,
 * and its button carries the clock's dot. Share and Save write the file to the cache first, so
 * the lines are the ones shown at the tap and survive the trip to the picker; it is deleted once
 * the share sheet or the picker returns. [lines] is asked at the tap. [onResult] gets what to
 * say: a confirmation, or a failure with true. "Oldest line" ([oldest]) ends it, by its anchor,
 * where the thumb is.
 */
@Composable
fun LogMenu(nameParts: List<String?>, lines: () -> String, copy: () -> String, onResult: (String, Boolean) -> Unit, structured: Boolean? = null, onStructured: () -> Unit = {}, time: LogTime? = null, oldest: (() -> Unit)? = null) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val colors by app.logSettings.colors.collectAsStateWithLifecycle()
  val wrap by app.logSettings.wrap.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val result by rememberUpdatedState(onResult)
  var open by rememberSaveable { mutableStateOf(false) }
  // The file waiting for the share sheet or the picker to return, kept across a recreation.
  var pending by rememberSaveable { mutableStateOf<String?>(null) }

  fun failed(e: Exception) = result(context.getString(R.string.logs_export_failed, e.message ?: e::class.simpleName), true)

  val share =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      pending?.let { File(it).delete() }
      pending = null
    }
  // A type no extension maps to: with text/plain the picker would name the file `.log.txt`.
  val save =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-log")) { uri ->
      val file = pending?.let(::File)
      pending = null
      if (file != null) {
        scope.launch {
          try {
            if (uri != null) {
              withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } } }
              result(context.getString(R.string.logs_saved), false)
            }
          } catch (e: Exception) {
            failed(e)
          } finally {
            withContext(Dispatchers.IO) { file.delete() }
          }
        }
      }
    }

  fun export(then: (File) -> Unit) {
    val name = LogExport.fileName(nameParts, Instant.now())
    val text = lines()
    scope.launch {
      try {
        val file = withContext(Dispatchers.IO) { writeExport(context, name, text) }
        pending = file.path
        // The share sheet and the picker are screens of the app's own: coming back must not lock it.
        app.lock.ownTrip()
        then(file)
      } catch (e: Exception) {
        failed(e)
      }
    }
  }

  Box {
    BarButton(painterResource(R.drawable.ic_more), stringResource(R.string.logs_menu), { open = true }, on = time?.notLive == true, dot = time?.previous != null, state = time?.let { runState(it) })
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      time?.takeIf { LogRangeDesign.clock }?.let {
        TimeItems(it) { open = false }
        HorizontalDivider()
      }
      val copied = stringResource(R.string.logs_lines)
      DropdownMenuItem(
        text = { Text(stringResource(R.string.logs_copy)) },
        onClick = {
          open = false
          copyToClipboard(context, copied, copy())
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.logs_share)) },
        onClick = {
          open = false
          export { file -> share.launch(shareIntent(context, file)) }
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.logs_save)) },
        onClick = {
          open = false
          export { file -> save.launch(file.name) }
        },
      )
      HorizontalDivider()
      DropdownMenuItem(
        text = { Text(stringResource(R.string.logs_colors)) },
        // The menu stays open: on a log with no colors the switch is all that shows the change.
        onClick = { app.logSettings.setColors(!colors) },
        trailingIcon = { Switch(checked = colors, onCheckedChange = null) },
        modifier = Modifier.semantics {
          role = Role.Switch
          toggleableState = ToggleableState(colors)
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.logs_wrap)) },
        // The menu stays open: the switch says the change where the lines are short.
        onClick = { app.logSettings.setWrap(!wrap) },
        trailingIcon = { Switch(checked = wrap, onCheckedChange = null) },
        modifier = Modifier.semantics {
          role = Role.Switch
          toggleableState = ToggleableState(wrap)
        },
      )
      structured?.let { on ->
        DropdownMenuItem(
          text = { Text(stringResource(R.string.logs_structured)) },
          onClick = onStructured,
          trailingIcon = { Switch(checked = on, onCheckedChange = null) },
          modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(on)
          },
        )
      }
      oldest?.let { go ->
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text(stringResource(R.string.logs_oldest)) },
          onClick = {
            open = false
            go()
          },
        )
      }
    }
  }
}

/** Writes [text] to `exports/[name]` in the cache, after deleting what an earlier export left there. */
private fun writeExport(context: Context, name: String, text: String): File {
  val dir = File(context.cacheDir, EXPORTS)
  dir.listFiles()?.forEach { it.delete() }
  dir.mkdirs()
  return File(dir, name).apply { writeText(text) }
}

/** The share sheet for [file]: the app picked there may read it, and no other. */
private fun shareIntent(context: Context, file: File): Intent {
  val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
  val send =
    Intent(Intent.ACTION_SEND)
      .setType("text/plain")
      .putExtra(Intent.EXTRA_STREAM, uri)
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  // The clip carries the grant through the chooser to the app picked, and lets the sheet preview the file.
  send.clipData = ClipData.newRawUri(file.name, uri)
  return Intent.createChooser(send, null)
}

/** The directory of the cache the FileProvider serves (`res/xml/file_paths.xml`). */
private const val EXPORTS = "exports"
