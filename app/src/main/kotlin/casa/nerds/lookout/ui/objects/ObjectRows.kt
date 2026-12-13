package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.kube.ImageRef
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.AdmissionRow
import casa.nerds.lookout.kube.AdmissionState
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.page.Copies
import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodContainer
import casa.nerds.lookout.kube.RowTap
import casa.nerds.lookout.kube.tap
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.widen
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/*
 * The lists of an object's Overview (its containers, its pods, its jobs, its routes, the
 * endpoints of a Service, the entries of an integration's kind) as flat rows: one row per item, a
 * hairline between two, the name in mono, one health glyph where the list tells health, the
 * line under it, and a tap that opens what the row names or, for a container, its details in
 * place.
 */

/**
 * The first [shown] of [items] as flat rows of the Overview, kept under [key]: each row is an
 * item of the page's list, so a long list lays out only the rows on screen.
 */
internal fun <T> LazyListScope.rowList(key: String, items: List<T>, shown: Int = items.size, row: @Composable (T) -> Unit) {
  itemsIndexed(items.take(shown), key = { i, _ -> "$key|$i" }) { i, item ->
    Column(Modifier.fillMaxWidth()) {
      if (i > 0) Hairline()
      row(item)
    }
  }
}

/**
 * What a list longer than [ObjectLists.CAP] offers on its title: [search] opened in Search, which
 * lists the same objects, or else the rest of the list unfolded in place, folded back once [open].
 * [counted] leaves the count out where the title gives it.
 */
@Composable
internal fun SeeAll(total: Int, search: String?, open: Boolean, counted: Boolean, onToggle: () -> Unit, navigate: (NavKey) -> Unit) {
  TextButton(onClick = { if (search != null) navigate(SearchKey(search)) else onToggle() }) {
    Text(
      when {
        search == null && open -> stringResource(R.string.object_show_fewer)
        counted -> stringResource(R.string.object_see_all)
        else -> stringResource(R.string.object_see_all_count, total)
      }
    )
  }
}

/**
 * A row reaches [BLEED] into the page's gutter on each side, the start padding of a [ListRow]:
 * its glyph and text line up with the section titles.
 */
internal fun Modifier.bleed(): Modifier = widen(BLEED)

private val BLEED = 8.dp

/** A health glyph in the height of the first line of a row, so it stays by the name when the row unfolds. */
@Composable
private fun RowGlyph(health: Health) {
  val line = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
  Box(Modifier.height(line), contentAlignment = Alignment.Center) { HealthGlyph(health, size = 10.dp) }
}

/** The color of a line that says why a row is not as expected: the first text color then, else the second. */
@Composable
private fun lineColor(health: Health?) = if (health == Health.FAIL || health == Health.WARN) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant

/** A label and its value on one line of a row. */
@Composable
private fun FactRow(label: String, value: String, selectable: Boolean) {
  Row(Modifier.padding(top = 2.dp, end = 12.dp)) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
    Selectable(Modifier.weight(1f), enabled = selectable) { Text(value, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
  }
}

/**
 * The image a container runs, as its spec writes it, and the copy menu of an image next to it:
 * its name, with its tag, with [digest] (the one its pod runs it at, when the spec pins none).
 */
@Composable
private fun ImageFact(image: String, digest: String?) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(R.string.label_image), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
    Selectable(Modifier.weight(1f)) { Text(image, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
    CopyMenu(stringResource(R.string.argo_image), Copies.image(ImageRef.parse(image).at(digest)), preview = true)
  }
}

/** The end of the name line of a row that opens the object it names: a chevron pointing right. */
@Composable
private fun OpensChevron(modifier: Modifier = Modifier) {
  Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.size(20.dp))
}

/** The name line of a row: the name, then the chevron that says what a tap does. */
@Composable
private fun NameLine(name: String, end: @Composable () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
    end()
  }
}

/**
 * A container of a pod: its glyph, its name, its role and image, its state and restarts, and how
 * its last run ended, with what it asks for and may use under its image. A tap unfolds the rest
 * of its spec (the full image, the ports) and, for a container that ran, [onLogs], which opens its log; for a running one, [onShell], which opens a shell in it, and [onDebug],
 * which adds a debug container next to it (or opens the one that runs, as [debugLabel] says);
 * null where neither can open, which the action bar explains. The state the page gives as
 * [problem], under its headline, is not told again: the row keeps the restarts.
 */
