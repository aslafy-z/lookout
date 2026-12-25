package casa.nerds.lookout.ui.components

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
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
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.ui.oidc.rememberSignIn
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.NoticeColors
import java.time.Duration
import java.time.Instant

/**
 * The one way Lookout tells a person what went wrong, what is old, what is missing or what a
 * change answered. Every footprint draws one anatomy (the icon and the title with the age of
 * stale content on one line, the reason under it, the parts, then Technical details folded with
 * up to two fixes at the end of its row) and only the container changes, chosen by
 * [Notice.presentation]:
 *
 * - expanded, a page with nothing to show or a change in a sheet: a card filled with the tone's
 *   container, its words and icon in the container's own color;
 * - compact, a page that keeps its last content, or a condition of the object a page shows:
 *   the same card folded to its first two lines,
 *   the fix at its end, the rest unfolding in place;
 * - inline, a part of a page: the same anatomy in its host's container, with no fill of its own;
 * - note, a fact or an expected result: one gray line.
 *
 * In a compact list ([casa.nerds.lookout.navigation.PaneInfo.compact]) the first three are one line
 * ([NarrowNotice]): the page beside it has the room for the reason and the fixes.
 *
 * [fixes] are what the screen can do: a fix of the notice without one is not shown. [now] dates
 * stale content.
 */
@Composable
fun NoticeView(notice: Notice, modifier: Modifier = Modifier, fixes: Map<Fix, () -> Unit> = emptyMap(), now: Instant = Instant.now()) {
  if (LocalPane.current.compact && notice.presentation != Presentation.NOTE) {
    NarrowNotice(notice, now, if (notice.presentation == Presentation.COMPACT) modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 4.dp) else modifier)
    return
  }
  val shown = notice.fixes.filter { it in fixes }
  when (notice.presentation) {
    Presentation.EXPANDED -> Anatomy(notice, shown, fixes, now, modifier.readableWidth(), Frame.CARD)
    // A strip under the header takes the page's gutter.
    Presentation.COMPACT -> Anatomy(notice, shown, fixes, now, modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp), Frame.STRIP)
    Presentation.INLINE -> if (notice.scope == Scope.ROW) RowNotice(notice, modifier) else Anatomy(notice, shown, fixes, now, modifier, Frame.INLINE)
    Presentation.NOTE -> Note(notice, shown.firstOrNull()?.let { it to fixes.getValue(it) }, modifier)
  }
}

/**
 * The fixes a page can do for a failed read: [retry], the sign-in of the selected cluster, over
 * the page, and, when the page can [navigate], the pages where a person mends the credentials or
 * sees the access of that cluster, and the Talos page. Those of the device open from any page ([deviceFixes]).
 */
@Composable
fun clusterFixes(navigate: ((NavKey) -> Unit)?, retry: (() -> Unit)?): Map<Fix, () -> Unit> {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val selected = app.clusters.selected.collectAsStateWithLifecycle().value
  val cluster = selected?.key
  val signIn = rememberSignIn(selected, needed = true)
  return remember(navigate, retry, cluster, context, signIn) {
    buildMap {
      if (retry != null) put(Fix.RETRY, retry)
      if (signIn != null) put(Fix.SIGN_IN, signIn)
      putAll(deviceFixes(context))
      if (navigate != null) {
        put(Fix.TALOS_SETTINGS) { navigate(TalosKey) }
        if (cluster != null) {
          val open = { navigate(ClusterKey(cluster)) }
          put(Fix.CLUSTER_SETTINGS, open)
          put(Fix.SEE_ACCESS, open)
        }
      }
    }
  }
}

