package casa.nerds.lookout.ui.shell

import android.content.Context
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.kube.KubeDebug
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.NotSelectable
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.copyToClipboard
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners

/** A shell in one container, as a terminal or in line mode, as [key] asks. Leaving a node shell first asks what becomes of its pod. */
@Composable
fun ShellScreen(key: ShellKey, onBack: () -> Unit) {
  val leave = leavingNodeShell(key, onBack)
  if (key.terminal) TerminalScreen(key, leave) else LineShellScreen(key, leave)
}

/**
 * The header of a shell screen: the pod, or the node of a node shell, next to the screen's own actions, then on a line
 * of its own in which [container] of which [cluster] the [shell] runs. A Talos debug shell names its machine, then its
 * profile and image.
 */
@Composable
internal fun ShellHeader(key: ShellKey, cluster: String, container: String, shell: List<String>, onBack: () -> Unit, actions: @Composable () -> Unit) {
  Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
      Box(Modifier.weight(1f)) {
        Selectable { Text(key.node ?: key.pod, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
      }
      actions()
    }
    Text(
      when {
        key.talos != null -> listOf(stringResource(R.string.talos_debug_header), key.talos.run.profile.name, key.talos.run.image, cluster)
        key.node != null -> listOf(stringResource(R.string.node_shell_header), cluster, shell.joinToString(" "), key.namespace, key.pod)
        else -> listOf(key.namespace, container, cluster, shell.joinToString(" "))
      }.joinToString(" · "),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      // Under the row, at the width of the screen: the actions take none of it, so the image or the pod reads whole.
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 16.dp),
    )
  }
}

/**
 * A line-mode shell: every line typed runs as a command of its own and shows as a block, the
 * newest at the bottom above the input. What is typed here stays out of the keyboard's
 * learning, and out of the state Android saves for the screen.
 */
@Composable
private fun LineShellScreen(key: ShellKey, onBack: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val viewModel: ShellViewModel = viewModel(key = key.toString()) { ShellViewModel(app, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var input by remember { mutableStateOf(TextFieldValue("")) }
  var unlockError by remember { mutableStateOf<String?>(null) }
  var debugSheet by remember { mutableStateOf(false) }
  val list = rememberLazyListState()
  val focus = remember { FocusRequester() }
  ResizeForKeyboard()
  // The keyboard comes up with the input: with the screen, after an unlock, and once a debug container gives a shell.
  LaunchedEffect(state.unlocked, state.noShell) { if (state.unlocked && !state.noShell) focus.requestFocus() }
  val rows = remember(state.blocks) { rowsOf(state.blocks).asReversed() }
  val send = {
    if (input.text.isNotBlank() && !state.running) {
      viewModel.run(input.text)
      input = TextFieldValue("")
      scope.launch { list.scrollToItem(0) }
    }
  }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ShellHeader(key, state.cluster, state.container, state.shell, onBack) {
      val session = stringResource(R.string.shell_session)
      TextButton(onClick = { copyToClipboard(context, session, state.blocks.joinToString("\n\n") { textOf(context, it) }) }, enabled = state.blocks.isNotEmpty()) {
        Text(stringResource(R.string.shell_copy_all))
      }
      ShellMenu(key, state.container) { debugSheet = true }
    }
    Text(stringResource(R.string.shell_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
    Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
      if (rows.isEmpty()) {
        Text(stringResource(R.string.shell_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
      } else {
        // Laid out from the bottom, so the list stays on the newest line as output comes in. One selection runs across the session.
        Selectable(Modifier.fillMaxSize()) {
          LazyColumn(state = list, modifier = Modifier.fillMaxSize(), reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) { items(rows) { RowOf(it) } }
        }
      }
    }
    if (!state.unlocked) {
      Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.shell_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        unlockError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        val title = stringResource(R.string.shell_connect_title)
        Button(
          onClick = {
            unlockError = null
            scope.launch {
              try {
                requireUnlock(context, title, "${key.namespace}/${key.pod} · ${state.container} · ${state.cluster}")
                viewModel.unlock()
              } catch (e: Exception) {
                unlockError = e.message
              }
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
          Text(stringResource(R.string.shell_unlock))
        }
      }
    } else if (state.noShell) {
      NoShellNotice(onAdd = { debugSheet = true })
    } else {
      val earlier = remember(state.blocks) { state.blocks.map { it.command }.asReversed().distinct() }
      if (earlier.isNotEmpty()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(earlier) { command ->
            SuggestionChip(onClick = { input = TextFieldValue(command, TextRange(command.length)) }, label = { Text(command, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis) })
          }
        }
      }
      Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
          Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
              if (input.text.isEmpty()) Text(stringResource(R.string.shell_input), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              NoImeLearning {
                BasicTextField(
                  value = input,
                  onValueChange = { input = it },
                  singleLine = true,
                  textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFamily = Mono),
                  cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                  keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Send),
                  keyboardActions = KeyboardActions(onSend = { send() }),
                  modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
              }
            }
          }
        }
        if (state.running) {
          Button(
            onClick = viewModel::stop,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(stringResource(R.string.shell_stop))
          }
        } else {
          Button(onClick = { send() }, enabled = input.text.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.shell_run)) }
        }
      }
    }
  }
  if (debugSheet) {
    DebugContainerSheet(ExecTarget(key.namespace, key.pod, key.container)) { name ->
      debugSheet = false
      name?.let(viewModel::useDebugContainer)
    }
  }
}

