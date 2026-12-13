package casa.nerds.lookout.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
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
import casa.nerds.lookout.ui.theme.NoticeLook
import casa.nerds.lookout.ui.theme.NoticeLookColors
import casa.nerds.lookout.ui.theme.noticeLookColors
import java.time.Duration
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
  val look = NoticeLooks.look
  if (look != NoticeLook.MAIN && notice.presentation != Presentation.NOTE && notice.scope != Scope.ROW) {
    when (notice.presentation) {
      Presentation.COMPACT -> LookNotice(notice, shown, fixes, now, modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp), look, LookFrame.STRIP)
      Presentation.INLINE -> LookNotice(notice, shown, fixes, now, modifier, look, LookFrame.INLINE)
      else -> LookNotice(notice, shown, fixes, now, modifier.readableWidth(), look, LookFrame.CARD)
    }
    return
  }
  when (notice.presentation) {
    Presentation.EXPANDED -> Expanded(notice, shown, fixes, now, modifier)
    Presentation.COMPACT -> Compact(notice, shown, fixes, now, modifier)
    Presentation.INLINE -> if (notice.scope == Scope.ROW) RowNotice(notice, modifier) else Inline(notice, shown, fixes, now, modifier)
    Presentation.NOTE -> Note(notice, shown.firstOrNull()?.let { it to fixes.getValue(it) }, modifier)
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

/**
 * The compact notice of a page whose last content stays while a read fails ([notice], null
 * while it reads). It slides in and out as the reads fail and pass, so the rows under it do
 * not jump, and shows what it said last while it leaves.
 */
@Composable
fun StaleStrip(notice: Notice?, fixes: Map<Fix, () -> Unit>) {
  var last by remember { mutableStateOf<Notice?>(null) }
  LaunchedEffect(notice) { notice?.let { last = it } }
  AnimatedVisibility(notice != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
    (notice ?: last)?.let { NoticeView(it, fixes = fixes, now = rememberNow()) }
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
    Fix.ALLOW_INSTALLS -> stringResource(R.string.notice_fix_allow_installs)
    Fix.SECURITY_SETTINGS -> stringResource(R.string.notice_fix_security_settings)
    Fix.RELEASE_PAGE -> stringResource(R.string.notice_fix_release_page)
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
private fun Headline(n: Notice, now: Instant, large: Boolean) {
  val style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall
  val age = (n.freshness as? Freshness.Stale)?.let { ageOf(it.since, now).text() }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
    Text(n.headline(now), style = style, color = MaterialTheme.colorScheme.onSurface)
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
      FoldChevron(open, describe = false)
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
  n.reason()?.let { Body(it, large, if (n.excerpt) EXCERPT_LINES else Int.MAX_VALUE) }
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
  Container(noticeColors(tone), modifier.readableWidth().announced(tone)) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      NoticeIcon(n.glyph, tone, 24.dp)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Slots(n, shown, run, now, large = true) }
    }
  }
}

/**
 * A strip under the header. Folded: the icon, the headline (for old content, when it was read)
 * on up to two lines, then the age and the reason on one line, the first fix at the end, or
 * under the words when large fonts leave no room beside them. A tap on the strip unfolds the
 * whole reason, the parts, the details and every fix under it, in a part that scrolls past a
 * share of the screen so the content under it keeps room; the details are outside the tapped
 * line, so they stay selectable.
 */