/** The fixes that are a page of Android's settings; nothing opens on a device without that page. */
fun deviceFixes(context: Context): Map<Fix, () -> Unit> {
  fun open(page: String): () -> Unit = { val _ = runCatching { context.startActivity(Intent(page)) } }
  return mapOf(Fix.VPN_SETTINGS to open(Settings.ACTION_VPN_SETTINGS), Fix.DATE_SETTINGS to open(Settings.ACTION_DATE_SETTINGS))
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

/** The icon of this cause; a fact that asks for a look (an Argo CD warning) takes the triangle, not the "i" of a fact. */
@DrawableRes
internal fun Glyph.icon(tone: Tone): Int = if (this == Glyph.INFO && tone >= Tone.CAUTION) R.drawable.ic_notice_partial else icon()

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
internal fun NoticeIcon(glyph: Glyph, tone: Tone, size: Dp, modifier: Modifier = Modifier) {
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
    Fix.VPN_SETTINGS -> stringResource(R.string.notice_fix_vpn)
    Fix.DATE_SETTINGS -> stringResource(R.string.notice_fix_date)
    Fix.SEE_ACCESS -> stringResource(R.string.notice_fix_access)
    Fix.OPEN -> stringResource(R.string.notice_fix_open, n.source?.name?.text().orEmpty())
    Fix.RESOURCES -> stringResource(R.string.notice_fix_resources)
    Fix.MEMORY_LIMIT -> stringResource(R.string.notice_fix_memory_limit)
    Fix.CRASH_LOG -> stringResource(R.string.notice_fix_crash_log)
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

/**
 * Has the words of a notice read out: at once when something is blocked, else when the reader is
 * idle. Those of the state of a page's object are not: they are the content, read in its place.
 */
@Composable
private fun Modifier.announced(n: Notice): Modifier = readOut(if (n.scope == Scope.STATE) null else if (n.loudest == Tone.CRITICAL) LiveRegionMode.Assertive else LiveRegionMode.Polite, n.title to n.body)

/** Where a notice stands: a card of its own, a strip that folds, or in its host's container. */
private enum class Frame { CARD, STRIP, INLINE }

/** The colors a notice draws with: its container's words and icon in a card or a strip, the neutral words and the tone's glyph inline. */
private data class Ink(val title: Color, val body: Color, val icon: Color)

/**
 * One notice, one anatomy for the card, the strip and the inline part: the icon and the title on
 * one line with the age of stale content at its end, the reason under it (one line in a folded
 * strip, the start of the cluster's words in a card), the parts, then Technical details folded
 * with up to two fixes at the end of its row ([fixPlaces]); the others show once the details are
 * open. A strip (under the header, or in the content for a condition) is the card folded to its first two lines, its first fix beside them: a tap unfolds the rest
 * in place, in a part that scrolls past a share of the window so the content keeps room; the
 * details are outside the tapped line, so they stay selectable.
 */
@Composable
private fun Anatomy(n: Notice, shown: List<Fix>, run: Map<Fix, () -> Unit>, now: Instant, modifier: Modifier, frame: Frame) {
  val tone = n.loudest
  val colors = noticeColors(tone)
  val boxed = frame != Frame.INLINE
  val ink = if (boxed) Ink(colors.content, colors.secondary, colors.content) else Ink(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.onSurfaceVariant, colors.glyph)
  var open by rememberSaveable { mutableStateOf(frame != Frame.STRIP) }
  val stacked = LocalDensity.current.fontScale >= STACKED_FONT
  var whole by rememberSaveable { mutableStateOf(false) }
  // What is wrong with an object is read first on its page, and copied from there.
  val state = n.scope == Scope.STATE
  val words = if (state) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall
  val inset = if (boxed) 12.dp else 0.dp
  val content: @Composable (Boolean) -> Unit = { cut ->
    val details = n.hasMore(cut)
    val places = fixPlaces(shown, details)
    val first = places.folded.firstOrNull()
    val besides = frame == Frame.STRIP && !open && !stacked && first != null
    val footer = details || shown.isNotEmpty() || n.parts.isNotEmpty()
    Column {
      val toggle = if (frame == Frame.STRIP) Modifier.clickable(onClickLabel = stringResource(if (open) R.string.notice_less else R.string.notice_more)) { open = !open } else Modifier
      Row(
        // A text button brings its own inset at the end; the words alone keep the container's.
        toggle.announced(n).fillMaxWidth().heightIn(min = if (boxed) 48.dp else 0.dp).padding(start = inset, end = if (besides) 4.dp else inset, top = inset, bottom = if (open && footer) 0.dp else inset),
        verticalAlignment = if (open) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        LeadingIcon(n.glyph, tone, ink.icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Headline(n, now, ink, folded = !open)
          if (!open) FoldedReason(n, now, ink.body)
          else if (!(n.excerpt && details && whole))
            n.reason()?.let {
              // Without details, which have Copy, the cluster's words are copied from here.
              Selectable(enabled = state || n.excerpt && !details) { Text(it, style = words, color = ink.body, maxLines = if (n.excerpt) EXCERPT_LINES else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis) }
            }
        }
        // What unfolds is there to see: the chevron says the strip opens.
        if (frame == Frame.STRIP) FoldChevron(open, describe = false, tint = ink.body)
        first?.takeIf { besides }?.let { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } }
      }
      if (!open && stacked && first != null) Box(Modifier.padding(start = inset + WORDS, end = inset, bottom = 4.dp)) { FixRow(n, listOf(first), run) }
      if (open && footer) {
        val most = if (frame == Frame.STRIP) with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * UNFOLDED_SHARE).toDp() } else Dp.Infinity
        Column(
          Modifier.heightIn(max = most).then(if (frame == Frame.STRIP) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(start = inset + WORDS, end = if (boxed) 4.dp else 0.dp, bottom = if (boxed) 4.dp else 0.dp),
        ) {
          if (n.parts.isNotEmpty()) Box(Modifier.padding(top = 8.dp, bottom = 4.dp)) { Parts(n, ink, boxed) }
          Footer(n, n.detail?.takeIf { details }?.text(), whole, { whole = !whole }, places, run, ink)
        }
      }
    }
  }
  // Whether an excerpt is cut is known before it is drawn, so its card has its height from the first frame.
  val sized: @Composable () -> Unit = {
    if (n.excerpt) BoxWithConstraints { content(isCut(n.reason().orEmpty(), words, maxWidth - inset * 2 - WORDS - if (frame == Frame.STRIP) WORDS else 0.dp)) } else content(false)
  }
  if (boxed) Surface(shape = Corners.card, color = colors.container, modifier = modifier.fillMaxWidth().animateContentSize(), content = sized)
  else Box(modifier.fillMaxWidth()) { sized() }
}

