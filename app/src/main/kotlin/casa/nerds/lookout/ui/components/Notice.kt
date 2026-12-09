package casa.nerds.lookout.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Glyph
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.NoticeColors
import java.time.Instant

/**
 * The one way Lookout tells a person what went wrong, what is old, what is missing or what a
 * change answered. Every footprint draws the same slots in the same order (icon, title with the
 * age of stale content, reason, parts, technical details, fixes) and only the container
 * changes, chosen by [Notice.presentation]:
 *
 * - expanded, a page with nothing to show or a change in a sheet: a rounded container, a faint
 *   wash and an edge of the tone, the first fix as a tonal button;
 * - compact, a page that keeps its last content: the same container, one line high, the first
 *   fix at its end, the rest unfolding in place;
 * - inline, a part of a page or a row: no container of its own, in its host's;
 * - note, a fact or an expected result: one gray line.
 *
 * [fixes] are what the screen can do: a fix of the notice without one is not shown. [now] dates
 * stale content.
 */
@Composable
fun NoticeView(notice: Notice, modifier: Modifier = Modifier, fixes: Map<Fix, () -> Unit> = emptyMap(), now: Instant = Instant.now()) {
  val shown = notice.fixes.filter { it in fixes }
  when (notice.presentation) {
    Presentation.EXPANDED -> Expanded(notice, shown, fixes, now, modifier)
    Presentation.COMPACT -> Compact(notice, shown, fixes, now, modifier)
    Presentation.INLINE -> if (notice.scope == Scope.ROW) RowNotice(notice, modifier) else Inline(notice, shown, fixes, now, modifier)
    Presentation.NOTE -> Note(notice, fixes[Fix.OPEN], modifier)
  }
}

/**
 * The fixes a page can do for a failed read: [retry], and, when the page can [navigate], the
 * pages where a person mends the credentials or sees the access of the selected cluster, and
 * the Talos page.
 */
@Composable
fun clusterFixes(navigate: ((NavKey) -> Unit)?, retry: (() -> Unit)?): Map<Fix, () -> Unit> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  return remember(navigate, retry, cluster) {
    buildMap {
      if (retry != null) put(Fix.RETRY, retry)
      if (navigate != null) {
        put(Fix.TALOS_SETTINGS) { navigate(TalosKey) }
        if (cluster != null) {
          val open = { navigate(ClusterKey(cluster)) }
          put(Fix.CLUSTER_SETTINGS, open)
          put(Fix.SIGN_IN, open)
          put(Fix.SEE_ACCESS, open)
        }
      }
    }
  }
}

@Composable
fun noticeColors(tone: Tone): NoticeColors =
  when (tone) {
    Tone.NEUTRAL -> LookoutTheme.colors.noticeNeutral
    Tone.POSITIVE -> LookoutTheme.colors.noticePositive
    Tone.CAUTION -> LookoutTheme.colors.noticeCaution
    Tone.CRITICAL -> LookoutTheme.colors.noticeCritical
  }

@DrawableRes
private fun Glyph.icon(): Int =
  when (this) {
    Glyph.STALE -> R.drawable.ic_notice_stale
    Glyph.DISCONNECTED -> R.drawable.ic_notice_disconnected
    Glyph.DENIED -> R.drawable.ic_notice_denied
    Glyph.REJECTED -> R.drawable.ic_notice_rejected
    Glyph.FAILED -> R.drawable.ic_notice_failed
    Glyph.PARTIAL -> R.drawable.ic_notice_partial
    Glyph.MANAGED -> R.drawable.ic_notice_managed
    Glyph.INFO -> R.drawable.ic_notice_info
    Glyph.SUCCESS -> R.drawable.ic_notice_success
  }

@Composable
private fun NoticeIcon(glyph: Glyph, tone: Tone, size: Dp, modifier: Modifier = Modifier) {
  Icon(painterResource(glyph.icon()), contentDescription = null, tint = noticeColors(tone).glyph, modifier = modifier.size(size))
}

