package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.FluxPages
import casa.nerds.lookout.integrations.HelmModule
import casa.nerds.lookout.integrations.ModuleRead
import casa.nerds.lookout.integrations.helmObjectKey
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmList
import casa.nerds.lookout.integrations.ManagedIndex
import casa.nerds.lookout.kube.Command
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.integrations.HelmPayload
import casa.nerds.lookout.integrations.HelmRelease
import casa.nerds.lookout.integrations.HelmRevision
import casa.nerds.lookout.integrations.HelmSummary
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Revisions
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.MASK
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.health
import casa.nerds.lookout.ui.components.highlightedYaml
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.machines.Note
import casa.nerds.lookout.ui.machines.StateLine
import casa.nerds.lookout.ui.machines.loaded
import casa.nerds.lookout.ui.objects.Facts
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.ui.objects.LinksRow
import casa.nerds.lookout.ui.objects.withNamespace
import casa.nerds.lookout.ui.objects.PageBody
import casa.nerds.lookout.ui.objects.PageTab
import casa.nerds.lookout.ui.objects.ResourcesRow
import casa.nerds.lookout.ui.objects.rememberResourcesFilter
import casa.nerds.lookout.ui.objects.resourcesTab
import casa.nerds.lookout.ui.objects.Stats
import casa.nerds.lookout.ui.objects.rowList
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The health a release status reads as: only a failure and an operation under way stand out. */
internal fun helmHealth(status: String, stuck: Boolean = false): Health = Helm.pageHealth(status, stuck)?.health ?: Health.OK

/** The Helm releases as Now reads them: Now, Search and the pages of Helm share one read. */
internal val ClusterData.helmRead: Resource<ModuleRead>
  get() = moduleTrouble.getValue(IntegrationKind.HELM)

/** The releases a filter keeps, the ones that need a look first, and how many of them all do. */
private class HelmListView(val shown: List<HelmRelease>, val total: Int, val needLook: Int)