/** Whether [text] takes more than [EXCERPT_LINES] of [width], a dp less so that it is never cut unknown. */
@Composable
private fun isCut(text: String, style: TextStyle, width: Dp): Boolean {
  val measurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val drawn = LocalTextStyle.current.merge(style)
  return remember(text, drawn, width, density) {
    val room = with(density) { (width - 1.dp).roundToPx() }.coerceAtLeast(1)
    measurer.measure(text, drawn, overflow = TextOverflow.Ellipsis, maxLines = EXCERPT_LINES, constraints = Constraints(maxWidth = room)).hasVisualOverflow
  }
}

/** The icon of the cause, on the title's first line. */
@Composable
private fun LeadingIcon(glyph: Glyph, tone: Tone, tint: Color) {
  val line = with(LocalDensity.current) { MaterialTheme.typography.titleSmall.lineHeight.toDp() }
  Box(Modifier.height(line.coerceAtLeast(ICON)).width(ICON), contentAlignment = Alignment.Center) {
    Icon(painterResource(glyph.icon(tone)), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
  }
}

@Composable
private fun Headline(n: Notice, now: Instant, ink: Ink, folded: Boolean) {
  val age = (n.freshness as? Freshness.Stale)?.since?.takeIf { !folded }?.let { ageOf(it, now).text() } ?: n.since?.let { stringResource(R.string.notice_for, ObjectFacts.age(Duration.between(it, now).coerceAtLeast(Duration.ZERO))) }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
    val state = n.scope == Scope.STATE
    Text(n.headline(now), style = if (state) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall, color = ink.title, maxLines = if (folded) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis, modifier = if (state) Modifier.semantics { heading() } else Modifier)
    // The age counts up every minute: kept out of what a screen reader hears.
    if (age != null) Text(age, style = MaterialTheme.typography.labelSmall, color = ink.body, modifier = Modifier.clearAndSetSemantics {})
  }
}

/**
 * The folded strip's second line: how long ago the content was read, unless it was just now,
 * then the reason, cut to the line. A screen reader hears the reason alone.
 */
@Composable
private fun FoldedReason(n: Notice, now: Instant, color: Color) {
  val reason = n.reason()
  val age = (n.freshness as? Freshness.Stale)?.since?.takeIf { Duration.between(it, now) >= Duration.ofMinutes(1) }?.let { ageOf(it, now).text() }
  val line = listOfNotNull(age, reason).joinToString(" · ").ifEmpty { return }
  Text(line, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { contentDescription = reason.orEmpty() })
}

/** Fixes as text buttons in the one accent, their words lined up with the text above them. */
@Composable
private fun FixRow(n: Notice, fixes: List<Fix>, run: Map<Fix, () -> Unit>, modifier: Modifier = Modifier) {
  FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) { fixes.forEach { fix -> TextButton(run.getValue(fix)) { Text(fix.label(n)) } } }
}

/**
 * Where a notice's fixes show: [folded] beside the words of a folded strip, [row] at the end of
 * the Technical details row, [details] under the details once they are open.
 */