@Composable
private fun Compact(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, modifier: Modifier) {
  val tone = n.loudest
  var open by rememberSaveable { mutableStateOf(false) }
  val stacked = LocalDensity.current.fontScale >= STACKED_FONT
  val first = shown.firstOrNull()
  val besides = !open && !stacked && first != null
  Container(noticeColors(tone), modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp).animateContentSize().announced(tone)) {
    Column {
      Row(
        Modifier.clickable(onClickLabel = stringResource(if (open) R.string.notice_less else R.string.notice_more)) { open = !open }
          .heightIn(min = 48.dp)
          // A text button brings its own inset at the end; the words alone keep the container's.
          .padding(start = 12.dp, end = if (besides) 4.dp else 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = if (open) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        NoticeIcon(n.glyph, tone, 20.dp, if (open) Modifier.padding(top = 2.dp) else Modifier)
        Column(Modifier.weight(1f)) {
          if (open) {
            Headline(n, now, large = false)
            n.reason()?.let { Body(it, large = false) }
          } else {
            Text(n.headline(now), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FoldedReason(n, now)
          }
        }
        // What unfolds is there to see: the chevron says the strip opens.
        FoldChevron(open, describe = false)
        first?.takeIf { besides }?.let { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } }
      }
      if (!open && stacked && first != null) {
        Box(Modifier.padding(start = COMPACT_WORDS, end = 12.dp, bottom = 4.dp)) { Fixes(n, listOf(first), run, buttons = false) }
      }
      if (open && (n.parts.isNotEmpty() || n.detail != null || shown.isNotEmpty())) {
        val most = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * UNFOLDED_SHARE).toDp() }
        Column(Modifier.heightIn(max = most).verticalScroll(rememberScrollState()).padding(start = COMPACT_WORDS, end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (n.parts.isNotEmpty()) Parts(n)
          n.detail?.let { TechnicalDetails(it.text()) }
          Fixes(n, shown, run, buttons = false)
        }
      }
    }
  }
}

/**
 * The folded strip's second line: how long ago the content was read, unless it was just now,
 * then the reason, cut to the line. A screen reader hears the reason alone: the age counts up
 * every minute and would read the live region again.
 */
@Composable
private fun FoldedReason(n: Notice, now: Instant) {
  val reason = n.reason()
  val age = (n.freshness as? Freshness.Stale)?.since?.takeIf { Duration.between(it, now) >= Duration.ofMinutes(1) }?.let { ageOf(it, now).text() }
  val line = listOfNotNull(age, reason).joinToString(" · ").ifEmpty { return }
  Text(
    line,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.clearAndSetSemantics { contentDescription = reason.orEmpty() },
  )
}

/** The lines an excerpt of the cluster's words shows before it is cut: the whole is under Technical details. */
private const val EXCERPT_LINES = 3

/** From this font scale the first fix of a folded strip goes under its words: beside them it would leave the time no room. */
private const val STACKED_FONT = 1.5f

/** The share of the window's height the unfolded part of a strip takes at most before it scrolls. */
private const val UNFOLDED_SHARE = 0.4f

/** Where the words of a strip start, so what unfolds under them lines up: its inset, its icon and the gap after it. */
private val COMPACT_WORDS = 12.dp + 20.dp + 12.dp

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
 * result), on the container gray. When it opens what it names ([fix]), the whole note is the
 * target, with a chevron.
 */
@Composable
private fun Note(n: Notice, fix: Pair<Fix, () -> Unit>?, modifier: Modifier) {
  val open = fix?.second
  val words = noteWords(n.title.text(), n.body?.text(), MaterialTheme.colorScheme.onSurface)
  val label = fix?.first?.label(n)
  NoteCard(words, open?.let { Modifier.clickable(onClickLabel = label, onClick = it) }, modifier) { NoticeIcon(n.glyph, n.tone, 16.dp, it) }
}

/**
 * What an empty list or section says where its rows would be: a gray note, a fact that asks
 * nothing. With [action], what fills the list (clearing the filters that hide every row), the
 * whole note is its target, the action named after [text] and a chevron at the end.
 */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
  val named = action.takeIf { onAction != null }
  val words = noteWords(text, named, MaterialTheme.colorScheme.onSurface)
  NoteCard(words, onAction?.let { Modifier.clickable(onClickLabel = named, onClick = it) }, modifier) { NoticeIcon(Glyph.INFO, Tone.NEUTRAL, 16.dp, it) }
}

/**
 * The words of a note: [title] in [titleColor], then [body] in the note's second color, after a
 * period when [title] does not end with one.
 */
internal fun noteWords(title: String, body: String?, titleColor: Color): AnnotatedString =
  buildAnnotatedString {
    withStyle(SpanStyle(color = titleColor)) { append(title) }
    if (body != null) append(if (title.endsWith('.')) " " else ". ", body)
  }

