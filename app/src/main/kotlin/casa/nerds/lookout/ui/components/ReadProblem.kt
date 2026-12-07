package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.theme.Mono

/**
 * The one plain sentence of a failed read: its kind's, with the next step. A failure of no
 * known kind is told in its own words, after [other] when given ("Cannot read the cluster: …").
 */
@Composable
fun ReadFailure.line(@StringRes other: Int? = null): String =
  if (kind == FailureKind.OTHER && other != null) stringResource(other, said.text()) else sentence.text()

/**
 * A failed read on the page of the thing that failed: its sentence in the failing color and,
 * folded under Details, the failure in its own words, to read and copy.
 */
@Composable
fun ReadProblem(failure: ReadFailure, modifier: Modifier = Modifier, @StringRes other: Int? = null) {
  Column(modifier) {
    Selectable { Text(failure.line(other), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    if (failure.kind != FailureKind.OTHER) {
      Details { Selectable { Text(failure.said.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
  }
}