internal data class FixPlaces(val folded: List<Fix>, val row: List<Fix>, val details: List<Fix>)

/**
 * Places the fixes a screen can do ([shown], in the notice's order). A folded strip has room for
 * one. The details row takes [ROW_FIXES], so a failed read's Cluster settings is in sight beside
 * Retry without opening what reads as raw error text; the rest wait under the details. With no
 * [details], every fix is on the row.
 */
internal fun fixPlaces(shown: List<Fix>, details: Boolean): FixPlaces =
  FixPlaces(folded = shown.take(1), row = if (details) shown.take(ROW_FIXES) else shown, details = if (details) shown.drop(ROW_FIXES) else emptyList())

/**
 * Technical details ([detail], none when the notice shows all there is), folded until [open], with the
 * fixes of [places] at the end of their row and the rest under the details once they are open. What the
 * server or the client said is in Mono, selectable, with Copy.
 */
@Composable
private fun Footer(n: Notice, detail: String?, open: Boolean, onToggle: () -> Unit, places: FixPlaces, run: Map<Fix, () -> Unit>, ink: Ink) {
  val label = stringResource(R.string.notice_details)
  if (detail == null && places.row.isEmpty()) return
  // The fixes are one item: at the end of the toggle's line while they fit, else together on the
  // next line (a large font, a narrow host), never squeezed beside it.
  FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = if (detail != null) Arrangement.SpaceBetween else Arrangement.End,
    itemVerticalAlignment = Alignment.CenterVertically,
  ) {
    if (detail != null) {
      Row(
        // No room after the chevron: on a 411 dp phone the toggle and two fixes then share one line.
        Modifier.clip(Corners.inset).clickable(onClickLabel = stringResource(if (open) R.string.details_fold else R.string.details_unfold), onClick = onToggle).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink.body)
        FoldChevron(open, describe = false, tint = ink.body)
      }
    }
    if (places.row.isNotEmpty()) FixRow(n, places.row, run)
  }
  if (detail != null && open) {
    Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 8.dp)) {
      Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.Top) {
        Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) { Text(detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
        CopyButton(label) { detail }
      }
    }
    if (places.details.isNotEmpty()) FixRow(n, places.details, run)
  }
}

/** The parts of a partial result, each with its own icon and words in the notice's [ink]: on a filled card ([boxed]) the icon takes the container's color, elsewhere the part's own tone. */
@Composable
private fun Parts(n: Notice, ink: Ink, boxed: Boolean) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    n.parts.forEach { p ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(p.glyph.icon()), contentDescription = null, tint = if (boxed) ink.icon else noticeColors(p.tone).glyph, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Column {
          Text(p.title.text(), style = MaterialTheme.typography.bodyMedium, color = ink.title)
          p.body?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = ink.body) }
        }
      }
    }
  }
}

/** The lines an excerpt of the cluster's words shows before it is cut: the whole is under Technical details. */
private const val EXCERPT_LINES = 4

/** The fixes on the Technical details row; more wait under the details. */
private const val ROW_FIXES = 2

/**
 * From this font scale the fix of a folded strip goes under its words, beside which it would leave the time no room, and the
 * failure of a change sheet scrolls with the rest of it, over which it would leave a line or two. The Unpack of a value goes
 * under its row.
 */
internal const val STACKED_FONT = 1.5f

/** The share of the window's height the unfolded part of a strip takes at most before it scrolls. */
private const val UNFOLDED_SHARE = 0.4f

/** The room of a notice's icon. */
private val ICON = 20.dp

/** Where the words of a notice start after its inset, so what unfolds under them lines up: its icon and the gap after it. */
private val WORDS = 20.dp + 12.dp

/** A row's own line: a gray icon and the title, the row's glyph carrying its health. */
@Composable
private fun RowNotice(n: Notice, modifier: Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    NoticeIcon(n.glyph, Tone.NEUTRAL, 16.dp)
    Text(n.title.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * A notice in a list too narrow for a card: its icon in its tone and its headline, which wraps.
 * The list still reads again with a pull.
 */
@Composable
private fun NarrowNotice(n: Notice, now: Instant, modifier: Modifier) {
  val firstLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
  Row(modifier.fillMaxWidth().announced(n), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    NoticeIcon(n.glyph, n.loudest, 16.dp, Modifier.padding(top = ((firstLine - 16.dp) / 2).coerceAtLeast(0.dp)))
    Text(n.headline(now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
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