/**
 * The card of a note: [icon] on the first line of [text], and the two centred in the card's
 * height, so one line sits midway in a card its minimum height makes taller. With [target] (the
 * tap, and what a screen reader hears) the whole card is the target, 48 dp, a chevron in the
 * middle of its end. [icon] draws itself with the modifier it is given, which places and sizes it.
 */
@Composable
internal fun NoteCard(text: AnnotatedString, target: Modifier?, modifier: Modifier = Modifier, icon: @Composable (Modifier) -> Unit) {
  val firstLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
    Row(
      (target ?: Modifier).heightIn(min = if (target != null) 48.dp else 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(Modifier.weight(1f), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        icon(Modifier.padding(top = ((firstLine - 16.dp) / 2).coerceAtLeast(0.dp)).size(16.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
      }
      if (target != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
  }
}

/** Design branch only (issue #164): the look every notice takes, picked in Settings or with the `design_notice` extra. */
object NoticeLooks {
  var look by mutableStateOf(NoticeLook.MAIN)
}

/** Where a design-look notice stands: a card of its own, a strip that folds, or in its host's container. */
private enum class LookFrame { CARD, STRIP, INLINE }

/**
 * One notice in a design look, one anatomy for the card, the strip and the inline part: the mark
 * and the title on one line with the age at its end, the reason under it (one line in a folded
 * strip, the excerpt in a card), then Technical details folded with the first fix at the end of
 * its row; the other fixes show once the details are open. A strip is the card folded to its
 * first two lines: a tap unfolds the rest in place.
 */
@Composable
private fun LookNotice(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, modifier: Modifier, look: NoticeLook, frame: LookFrame) {
  val tone = n.loudest
  val boxed = frame != LookFrame.INLINE
  // Inline stays in its host: no fill and the neutral words, only the mark (and the bar) keep the look.
  val c = noticeLookColors(if (boxed) look else NoticeLook.GRAY, tone)
  val bar = noticeLookColors(look, tone).bar
  var open by rememberSaveable { mutableStateOf(frame != LookFrame.STRIP) }
  val stacked = LocalDensity.current.fontScale >= STACKED_FONT
  val first = shown.firstOrNull()
  val besides = frame == LookFrame.STRIP && !open && !stacked && first != null
  val barWidth = with(LocalDensity.current) { LOOK_BAR.toPx() }
  val footer = n.detail != null || shown.isNotEmpty() || n.parts.isNotEmpty()
  val start = if (!boxed && bar.alpha == 0f) 0.dp else if (bar.alpha > 0f) 16.dp else 12.dp
  val content: @Composable () -> Unit = {
    Column(Modifier.drawBehind { if (bar.alpha > 0f) drawRect(bar, size = Size(barWidth, size.height)) }) {
      val toggle = if (frame == LookFrame.STRIP) Modifier.clickable(onClickLabel = stringResource(if (open) R.string.notice_less else R.string.notice_more)) { open = !open } else Modifier
      Row(
        toggle.fillMaxWidth().heightIn(min = if (boxed) 48.dp else 0.dp).padding(start = start, end = if (besides) 4.dp else if (boxed) 12.dp else 0.dp, top = if (boxed) 12.dp else 0.dp, bottom = if (open && footer) 4.dp else if (boxed) 12.dp else 0.dp),
        verticalAlignment = if (open) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        LookMark(n, look, tone, c)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          LookHeadline(n, now, c, folded = !open)
          if (open) n.reason()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.body, maxLines = if (n.excerpt) EXCERPT_LINES else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis) }
          else LookFoldedReason(n, now, c)
        }
        if (frame == LookFrame.STRIP) LookChevron(open, c)
        first?.takeIf { besides }?.let { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } }
      }
      if (!open && stacked && first != null) Box(Modifier.padding(start = start + LOOK_MARK + 8.dp, end = 12.dp, bottom = 4.dp)) { Fixes(n, listOf(first), run, buttons = false) }
      if (open && footer) {
        val most = if (frame == LookFrame.STRIP) with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * UNFOLDED_SHARE).toDp() } else Dp.Infinity
        Column(
          Modifier.heightIn(max = most).then(if (frame == LookFrame.STRIP) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(start = start + LOOK_MARK + 8.dp, end = if (boxed) 4.dp else 0.dp, bottom = if (boxed) 4.dp else 0.dp),
        ) {
          if (n.parts.isNotEmpty()) Box(Modifier.padding(top = 4.dp, bottom = 4.dp)) { Parts(n) }
          LookFooter(n, shown, run, c)
        }
      }
    }
  }
  if (boxed) Surface(shape = Corners.card, color = c.fill, modifier = modifier.fillMaxWidth().animateContentSize().announced(tone), content = content)
  else Box(modifier.fillMaxWidth().announced(tone)) { content() }
}