/** Every release Helm stores in the cluster, from the labels of its storage objects. */
@Composable
fun HelmReleasesScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  var text by rememberSaveable { mutableStateOf("") }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.helm_title), null, onBack)
    WhenOn(IntegrationKind.HELM) {
      FilterField(text, stringResource(R.string.helm_filter_placeholder)) { text = it }
      Box(Modifier.weight(1f)) {
        LoadContent(data.helmRead, navigate) { read ->
          val list = read.of(HelmModule)
          LaunchedEffect(data, list) { data.helm.history.keep(list.releases) }
          val view by
            produceState<HelmListView?>(null, list, text) {
              value =
                withContext(Dispatchers.Default) {
                  val now = Instant.now()
                  HelmListView(Helm.byTrouble(Helm.matching(list.releases, text), now), list.releases.size, list.releases.count { Helm.troubled(it, now) })
                }
            }
          val v = view ?: return@LoadContent
          val now = Instant.now()
          LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
            if (list.secretsDenied) item(key = "denied") { Note(stringResource(R.string.helm_secrets_denied), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) }
            item(key = "summary") {
              when {
                v.total == 0 -> EmptyNote(stringResource(R.string.helm_none))
                text.isBlank() -> Note(pluralStringResource(R.plurals.helm_count, v.total, v.total).let { if (v.needLook > 0) stringResource(R.string.helm_summary_trouble, it, v.needLook) else it }, Modifier.padding(start = 4.dp, bottom = 8.dp))
                v.shown.isEmpty() -> EmptyNote(stringResource(R.string.helm_none_match), action = stringResource(R.string.clear_filters)) { text = "" }
                else -> Note(stringResource(R.string.helm_summary_filtered, v.shown.size, v.total), Modifier.padding(start = 4.dp, bottom = 8.dp))
              }
            }
            itemsIndexed(v.shown, key = { _, r -> r.namespace + "/" + r.name }) { i, r ->
              Column {
                if (i > 0) Hairline()
                ReleaseRow(r, now) { navigate(HelmReleaseKey(r.namespace, r.name)) }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * One release of the list: its glyph, its name, then its status when it is not deployed (in the
 * failing color when it failed), where it is and its revision with its age.
 */
@Composable
private fun ReleaseRow(r: HelmRelease, now: Instant, onClick: () -> Unit) {
  val status = r.latest.status
  val where =
    r.latest.modifiedAt?.let { stringResource(R.string.helm_row_detail_age, r.namespace, r.latest.revision, ago(it, now)) } ?: stringResource(R.string.helm_row_detail, r.namespace, r.latest.revision)
  CephRow(name = r.name, detail = where, state = status.takeIf { it != Helm.DEPLOYED }, bad = status == Helm.FAILED, health = helmHealth(status, Helm.stuckSince(r, now) != null), onClick = onClick)
}

/**
 * One release, as the page of an object: its status is the headline, under it what went wrong.
 * Its status, revision and history come from the labels of its storage objects, shown at once;
 * the chart, the notes, the objects and the values from the payload of its latest revision,
 * read when the page opens, under a line that says how that read goes. The chart of each older
 * revision fills in after that read, from what was kept of it or from its payload. The YAML tab
 * is the manifest of the latest revision; a release is no Kubernetes object and has no events.
 */
@Composable
fun HelmReleaseScreen(key: HelmReleaseKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  // The tab shown, kept here so the list read again does not lose it.
  var tab by rememberSaveable { mutableStateOf(PageTab.OVERVIEW) }
  // Whether the next upgrade fails, which the manifest tells and the list does not.
  var blocked by remember(key) { mutableStateOf(false) }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    // As the page under it last read the list: the header asks for no read of its own.
    val list by data.helmRead.last.collectAsStateWithLifecycle()
    val health = list.value?.of(HelmModule)?.releases?.firstOrNull { it.namespace == key.namespace && it.name == key.name }?.let { Helm.pageHealth(it.latest.status, Helm.stuckSince(it, Instant.now()) != null) ?: PageHealth.WARN.takeIf { blocked } }
    ScreenHeader(key.name, stringResource(R.string.helm_release_subtitle, key.namespace), onBack, titleIsData = true, subtitleIsData = true, health = health)
    WhenOn(IntegrationKind.HELM) {
      LoadContent(data.helmRead, navigate) { read ->
        val list = read.of(HelmModule)
        LaunchedEffect(data, list) { data.helm.history.keep(list.releases) }
        val release = remember(list, key) { list.releases.firstOrNull { it.namespace == key.namespace && it.name == key.name } }
        if (release == null) Gone(key, list) else ReleaseContent(data, release, tab, { tab = it }, { blocked = it }, navigate)
      }
    }
  }
}

@Composable
private fun Gone(key: HelmReleaseKey, list: HelmList) {
  // Scrolls so the pull that reads the list again has something to pull.
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item { Text(stringResource(R.string.helm_gone, key.name, key.namespace), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (list.secretsDenied) item { Note(stringResource(R.string.helm_secrets_denied)) }
  }
}

@Composable
private fun ReleaseContent(data: ClusterData, release: HelmRelease, tab: String, onTab: (String) -> Unit, onBlocked: (Boolean) -> Unit, navigate: (NavKey) -> Unit) {
  val latest = release.latest
  val payloadRead = remember(data, latest) { data.helm.of(latest) }
  val read = loaded(payloadRead)
  val payload = read.value
  val catalog = loaded(data.catalog).value
  val now = Instant.now()
  val stuck = Helm.stuckSince(release, now)
  val charts by data.helm.history.state.collectAsStateWithLifecycle()
  val known = payload?.summary ?: Helm.summaryKey(latest)?.let { charts.summaries[it] }
  LaunchedEffect(data) { data.helm.history.restore() }
  // The older revisions wait for the page's own read to end, well or not.
  val settled = payload != null || read.error != null
  var brought by remember(data, latest) { mutableStateOf(emptyList<String>()) }
  LaunchedEffect(data, release.history, settled, payload?.revision) {
    if (payload != null) brought = data.helm.history.brought(release, payload, now)
    if (settled) data.helm.history.fill(release)
  }
  // A failed revision says why in Helm's words; a pending one that stopped says for how long.
  val failure = payload?.description?.takeIf { latest.status == Helm.FAILED && it.isNotBlank() }?.let { Helm.failure(latest.revision, it) }
  val problem = stuck?.let { txt(R.string.helm_pending_for, ago(it, now)) }
  val headline = raw(latest.status.replaceFirstChar { it.uppercase() })
  val removed = remember(release, payload, catalog) { Helm.removed(release, payload?.objects.orEmpty(), catalog) }
  val blocked =
    removed.takeIf { it.isNotEmpty() }?.let { all -> PageProblem.card(headline, null, PageHealth.WARN, found = txt(R.string.helm_upgrade_fails, all.joinToString { "${it.apiVersion} ${it.kind}" })) }
  SideEffect { onBlocked(blocked != null) }
  val model =
    PageModel(
      title = release.name,
      subtitle = release.namespace,
      copies = emptyList(),
      headline = headline,
      health = Helm.pageHealth(latest.status, stuck != null) ?: PageHealth.WARN.takeIf { blocked != null },
      failure = failure ?: blocked ?: PageProblem.card(raw(latest.status), problem, Helm.pageHealth(latest.status, stuck != null)),
      yaml = payload?.manifest.orEmpty(),
      maskedYaml = MASK,
    )
  // The objects of the manifest, each with what Lookout's index holds of it, for the Resources tab: worked out off the main thread.
  val index = rememberManagedIndex(data)
  val managed by
    produceState<Managed?>(null, payload?.objects, release.namespace, release.latest.modifiedAt, catalog, index) {
      value = payload?.let { p -> withContext(Dispatchers.Default) { ManagedIndex.helm(p.objects, { helmObjectKey(it, release.namespace, catalog) }, index, release.latest.modifiedAt) } }
    }
  // Flux takes the release it manages back by itself, from its HelmRelease: known once the payload is read.
  val byHand = payload != null && payload.flux == null
  val back = if (byHand && Helm.troubled(release, now)) Helm.lastDeployed(release) else null
  var command by remember(release.namespace, release.name) { mutableStateOf<String?>(null) }
  command?.let { c -> CommandSheet(Command(R.string.helm_back_title, R.string.helm_back_line, c)) { command = null } }
  val resourcesFilter = rememberResourcesFilter()
  val openResources = { filter: ManagedFilter ->
    resourcesFilter.filter = filter
    resourcesFilter.kind = null
    onTab(PageTab.RESOURCES)
  }

  PageBody(
    model,
    tab,
    onTab,
    Modifier.fillMaxSize(),
    resources = resourcesTab(managed, resourcesFilter, release.namespace, navigate),
    // No action bar: the tabs end above the navigation bar themselves.
    bottom = { Spacer(Modifier.navigationBarsPadding()) },
    links = {
      val flux = payload?.flux?.let { (namespace, name) -> Link(txt(R.string.helm_link_flux), name, ObjectKey("HelmRelease", namespace, name, FluxPages.HELM)) }
      val stored = Link(txt(R.string.helm_link_stored), latest.storedAs, ObjectKey(latest.storage.kind, latest.namespace, latest.storedAs))
      LinksRow(withNamespace(release.namespace, listOfNotNull(flux, stored)), navigate)
    },
    top = {
      back?.let { good ->
        item(key = "back") {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note(stringResource(R.string.helm_back_to, good.revision), Modifier.padding(horizontal = 4.dp))
            Helm.rollback(release, good)?.let { CommandLine(it) }
          }
        }
      }
      if (byHand) {
        Helm.remap(release, removed)?.let { rewrite ->
          item(key = "remap") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Note(stringResource(R.string.helm_remap), Modifier.padding(horizontal = 4.dp))
              CommandLine(rewrite)
            }
          }
        }
      }
      item(key = "stats") {
        val stats =
          listOfNotNull(
            stat("${latest.revision}", R.string.helm_stat_revision),
            latest.modifiedAt?.let { stat(ago(it, now), R.string.helm_stat_last_change) },
            known?.chartVersion?.let { stat(it, R.string.stat_chart_version) },
            known?.appVersion?.let { stat(it, R.string.helm_stat_app_version) },
          )
        Stats(stats)
      }
      if (payload == null) {
        item(key = "reading") { Column(Modifier.padding(horizontal = 4.dp)) { StateLine(read, stringResource(R.string.helm_reading), fixes = clusterFixes(navigate, rememberPull(payloadRead))) } }
      } else {
        val rows =
          listOfNotNull(
            payload.chart?.let { row(R.string.label_chart, it) },
            brought.ifEmpty { null }?.let { row(R.string.label_revision_changed, Revisions.told(it)) },
            payload.firstDeployed?.let { row(R.string.helm_first_deployed, ObjectFacts.moment(it, now)) },
            payload.lastDeployed?.let { row(R.string.helm_last_deployed, ObjectFacts.moment(it, now)) },
            payload.description?.takeIf { latest.status != Helm.FAILED }?.let { row(R.string.helm_description, it) },
          )
        if (rows.isNotEmpty()) item(key = "chart") { Facts(rows) }
      }

      // The objects stand above the history, which may be long.
      if (payload != null) managed?.let { m -> item(key = "objects") { ResourcesRow(m, stringResource(R.string.helm_objects_none), openResources) } }

      item(key = "history-title") { SectionTitle(stringResource(R.string.helm_section_history)) }
      rowList("revision", release.history) { revision ->
        val key = Helm.summaryKey(revision)
        // The line under the headline says how the read of the latest revision goes.
        val rollback = if (byHand) Helm.rollback(release, revision) else null
        RevisionRow(
          revision,
          now,
          summary = if (revision == latest) known else charts.summaries[key],
          error = charts.failed[key].takeIf { revision != latest },
          stuck = revision == latest && stuck != null,
          onClick = rollback?.let { { command = it } },
        )
      }

      if (payload != null) {
        payload.notes?.let { notes ->
          item(key = "notes-title") { SectionTitle(stringResource(R.string.helm_section_notes), trailing = { CopyButton(stringResource(R.string.helm_notes_copy)) { notes } }) }
          item(key = "notes") {
            val clipped = remember(notes) { KeyValue.clippedLines(notes) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Block { Text(clipped ?: notes, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
              if (clipped != null) LinesClipped()
            }
          }
        }
        item(key = "values") { Values(payload) }
      }
    },
  )
}

/**
 * One revision of the history: its number, its status, when it was written, and its chart with
 * its version once its [summary] is known, or the [error] that kept its payload from being
 * read, the whole line in the failing color. A failed revision has its status alone in that
 * color; a pending one that has [stuck] asks for a look, as its release does. [onClick] opens how
 * to go back to it, for one that can be.
 */
@Composable
private fun RevisionRow(revision: HelmRevision, now: Instant, summary: HelmSummary?, error: String?, stuck: Boolean, onClick: (() -> Unit)?) {
  val chart = summary?.let { s -> listOfNotNull(s.chart, s.chartVersion).joinToString(" ").ifEmpty { null } }
  val unread = summary == null && error != null
  CephRow(
    name = revision.revision.toString(),
    note = revision.modifiedAt?.let { ago(it, now) },
    detail = if (unread) listOfNotNull(revision.status, error).joinToString(" · ") else chart,
    state = revision.status.takeIf { !unread },
    bad = revision.status == Helm.FAILED || unread,
    health = helmHealth(revision.status, stuck),
    onClick = onClick,
  )
}

/**
 * The values given to the release, treated as a Secret's: masked until Show, so nothing of them
 * can be selected before, and copied as sensitive content.
 */
@Composable
private fun Values(payload: HelmPayload) {
  var shown by rememberSaveable(payload.namespace, payload.name, payload.revision) { mutableStateOf(false) }
  val values = payload.values
  Column {
    SectionTitle(
      stringResource(R.string.helm_section_values),
      trailing =
        if (values.isEmpty()) null
        else ({
          TextButton(onClick = { shown = !shown }) { Text(stringResource(if (shown) R.string.object_hide else R.string.object_show)) }
          CopyButton(stringResource(R.string.helm_values_copy), sensitive = true) { values }
        }),
    )
    when {
      values.isEmpty() -> EmptyNote(stringResource(R.string.helm_values_none))
      // A line of a values file can run long (a dashboard kept inline): it is cut, the copy takes it whole.
      shown -> {
        val clipped = remember(values) { KeyValue.clippedLines(values.trimEnd()) }
        SecureWindow(true)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          SensitiveCopies { Block { Text(highlightedYaml(clipped ?: values.trimEnd()), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) } }
          if (clipped != null) LinesClipped()
        }
      }
      else -> Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) { Text(MASK, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp)) }
    }
  }
}

/** A block of text the cluster holds, selectable as one. */
@Composable
private fun Block(content: @Composable () -> Unit) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) { Selectable(Modifier.padding(12.dp)) { content() } }
}

/** Says the text above has lines cut at [KeyValue.SHOW_CHARS] characters: the copy takes them whole. */
@Composable
private fun LinesClipped() {
  Text(stringResource(R.string.object_lines_clipped, KeyValue.SHOW_CHARS), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
