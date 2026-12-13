package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.theme.Mono

/** The one plain sentence of a failed read, [ReadFailure.told], in words. */
@Composable
fun ReadFailure.line(@StringRes other: Int? = null): String = told(other).text()

/** How a failed read is told. */
enum class FailureTone {
  /** What should answer does not, for now: asking again may mend it. Amber, with Retry. */
  DEGRADED,

  /** The read cannot succeed until a person changes something (credentials, a certificate, a permission). Red, no Retry. */
  FAILING,
}

/** The tone of a failure of this kind: the way or the server failing is degraded, a refusal of who asks fails. */
fun FailureKind.tone(): FailureTone =
  when (this) {
    FailureKind.OFFLINE, FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.SERVER, FailureKind.OTHER -> FailureTone.DEGRADED
    FailureKind.UNTRUSTED,
    FailureKind.WRONG_NAME,
    FailureKind.SERVER_EXPIRED,
    FailureKind.TLS,
    FailureKind.CLIENT_REFUSED,
    FailureKind.CERTIFICATE_ENDED,
    FailureKind.SIGN_IN,
    FailureKind.CREDENTIALS,
    FailureKind.TALOS_CREDENTIALS,
    FailureKind.IMPERSONATION,
    FailureKind.ACT_AS_INVALID,
    FailureKind.FORBIDDEN -> FailureTone.FAILING
  }

/**
 * A read that failed, told the same way everywhere: the glyph of its [tone], the [message]
 * (which names the source once), the [cause] in its own words folded under Details, and Retry
 * when asking again may help ([onRetry] on a [FailureTone.DEGRADED] failure). The message and
 * Retry are centered on each other, so one line sits level with the button; the glyph stays on
 * the first line of words that wrap. Details goes under both, so unfolding it moves neither.
 */
@Composable
fun ReadFailed(message: String, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED, cause: String? = null, onRetry: (() -> Unit)? = null) {
  val line = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
  Column(modifier) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
      Row(Modifier.weight(1f), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        HealthGlyph(if (tone == FailureTone.DEGRADED) Health.WARN else Health.FAIL, Modifier.padding(top = ((line - GLYPH) / 2).coerceAtLeast(0.dp)), size = GLYPH)
        // Only the words take a long press, not the room after them.
        Box(Modifier.weight(1f)) { Selectable { Text(message, style = MaterialTheme.typography.bodySmall, color = if (tone == FailureTone.FAILING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) } }
      }
      if (onRetry != null && tone == FailureTone.DEGRADED) {
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).padding(start = 4.dp)) { Text(stringResource(R.string.read_retry)) }
      }
    }
    if (cause != null) Details(Modifier.padding(start = GLYPH + GAP)) { Selectable { Text(cause, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
  }
}

private val GLYPH = 12.dp
private val GAP = 8.dp

/** [failure] as [ReadFailed]: its sentence ([other] wraps one of no known kind), its tone, and what it said when the sentence is not its own words. */
@Composable
fun ReadFailed(failure: ReadFailure, modifier: Modifier = Modifier, @StringRes other: Int? = null, onRetry: (() -> Unit)? = null) {
  ReadFailed(failure.line(other), modifier, failure.kind.tone(), failure.said.text().takeIf { failure.kind != FailureKind.OTHER }, onRetry)
}
