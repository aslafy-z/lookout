package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The one plain sentence of a failed read, [ReadFailure.told], in words. */
@Composable
fun ReadFailure.line(@StringRes other: Int? = null): String = told(other).text()

/** How a failure is told. */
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

/** Whether the cure of a failure of this kind is on the cluster's page: a new kubeconfig, a certificate, a sign-in. */
val FailureKind.curedOnCluster: Boolean
  get() =
    when (this) {
      FailureKind.UNTRUSTED,
      FailureKind.WRONG_NAME,
      FailureKind.SERVER_EXPIRED,
      FailureKind.TLS,
      FailureKind.CLIENT_REFUSED,
      FailureKind.CERTIFICATE_ENDED,
      FailureKind.SIGN_IN,
      FailureKind.CREDENTIALS -> true
      else -> false
    }

/** What [ReadFailure] said in its own words, when its sentence is not already those words. */
@Composable
private fun ReadFailure.cause(): String? = said.text().takeIf { kind != FailureKind.OTHER }

/** A time of today as its hour, of another day with its weekday. */
fun clockTime(epochMillis: Long): String {
  val at = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
  return DateTimeFormatter.ofPattern(if (at.toLocalDate() == LocalDate.now()) "HH:mm" else "EEE HH:mm").format(at)
}

@Composable
private fun FailureGlyph(tone: FailureTone, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 12.dp) {
  HealthGlyph(if (tone == FailureTone.DEGRADED) Health.WARN else Health.FAIL, modifier, size)
}

@Composable
private fun sentenceColor(tone: FailureTone): Color = if (tone == FailureTone.FAILING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface

/**
 * Nothing of a page or a pane could be read: the glyph of its [tone] at the size of an icon, the
 * [message] in the row title slot, what the failure said ([cause]) in full under it, and the one
 * action that can help: Retry ([onRetry]) when it may pass, else [onOpenCluster] where the cure
 * is on the cluster's page.
 */
@Composable
fun FailedPage(message: String, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED, cause: String? = null, onRetry: (() -> Unit)? = null, onOpenCluster: (() -> Unit)? = null) {
  Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    FailureGlyph(tone, size = 24.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      if (cause == null) Selectable { Text(message, style = MaterialTheme.typography.titleMedium, color = sentenceColor(tone)) }
      else Text(message, style = MaterialTheme.typography.titleMedium, color = sentenceColor(tone))
      cause?.let {
        Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
          Selectable { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp)) }
        }
      }
      when {
        tone == FailureTone.DEGRADED && onRetry != null -> OutlinedButton(onRetry, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.read_retry)) }
        tone == FailureTone.FAILING && onOpenCluster != null -> OutlinedButton(onOpenCluster, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.failure_open_cluster)) }
      }
    }
  }
}

/** [failure] as [FailedPage]: its sentence ([other] wraps one of no known kind), its tone and its own words. */
@Composable
fun FailedPage(failure: ReadFailure, modifier: Modifier = Modifier, @StringRes other: Int? = null, onRetry: (() -> Unit)? = null, onOpenCluster: (() -> Unit)? = null) {
  FailedPage(failure.line(other), modifier, failure.kind.tone(), failure.cause(), onRetry, onOpenCluster?.takeIf { failure.kind.curedOnCluster })
}

/**
 * The line of a failure in a part of a page, where [Reading] had its spinner: the glyph of its
 * [tone], the [message], and Retry at the end when it may pass. With a [fold], the sentence and
 * a chevron are one tap target that unfolds it under the sentence.
 */
@Composable
private fun FailureLine(message: String, modifier: Modifier, tone: FailureTone, onRetry: (() -> Unit)?, unfolded: Boolean, fold: (@Composable ColumnScope.() -> Unit)?) {
  var open by rememberSaveable { mutableStateOf(unfolded) }
  Column(modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.Top) {
      Row(
        Modifier.weight(1f)
          .heightIn(min = 48.dp)
          .then(if (fold != null) Modifier.clip(Corners.inset).clickable(onClickLabel = stringResource(if (open) R.string.details_fold else R.string.details_unfold)) { open = !open } else Modifier)
          .padding(vertical = 16.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { FailureGlyph(tone) }
        val text = @Composable { Text(message, style = MaterialTheme.typography.bodySmall, color = sentenceColor(tone)) }
        Box(Modifier.weight(1f)) { if (fold == null) Selectable { text() } else text() }
        if (fold != null) FoldChevron(open, Modifier.size(16.dp), describe = false)
      }
      if (onRetry != null && tone == FailureTone.DEGRADED) {
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).padding(start = 4.dp)) { Text(stringResource(R.string.read_retry)) }
      }
    }
    if (open && fold != null) Column(Modifier.padding(start = 24.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = fold)
  }
}