/** The tone of a design-look notice: the health shape where the look takes it (a diamond, a triangle), else the icon of its cause. */
@Composable
private fun LookMark(n: Notice, look: NoticeLook, tone: Tone, c: NoticeLookColors) {
  val line = with(LocalDensity.current) { MaterialTheme.typography.titleSmall.lineHeight.toDp() }
  Box(Modifier.height(line).width(LOOK_MARK), contentAlignment = Alignment.Center) {
    val shape = look != NoticeLook.BAR && (tone == Tone.CRITICAL || tone == Tone.CAUTION)
    if (shape) HealthGlyph(if (tone == Tone.CRITICAL) Health.FAIL else Health.WARN, describe = false)
    else Icon(painterResource(n.glyph.icon()), contentDescription = null, tint = c.mark, modifier = Modifier.size(16.dp))
  }
}

@Composable
private fun LookHeadline(n: Notice, now: Instant, c: NoticeLookColors, folded: Boolean) {
  val age = (n.freshness as? Freshness.Stale)?.since?.takeIf { !folded }?.let { ageOf(it, now).text() }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
    Text(n.headline(now), style = MaterialTheme.typography.titleSmall, color = c.title, maxLines = if (folded) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
    if (age != null) Text(age, style = MaterialTheme.typography.labelSmall, color = c.body, modifier = Modifier.clearAndSetSemantics {})
  }
}

/** A folded strip's second line in a design look: the age, then the reason, cut to the line. */
@Composable
private fun LookFoldedReason(n: Notice, now: Instant, c: NoticeLookColors) {
  val reason = n.reason()
  val age = (n.freshness as? Freshness.Stale)?.since?.takeIf { Duration.between(it, now) >= Duration.ofMinutes(1) }?.let { ageOf(it, now).text() }
  val line = listOfNotNull(age, reason).joinToString(" · ").ifEmpty { return }
  Text(line, style = MaterialTheme.typography.bodySmall, color = c.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { contentDescription = reason.orEmpty() })
}

@Composable
private fun LookChevron(open: Boolean, c: NoticeLookColors) {
  Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = c.body, modifier = Modifier.size(16.dp).rotate(if (open) 270f else 90f))
}

/**
 * Technical details, folded, with the first fix at the end of their row; the other fixes under
 * the details once open. With no details, every fix on the row.
 */
@Composable
private fun LookFooter(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, c: NoticeLookColors) {
  val detail = n.detail?.text()
  var open by rememberSaveable { mutableStateOf(false) }
  val label = stringResource(R.string.notice_details)
  if (detail == null && shown.isEmpty()) return
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    if (detail != null) {
      Row(
        Modifier.clip(Corners.inset).clickable(onClickLabel = stringResource(if (open) R.string.details_fold else R.string.details_unfold)) { open = !open }.heightIn(min = 48.dp).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = c.body)
        LookChevron(open, c)
      }
    }
    Spacer(Modifier.weight(1f))
    val onRow = if (detail != null) shown.take(1) else shown
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) { onRow.forEach { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } } }
  }
  if (detail != null && open) {
    Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 8.dp)) {
      Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.Top) {
        Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) { Text(detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
        CopyButton(label) { detail }
      }
    }
    if (shown.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { shown.drop(1).forEach { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } } }
  }
}

/** The room of a design-look notice's mark, and the width of its leading bar. */
private val LOOK_MARK = 16.dp
private val LOOK_BAR = 4.dp