@Composable
private fun Fix.label(n: Notice): String =
  when (this) {
    Fix.RETRY -> stringResource(R.string.read_retry)
    Fix.RECHECK -> stringResource(R.string.notice_fix_recheck)
    Fix.SIGN_IN -> stringResource(R.string.notice_fix_sign_in)
    Fix.CLUSTER_SETTINGS -> stringResource(R.string.notice_fix_cluster)
    Fix.TALOS_SETTINGS -> stringResource(R.string.notice_fix_talos)
    Fix.SEE_ACCESS -> stringResource(R.string.notice_fix_access)
    Fix.OPEN -> stringResource(R.string.notice_fix_open, n.source?.name?.text().orEmpty())
  }

/** What a person reads first: the time of the content when it is old, else the cause. */
@Composable
private fun Notice.headline(now: Instant): String = (freshness as? Freshness.Stale)?.let { stringResource(R.string.notice_stale, clockOf(it.since, now).text()) } ?: title.text()

/** The line under it: the cause and its explanation for old content, else the explanation. */
@Composable
private fun Notice.reason(): String? =
  if (freshness is Freshness.Stale) listOfNotNull(title.text(), body?.text()).joinToString(". ") else body?.text()

/** The live region a notice announces itself in: at once when something is blocked, else when the reader is idle. */
private fun Modifier.announced(tone: Tone): Modifier = semantics { liveRegion = if (tone == Tone.CRITICAL) LiveRegionMode.Assertive else LiveRegionMode.Polite }

@Composable
private fun Headline(n: Notice, now: Instant, large: Boolean, maxLines: Int = Int.MAX_VALUE) {
  val style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall
  val age = (n.freshness as? Freshness.Stale)?.let { ageOf(it.since, now).text() }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
    Text(n.headline(now), style = style, color = MaterialTheme.colorScheme.onSurface, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    // The age counts up every minute: kept out of what a screen reader hears, so the live region is not read again for it.
    if (age != null) Text(age, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.clearAndSetSemantics {})
  }
}

@Composable
private fun Body(text: String, large: Boolean, maxLines: Int = Int.MAX_VALUE) {
  Text(text, style = if (large) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** What the server or the client said, folded under "Technical details": Mono, selectable, with Copy. */
@Composable
private fun TechnicalDetails(detail: String) {
  var open by rememberSaveable { mutableStateOf(false) }
  val label = stringResource(R.string.notice_details)
  Column {
    Row(
      Modifier.clip(Corners.inset).clickable(onClickLabel = stringResource(if (open) R.string.details_fold else R.string.details_unfold)) { open = !open }.heightIn(min = 48.dp).padding(end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      FoldChevron(open, Modifier.size(16.dp), describe = false)
    }
    if (open) {
      Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.Top) {
          Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) { Text(detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
          CopyButton(label) { detail }
        }
      }
    }
  }
}

/** The fixes shown: the first as a tonal button when [buttons], the rest as text buttons, all in the one accent. */
@Composable
private fun Fixes(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, buttons: Boolean) {
  if (shown.isEmpty()) return
  // Text buttons line their words up with the text above them.
  FlowRow(if (buttons) Modifier else Modifier.offset(x = (-12).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    shown.forEachIndexed { i, fix ->
      val onClick = run.getValue(fix)
      if (buttons && i == 0) FilledTonalButton(onClick) { Text(fix.label(n)) } else TextButton(onClick) { Text(fix.label(n)) }
    }
  }
}

/** The parts of a partial result, each with its own icon and words. */
@Composable
private fun Parts(n: Notice) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    n.parts.forEach { p ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NoticeIcon(p.glyph, p.tone, 16.dp, Modifier.padding(top = 2.dp))
        Column {
          Text(p.title.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
          p.body?.let { Body(it.text(), large = false) }
        }
      }
    }
  }
}

@Composable
private fun ColumnScope.Slots(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, large: Boolean) {
  Headline(n, now, large)
  n.reason()?.let { Body(it, large) }
  if (n.parts.isNotEmpty()) Parts(n)
  n.detail?.let { TechnicalDetails(it.text()) }
  Fixes(n, shown, run, buttons = large)
}

@Composable
private fun Container(colors: NoticeColors, modifier: Modifier, content: @Composable () -> Unit) {
  Surface(shape = Corners.card, color = colors.wash, border = BorderStroke(1.dp, colors.edge), modifier = modifier.fillMaxWidth(), content = content)
}

@Composable
private fun Expanded(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, modifier: Modifier) {
  val tone = n.loudest
  Container(noticeColors(tone), modifier.announced(tone)) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      NoticeIcon(n.glyph, tone, 24.dp)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Slots(n, shown, run, now, large = true) }
    }
  }
}