@Composable
internal fun ContainerRow(c: PodContainer, problem: Txt?, onShell: ((String) -> Unit)?, onDebug: ((String) -> Unit)? = null, debugLabel: Int = R.string.debug_action, onLogs: ((String) -> Unit)? = null) {
  val s = c.status
  val name = c.spec.title
  var open by rememberSaveable("container|$name") { mutableStateOf(false) }
  val health =
    when {
      s == null || c.stopped -> Health.PENDING
      s.ready || s.completed -> Health.OK
      c.failing -> Health.FAIL
      else -> Health.PENDING
    }
  ListRow(onClick = { open = !open }, modifier = Modifier.bleed(), edge = BLEED, verticalAlignment = Alignment.Top, leading = { RowGlyph(health) }) {
    NameLine(name) { FoldChevron(open) }
    c.spec.detail?.let { Text(it.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    c.spec.resources?.let { Text(it.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val restarts = s?.restartCount ?: 0
    val state = if (c.state == problem) pluralStringResource(R.plurals.container_restarts, restarts, restarts) else pluralStringResource(R.plurals.container_state, restarts, c.state.text(), restarts)
    Text(state, style = MaterialTheme.typography.bodySmall, color = lineColor(health))
    s?.lastState?.terminated?.let { t ->
      Text(stringResource(R.string.object_last_exit, t.reason ?: if (t.failed) "Error" else "Completed", t.exitCode), style = MaterialTheme.typography.bodySmall, color = lineColor(health))
    }
    if (open) {
      Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        c.spec.image?.let { ImageFact(it, s?.imageID?.let(Argo::digest)) }
        c.spec.more.forEach { (label, fact) -> FactRow(label.text(), fact.text(), true) }
        if (onLogs != null || onShell != null || onDebug != null) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onLogs?.let { logs -> TextButton(onClick = { logs(name) }) { Text(stringResource(R.string.now_logs)) } }
            onShell?.let { shell -> TextButton(onClick = { shell(name) }) { Text(stringResource(R.string.shell_card_open)) } }
            onDebug?.let { debug -> TextButton(onClick = { debug(name) }) { Text(stringResource(debugLabel)) } }
          }
        }
      }
    }
  }
}

/** A pod of a workload: its glyph, its name, and what is wrong with it or else its phase. A tap opens it. */
@Composable
internal fun PodRow(p: KubePod, navigate: (NavKey) -> Unit) {
  val health = ObjectLists.health(p)
  ListRow(onClick = { navigate(ObjectKey("Pod", p.metadata.namespace, p.metadata.name)) }, modifier = Modifier.bleed(), edge = BLEED, verticalAlignment = Alignment.Top, leading = { RowGlyph(health) }) {
    NameLine(p.metadata.name) { OpensChevron() }
    Text(p.problem ?: p.status.phase.orEmpty(), style = MaterialTheme.typography.bodySmall, color = lineColor(health))
  }
}

/**
 * An address of a Service: ready or not, the pod behind it and the address under it. A tap opens
 * the pod; an address without one is data to select, told once, on one line in the middle of the
 * row.
 */
@Composable
internal fun EndpointRow(e: Endpoint, namespace: String?, navigate: (NavKey) -> Unit) {
  val target = e.pod?.let { ObjectKey("Pod", namespace, it) }
  ListRow(
    onClick = { target?.let(navigate) },
    enabled = target != null,
    modifier = Modifier.bleed(),
    edge = BLEED,
    verticalAlignment = if (target != null) Alignment.Top else Alignment.CenterVertically,
    leading = { RowGlyph(if (e.ready) Health.OK else Health.WARN) },
  ) {
    if (target != null) NameLine(e.pod.orEmpty()) { OpensChevron() }
    else Selectable { Text(e.address, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
    if (e.pod != null) Text(e.address, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * A line of a kind's own list. One naming an object opens it; one with more to tell unfolds it.
 * One with the address of a published host has a control that hands it to [browse]. [glyphs]
 * says that the list tells health: an entry that says nothing of its own then has the gray ring
 * of what is not known yet (a Job that runs), so the names of the list stay in one column.
 */
@Composable
internal fun EntryRow(e: Entry, glyphs: Boolean, navigate: (NavKey) -> Unit, browse: (String) -> Unit) {
  val target: NavKey? = e.target?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) } ?: e.search?.let(::SearchKey)
  // An entry with more to tell and nowhere to go unfolds in place on a tap anywhere on it.
  val folds = e.tap == RowTap.UNFOLD
  var all by rememberSaveable(e.title + "all") { mutableStateOf(false) }
  var open by rememberSaveable(e.title + "open") { mutableStateOf(false) }
  val lines = e.lines?.text()
  val health = if (e.look) Health.WARN else e.ok?.let { if (it) Health.OK else Health.FAIL } ?: Health.PENDING.takeIf { glyphs }
  ListRow(
    onClick = { if (folds) open = !open else target?.let(navigate) },
    enabled = e.tap != RowTap.NONE,
    modifier = Modifier.bleed(), edge = BLEED,
    // A published host has its browser control at the end of the row, centered on its two lines.
    verticalAlignment = if (e.url != null) Alignment.CenterVertically else Alignment.Top,
    leading = health?.let { { RowGlyph(it) } },
    // The chevron ends the row after the browser control, in the column of the other rows' chevrons.
    trailing =
      e.url?.let { url ->
        {
          OpenInBrowser(url, browse)
          if (target != null) OpensChevron(Modifier.padding(end = BLEED))
        }
      },
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      // A published host is data to take away, on a row that opens its Service too.
      Selectable(Modifier.weight(1f), enabled = target == null || e.url != null) { Text(e.title, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
      if (folds) FoldChevron(open)
      if (target != null && e.url == null) OpensChevron()
      // The lines of an entry (the rules of a group) copy as a ConfigMap's value does.
      if (lines != null) CopyMenu(e.title, Copies.keyValue(e.title, lines))
    }
    // What the cluster said is in mono; a word of Lookout's alone (a Job's "succeeded") is not.
    e.detail?.let { Selectable(enabled = target == null) { Text(it.text(), fontFamily = if (it is Txt.Res || it is Txt.Plural) null else Mono, style = MaterialTheme.typography.bodySmall, color = lineColor(health)) } }
    e.resources?.let { Selectable(enabled = target == null) { Text(it.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    e.facts.forEach { (label, fact) -> FactRow(label.text(), fact.text(), target == null) }
    if (folds && open) Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        e.image?.let { ImageFact(it, null) }
        e.more.forEach { (label, fact) -> FactRow(label.text(), fact.text(), true) }
      }
    lines?.let { text ->
      val each = text.lines()
      Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Selectable(Modifier.padding(12.dp), enabled = target == null) {
          Text(if (all || each.size <= PREVIEW_LINES) text else each.take(PREVIEW_LINES).joinToString("\n"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
        }
      }
      if (each.size > PREVIEW_LINES) TextButton(onClick = { all = !all }) { Text(if (all) stringResource(R.string.object_show_less) else stringResource(R.string.object_show_all, each.size)) }
    }
  }
}

/** The lines of an entry shown before "Show all". */
private const val PREVIEW_LINES = 12

/** The control of a published host's row: hands [url], its address, to [browse], which opens it in the browser. */
@Composable
internal fun OpenInBrowser(url: String, browse: (String) -> Unit) {
  IconButton(onClick = { browse(url) }) {
    Icon(painterResource(R.drawable.ic_open), contentDescription = stringResource(R.string.host_open_browser, url), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
  }
}

/**
 * The admission webhooks and policies an object's writes go through, under their title: those
 * that stop writes first, each opening the configuration or policy it is set in; past the cap the
 * rest unfold in place. A note says when some configurations could not be read.
 */
internal fun LazyListScope.admissionSection(view: AdmissionView, unfolded: List<String>, onUnfold: (String) -> Unit, navigate: (NavKey) -> Unit) {
  val cap = ObjectLists.CAP
  val open = "admission" in unfolded
  val more: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = if (view.rows.size > cap) ({ SeeAll(view.rows.size, null, open, counted = false, { onUnfold("admission") }, navigate) }) else null
  item(key = "admission") { SectionTitle(stringResource(R.string.adm_section), trailing = more) }
  rowList("admission-rows", view.rows, if (open) view.rows.size else cap) { r -> AdmissionRowView(r, navigate) }
  if (view.unread.isNotEmpty()) item(key = "admission-unread") { EmptyNote(stringResource(R.string.adm_unread)) }
}

/**
 * One admission check on an object's page: its name, what it is and the writes it catches, how it
 * stands (its Service down, or what it does if it goes down) and why it only may apply. Its glyph
 * tells its Service: red when it fails closed with no ready endpoint, amber when it is skipped
 * for that, a ring when it could not be told.
 */
@Composable
internal fun AdmissionRowView(r: AdmissionRow, navigate: (NavKey) -> Unit) {
  val c = r.match.check
  val health =
    when (r.state) {
      AdmissionState.ANSWERS -> Health.OK
      AdmissionState.BLOCKS -> Health.FAIL
      AdmissionState.SKIPPED -> Health.WARN
      AdmissionState.UNKNOWN -> Health.PENDING
    }
  val target = AdmissionPages.refOf(c).let { ObjectKey(it.kind, it.namespace, it.name, it.group) }
  ListRow(onClick = { navigate(target) }, modifier = Modifier.bleed(), edge = BLEED, verticalAlignment = Alignment.Top, leading = { RowGlyph(health) }) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(c.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      OpensChevron()
    }
    Text(AdmissionPages.what(r.match).text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    AdmissionPages.how(c, r.state)?.let { how ->
      val color =
        when (r.state) {
          AdmissionState.BLOCKS -> MaterialTheme.colorScheme.error
          AdmissionState.SKIPPED -> MaterialTheme.colorScheme.onSurface
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
      Text(how.text(), style = MaterialTheme.typography.bodySmall, color = color)
    }
    AdmissionPages.doubt(r.match)?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
