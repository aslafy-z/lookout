package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.store.ShellSettings
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.oidc.SignInFirst
import casa.nerds.lookout.ui.oidc.rememberSignIn
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * A shell in a terminal: the grid fills the screen, a row of extra keys sits on top of the
 * keyboard, and the size of the grid follows the keyboard and the rotation. When the session
 * ends the scrollback stays, and the keys give way to a button that opens a new shell.
 */
@Composable
internal fun TerminalScreen(key: ShellKey, onBack: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val viewModel: TerminalViewModel = viewModel(key = key.toString()) { TerminalViewModel(app, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val fontSize by app.shellSettings.fontSize.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val terminal = viewModel.terminal
  var unlockError by remember { mutableStateOf<String?>(null) }
  var debugSheet by remember { mutableStateOf(false) }
  // The Talos API has credentials of its own.
  val signIn = rememberSignIn(viewModel.cluster.takeIf { key.talos == null }, onSignedIn = viewModel::connect)

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding(navigationBar = LocalPane.current.large)) {
    ShellHeader(key, state.cluster, state.container, state.shell, onBack) {
      val smaller = stringResource(R.string.shell_font_smaller)
      val larger = stringResource(R.string.shell_font_larger)
      IconButton(onClick = { app.shellSettings.changeFontSize(-1) }, enabled = fontSize > ShellSettings.MIN_FONT, modifier = Modifier.semantics { contentDescription = smaller }) {
        Text("A−", fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
      }
      IconButton(onClick = { app.shellSettings.changeFontSize(1) }, enabled = fontSize < ShellSettings.MAX_FONT, modifier = Modifier.semantics { contentDescription = larger }) {
        Text("A+", fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
      }
      // An icon leaves the header's room to the pod or node name.
      val copyAll = stringResource(R.string.shell_copy_all)
      IconButton(onClick = { terminal.copyAll() }, modifier = Modifier.semantics { contentDescription = copyAll }) {
        Icon(painterResource(R.drawable.ic_copy), contentDescription = null)
      }
      ShellMenu(key, state.container) { debugSheet = true }
    }
    // In a pane the first column keeps off the divider, or the hinge in a book; the margin takes the grid's color.
    val inPane = if (LocalPane.current.span != null) Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(start = 8.dp) else Modifier
    terminal.Screen(fontSize, typing = state.live, modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).then(inPane))
    if (state.live) {
      TerminalKeysRow(
        ctrl = terminal.ctrl,
        onCtrl = { terminal.ctrl = !terminal.ctrl },
        onSend = { text ->
          viewModel.send(TerminalKeys.bytes(text, terminal.ctrl))
          terminal.ctrl = false
        },
        onCursor = terminal::cursor,
        onPaste = { clipboardText(context)?.let(terminal::paste) },
      )
    } else if (signIn != null) {
      SignInFirst(signIn, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    } else if (state.noShell && state.unlocked) {
      NoShellNotice(state.shell, onSh = viewModel::useSh, onAdd = { debugSheet = true })
    } else {
      Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.unlocked) Text(stringResource(R.string.shell_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        unlockError?.let { AnswerError(it, style = MaterialTheme.typography.bodySmall) }
        val title = stringResource(R.string.shell_connect_title)
        Button(
          onClick = {
            unlockError = null
            scope.launch {
              try {
                if (!state.unlocked) {
                  viewModel.unlock(requireUnlock(context, title, key.talos?.machine ?: "${key.namespace}/${key.pod} · ${state.container}", viewModel.cluster))
                }
                viewModel.connect()
              } catch (e: Exception) {
                unlockError = e.message
              }
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
          Text(stringResource(if (state.unlocked) R.string.shell_reconnect else R.string.shell_unlock_reconnect))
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