/**
 * A part of a page that failed to read (a chart, a section, a card, a field of a sheet that
 * reads, a log before its first line), in the place of its content: the glyph of its [tone],
 * the [message], what the failure said ([cause]) folded under it ([unfolded] on the page of what
 * failed), and Retry when it may pass.
 */
@Composable
fun FailedPart(message: String, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED, cause: String? = null, onRetry: (() -> Unit)? = null, unfolded: Boolean = false) {
  FailureLine(message, modifier, tone, onRetry, unfolded, cause?.let { { Selectable { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } })
}

/** [failure] as [FailedPart]: its sentence ([other] wraps one of no known kind), its tone and its own words. */
@Composable
fun FailedPart(failure: ReadFailure, modifier: Modifier = Modifier, @StringRes other: Int? = null, onRetry: (() -> Unit)? = null, unfolded: Boolean = false) {
  FailedPart(failure.line(other), modifier, failure.kind.tone(), failure.cause(), onRetry, unfolded)
}

/**
 * Some of the things a part reads from did not answer: [summary] counts them on the line of a
 * [FailedPart], and its fold names each with why ([failed], a name and its sentence).
 */
@Composable
fun PartialFailure(summary: String, failed: List<Pair<String, String>>, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED) {
  FailureLine(summary, modifier, tone, null, false) {
    Selectable {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        failed.forEach { (name, why) ->
          Column {
            Text(name, fontFamily = Mono, style = MaterialTheme.typography.labelMedium)
            RowProblem(why)
          }
        }
      }
    }
  }
}

/**
 * The last read failed while what was read before stays on screen: a strip at the top of the
 * content, under the header, filled with the container of its [tone], that says since when the
 * content is old ([since], the wall clock of the last read that answered) and why, with Retry
 * when it may pass.
 */
@Composable
fun StaleBanner(message: String, since: Long?, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED, onRetry: (() -> Unit)? = null) {
  val colors = LookoutTheme.colors
  val fill = if (tone == FailureTone.DEGRADED) colors.healthWarnContainer else MaterialTheme.colorScheme.errorContainer
  val on = if (tone == FailureTone.DEGRADED) colors.onHealthWarnContainer else MaterialTheme.colorScheme.onErrorContainer
  Surface(color = fill, contentColor = on, modifier = modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box(Modifier.padding(top = 16.dp).size(16.dp), contentAlignment = Alignment.Center) { FailureGlyph(tone) }
      val words = if (since != null && since > 0) stringResource(R.string.failure_as_of, clockTime(since), message) else message
      Text(words, style = MaterialTheme.typography.bodySmall, color = on, modifier = Modifier.weight(1f).padding(vertical = 16.dp))
      if (onRetry != null && tone == FailureTone.DEGRADED) {
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = on)) { Text(stringResource(R.string.read_retry)) }
      }
    }
  }
}

/** [failure] as [StaleBanner]: its sentence ([other] wraps one of no known kind) and its tone. */
@Composable
fun StaleBanner(failure: ReadFailure, since: Long?, modifier: Modifier = Modifier, @StringRes other: Int? = null, onRetry: (() -> Unit)? = null) {
  StaleBanner(failure.line(other), since, modifier, failure.kind.tone(), onRetry)
}

/**
 * Why the thing of a row failed, as the row's second line: the row's glyph tells the tone, so
 * the words take the failing color only when it is red, never amber.
 */
@Composable
fun RowProblem(text: String, modifier: Modifier = Modifier, tone: FailureTone = FailureTone.DEGRADED, maxLines: Int = Int.MAX_VALUE) {
  Text(text, style = MaterialTheme.typography.bodySmall, color = if (tone == FailureTone.FAILING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, maxLines = maxLines, modifier = modifier)
}

/**
 * A sheet's dry run or write that was refused, above its button: a block filled with the
 * error container, the diamond, [message] and what the server said ([said]) in full.
 */
@Composable
fun Refusal(message: String, modifier: Modifier = Modifier, said: String? = null) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, modifier = modifier.fillMaxWidth()) {
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box(Modifier.padding(top = 2.dp).size(16.dp), contentAlignment = Alignment.Center) { FailureGlyph(FailureTone.FAILING) }
      Selectable(Modifier.weight(1f)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
          said?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
        }
      }
    }
  }
}
