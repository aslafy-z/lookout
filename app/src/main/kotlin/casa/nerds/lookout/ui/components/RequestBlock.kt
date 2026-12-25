package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/** The most characters of a body that stays in view: two or three lines of a phone, as a scale or a restart sends. */
private const val BODY_IN_VIEW = 120

/** Whether [body] is folded under its request, which leaves the sheet its figures and its button. */
internal fun foldsBody(body: String): Boolean = body.length > BODY_IN_VIEW

/** [requests] as text, whole, folded or not. */
internal fun requestText(requests: List<Sent>): String = requests.joinToString("\n") { listOfNotNull("${it.method} ${it.path}", it.body).joinToString("\n") }

/** The exact requests a sheet is about to send, in order: method and path always in view, a long body folded under them. */
@Composable
fun RequestBlock(requests: List<Sent>) =
  RequestFrame({ requestText(requests) }) {
    requests.forEach { one ->
      RequestLines("${one.method} ${one.path}")
      one.body?.let { body ->
        val lines = body.lines().size
        if (!foldsBody(body)) RequestLines(body)
        else Details(title = if (lines > 1) pluralStringResource(R.plurals.request_body, lines, lines) else stringResource(R.string.request_body_long, body.length)) { RequestLines(body) }
      }
    }
  }

/** A call that is not of the Kubernetes API, as [shown]: the Talos API's are a method and a few fields. */
@Composable
fun RequestBlock(shown: String) = RequestFrame({ shown }) { RequestLines(shown) }

@Composable
private fun RequestLines(text: String) = Selectable { Text(text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }

@Composable
private fun RequestFrame(copied: () -> String, content: @Composable ColumnScope.() -> Unit) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
      Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.write_request), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
      }
      CopyButton(stringResource(R.string.copy_request), text = copied)
    }
  }
}