/**
 * One line under the header: the icon, the headline and the reason cut to a line, the first fix
 * at its end. A tap on the line unfolds the whole reason, the parts, the details and every fix
 * under it; the details are outside the tapped line, so they stay selectable.
 */
@Composable
private fun Compact(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, modifier: Modifier) {
  val tone = n.loudest
  var open by rememberSaveable { mutableStateOf(false) }
  Container(noticeColors(tone), modifier.padding(horizontal = 16.dp, vertical = 8.dp).announced(tone)) {
    Column {
      Row(
        Modifier.clickable(onClickLabel = stringResource(if (open) R.string.notice_less else R.string.notice_more)) { open = !open }
          .heightIn(min = 48.dp)
          // A text button brings its own inset at the end; the words alone keep the container's.
          .padding(start = 12.dp, end = if (open || shown.isEmpty()) 12.dp else 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = if (open) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        NoticeIcon(n.glyph, tone, 20.dp, if (open) Modifier.padding(top = 2.dp) else Modifier)
        Column(Modifier.weight(1f)) {
          Headline(n, now, large = false, maxLines = if (open) Int.MAX_VALUE else 1)
          n.reason()?.let { Body(it, large = false, maxLines = if (open) Int.MAX_VALUE else 1) }
        }
        if (!open) shown.firstOrNull()?.let { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } }
      }
      if (open && (n.parts.isNotEmpty() || n.detail != null || shown.isNotEmpty())) {
        Column(Modifier.padding(start = 44.dp, end = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (n.parts.isNotEmpty()) Parts(n)
          n.detail?.let { TechnicalDetails(it.text()) }
          Fixes(n, shown, run, buttons = false)
        }
      }
    }
  }
}

/** A part of a page, in its host's container: the same slots on the host's edge, no box of its own. */
@Composable
private fun Inline(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, modifier: Modifier) {
  val tone = n.loudest
  Row(modifier.fillMaxWidth().announced(tone), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    NoticeIcon(n.glyph, tone, 20.dp, Modifier.padding(top = 2.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { Slots(n, shown, run, now, large = false) }
  }
}

/** A row's own line: a gray icon and the title, the row's glyph carrying its health. */
@Composable
private fun RowNotice(n: Notice, modifier: Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    NoticeIcon(n.glyph, Tone.NEUTRAL, 16.dp)
    Text(n.title.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * A fact or an expected result: one sentence that wraps and is never cut, the title in the first
 * text color and the explanation after it in the second, a 16 dp icon (gray, green for a
 * result), on the container gray. When it opens what it names ([open]), the whole note is the
 * target, with a chevron.
 */
@Composable
private fun Note(n: Notice, open: (() -> Unit)?, modifier: Modifier) {
  val title = n.title.text()
  val body = n.body?.text()
  val words = buildAnnotatedString {
    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(title) }
    if (body != null) append(if (title.endsWith('.')) " " else ". ", body)
  }
  // The icon sits on the first line when the words wrap, the chevron in the middle.
  val firstLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
  val label = if (open != null) Fix.OPEN.label(n) else null
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
    Row(
      (if (open != null) Modifier.clickable(onClickLabel = label, onClick = open) else Modifier).heightIn(min = if (open != null) 48.dp else 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      NoticeIcon(n.glyph, n.tone, 16.dp, Modifier.padding(top = ((firstLine - 16.dp) / 2).coerceAtLeast(0.dp)))
      Text(words, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
      if (open != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically).size(16.dp))
    }
  }
}
