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
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Glyph
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.ui.theme.Mono

/** The one plain sentence of a failed read, [ReadFailure.told], in words. */
@Composable
fun ReadFailure.line(@StringRes other: Int? = null): String = told(other).text()

/** The tone of a failure of this kind: its notice's ([FailureKind.toNotice]), so a failed read and its notice never disagree. */
fun FailureKind.tone(): Tone = toNotice().tone

/**
 * A read that failed, told the same way everywhere: the glyph of its [tone], the [message]
 * (which names the source once), the [cause] in its own words folded under Details, and its one
 * fix: Retry when asking again may help ([onRetry] on a [Tone.CAUTION] failure), See access when
 * a role may not read it ([seeAccess] on a [Tone.NEUTRAL] one). The message and the fix are
 * centered on each other, so one line sits level with the button; the glyph stays on the first
 * line of words that wrap. Details goes under both, so unfolding it moves neither.
 */
@Composable
fun ReadFailed(message: String, modifier: Modifier = Modifier, tone: Tone = Tone.CAUTION, cause: String? = null, seeAccess: (() -> Unit)? = null, onRetry: (() -> Unit)? = null) {
  val line = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
  // The glyph grows with the font (HealthGlyph): its room here too.
  val glyph = GLYPH * LocalDensity.current.fontScale
  Column(modifier) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
      Row(Modifier.weight(1f), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        when (tone) {
          // A fact of the credentials, not a health: the gray icon its notice has.
          Tone.NEUTRAL, Tone.POSITIVE -> NoticeIcon(Glyph.DENIED, Tone.NEUTRAL, ICON, Modifier.padding(top = ((line - ICON) / 2).coerceAtLeast(0.dp)))
          else -> HealthGlyph(if (tone == Tone.CAUTION) Health.WARN else Health.FAIL, Modifier.padding(top = ((line - glyph) / 2).coerceAtLeast(0.dp)), size = GLYPH)
        }
        // Only the words take a long press, not the room after them.
        Box(Modifier.weight(1f)) { Selectable { Text(message, style = MaterialTheme.typography.bodySmall, color = if (tone == Tone.CRITICAL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) } }
      }
      val fix = when (readFailedFix(tone, onRetry != null, seeAccess != null)) {
        Fix.RETRY -> onRetry?.let { R.string.read_retry to it }
        Fix.SEE_ACCESS -> seeAccess?.let { R.string.notice_fix_access to it }
        else -> null
      }
      fix?.let { (label, onClick) -> TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).padding(start = 4.dp)) { Text(stringResource(label)) } }
    }
    if (cause != null) Details(Modifier.padding(start = (if (tone <= Tone.POSITIVE) ICON else glyph) + GAP)) { Selectable { Text(cause, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
  }
}

/** The one fix [ReadFailed] shows for a failure of [tone]: Retry on a caution, See access on a gray refusal, none on a critical one. */
fun readFailedFix(tone: Tone, retry: Boolean, seeAccess: Boolean): Fix? =
  when {
    tone == Tone.CAUTION && retry -> Fix.RETRY
    tone == Tone.NEUTRAL && seeAccess -> Fix.SEE_ACCESS
    else -> null
  }

/**
 * The fixes of a read of the Talos API: [retry] only. Its credentials are mended on the Talos
 * page and the cluster's access says nothing of a Talos role ([casa.nerds.lookout.data.onTalos]).
 */
fun talosFixes(retry: (() -> Unit)?): Map<Fix, () -> Unit> = retry?.let { mapOf(Fix.RETRY to it) }.orEmpty()

private val GLYPH = 12.dp
private val ICON = 16.dp
private val GAP = 8.dp

/** [failure] as [ReadFailed]: its sentence ([other] wraps one of no known kind), its tone, and what it said when the sentence is not its own words. */
@Composable
fun ReadFailed(failure: ReadFailure, modifier: Modifier = Modifier, @StringRes other: Int? = null, seeAccess: (() -> Unit)? = null, onRetry: (() -> Unit)? = null) {
  ReadFailed(failure.line(other), modifier, failure.kind.tone(), failure.said.text().takeIf { failure.kind != FailureKind.OTHER }, seeAccess, onRetry)
}
