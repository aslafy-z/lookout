package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    FailureKind.FORBIDDEN -> FailureTone.FAILING
  }

/**
 * A read that failed, told the same way everywhere: the glyph of its [tone], the [message]
 * (which names the source once), the [cause] in its own words folded under Details, and Retry
 * when asking again may help ([onRetry] on a [FailureTone.DEGRADED] failure).
 */
@Composable
fun ReadFailed(message: String, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED, cause: String? = null, onRetry: (() -> Unit)? = null) {
  Row(modifier, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(if (tone == FailureTone.DEGRADED) Health.WARN else Health.FAIL, Modifier.padding(top = 4.dp))
    Column(Modifier.weight(1f)) {
      Selectable { Text(message, style = MaterialTheme.typography.bodySmall, color = if (tone == FailureTone.FAILING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
      if (cause != null) Details { Selectable { Text(cause, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
    if (onRetry != null && tone == FailureTone.DEGRADED) {
      TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).padding(start = 4.dp)) { Text(stringResource(R.string.read_retry)) }
    }
  }
}

/** [failure] as [ReadFailed]: its sentence ([other] wraps one of no known kind), its tone, and what it said when the sentence is not its own words. */
@Composable
fun ReadFailed(failure: ReadFailure, modifier: Modifier = Modifier, @StringRes other: Int? = null, onRetry: (() -> Unit)? = null) {
  ReadFailed(failure.line(other), modifier, failure.kind.tone(), failure.said.text().takeIf { failure.kind != FailureKind.OTHER }, onRetry)
}
