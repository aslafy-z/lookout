package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Command
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/** A [command] for a computer, where Lookout does not do it itself: a [casa.nerds.lookout.kube.Fetch] on a read-only cluster, the roll back of a Helm release. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandSheet(command: Command, onDone: () -> Unit) {
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(stringResource(command.title))
      Text(stringResource(command.line), style = MaterialTheme.typography.bodyMedium)
      CommandLine(command.text)
    }
  }
}

/** A command to run on a computer, to select or to copy whole. */
@Composable
internal fun CommandLine(text: String) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Selectable(Modifier.weight(1f)) { Text(text, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
      CopyButton(stringResource(R.string.command_copy)) { text }
    }
  }
}