/**
 * The menu of a pod's shell screen: a debug container next to [key]'s container, even when it has
 * a shell. Nothing for a node shell, a Talos debug shell, or a shell already in a debug container.
 */
@Composable
internal fun ShellMenu(key: ShellKey, container: String, onDebug: () -> Unit) {
  if (key.node != null || key.talos != null || container.startsWith(KubeDebug.NAME_PREFIX)) return
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.actions_more)) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      DropdownMenuItem(
        text = { Text(stringResource(R.string.debug_title)) },
        onClick = {
          open = false
          onDebug()
        },
      )
    }
  }
}

/** What a shell screen shows in the place of its input when the image has no shell: the way to a debug container. */
@Composable
internal fun NoShellNotice(onAdd: () -> Unit) {
  Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.shell_no_shell), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.debug_title)) }
  }
}

/**
 * While this is shown the window keeps its place when the keyboard opens and reports the
 * keyboard as an inset, so the header stays on screen and the input sits above the keyboard.
 * Left alone, the window pans up to show a field at its bottom.
 */
@Composable
internal fun ResizeForKeyboard() {
  val window = LocalActivity.current?.window ?: return
  DisposableEffect(window) {
    val before = window.attributes.softInputMode
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    onDispose { window.setSoftInputMode(before) }
  }
}

/**
 * Text fields in [content] ask the keyboard to learn nothing from what is typed
 * (`IME_FLAG_NO_PERSONALIZED_LEARNING`) and to suggest and correct nothing, as it does for a
 * visible password: commands carry hostnames, paths and now and then a secret.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun NoImeLearning(content: @Composable () -> Unit) {
  InterceptPlatformTextInput(
    interceptor = { request, nextHandler ->
      nextHandler.startInputMethod(
        PlatformTextInputMethodRequest { attributes ->
          request.createInputConnection(attributes).also {
            attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            attributes.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
          }
        }
      )
    },
    content = content,
  )
}

/** One row of the session as the list shows it: a block is its command, its lines, then how it ended. */
private sealed interface ShellRow {
  data class Command(val block: ShellBlock) : ShellRow

  data class Cut(val count: Int) : ShellRow

  data class Output(val line: ShellLine) : ShellRow

  data class Foot(val end: ShellEnd?) : ShellRow
}

private fun rowsOf(blocks: List<ShellBlock>): List<ShellRow> = buildList {
  blocks.forEach { block ->
    add(ShellRow.Command(block))
    if (block.cut > 0) add(ShellRow.Cut(block.cut))
    block.lines.forEach { add(ShellRow.Output(it)) }
    add(ShellRow.Foot(block.end))
  }
}

@Composable
private fun RowOf(row: ShellRow) {
  val context = LocalContext.current
  when (row) {
    is ShellRow.Command ->
      Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$ ${row.block.command}", fontFamily = Mono, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        CopyButton(stringResource(R.string.shell_block)) { textOf(context, row.block) }
      }
    is ShellRow.Cut ->
      NotSelectable { Text(pluralStringResource(R.plurals.shell_cut, row.count, row.count), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(horizontal = 16.dp)) }
    is ShellRow.Output ->
      Text(
        row.line.text,
        fontFamily = Mono,
        style = MaterialTheme.typography.bodySmall,
        color = if (row.line.stderr) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.dp),
      )
    is ShellRow.Foot -> {
      val end = row.end
      Text(
        endOf(context, end),
        fontFamily = Mono,
        style = MaterialTheme.typography.labelMedium,
        color =
          when {
            end == null -> MaterialTheme.colorScheme.primary
            end.exit == 0 || end.stopped -> LookoutTheme.colors.textTertiary
            else -> MaterialTheme.colorScheme.error
          },
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
      )
    }
  }
}

/** The last line of a block: `exit 0 · 120 ms`, `stopped · 3.2 s`, or what went wrong. */
private fun endOf(context: Context, end: ShellEnd?): String {
  if (end == null) return context.getString(R.string.shell_running)
  val took = ShellBlocks.duration(end.durationMs)
  return when {
    end.stopped -> context.getString(R.string.shell_stopped, took)
    end.exit != null -> context.getString(R.string.shell_exit, end.exit, took)
    else -> context.getString(R.string.shell_problem, end.problem.orEmpty(), took)
  }
}

/** A block as a terminal would have printed it, with how it ended. */
private fun textOf(context: Context, block: ShellBlock): String =
  (listOf("$ ${block.command}") + block.lines.map { it.text } + endOf(context, block.end)).joinToString("\n")
