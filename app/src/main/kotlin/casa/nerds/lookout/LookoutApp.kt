package casa.nerds.lookout

import casa.nerds.lookout.ui.components.PageFrames
import casa.nerds.lookout.ui.components.PageFrame
import casa.nerds.lookout.ui.components.OWN_PAGE_FRAMES
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.settings.MovedToast
import casa.nerds.lookout.ui.settings.UpdateToast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import casa.nerds.lookout.ui.components.LocalImportSpan
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import casa.nerds.lookout.navigation.BackGesture
import casa.nerds.lookout.navigation.BackPreviewScenes
import casa.nerds.lookout.navigation.FollowBackGesture
import casa.nerds.lookout.navigation.previewPop
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertLinkKey
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.navigation.LicensesKey
import casa.nerds.lookout.navigation.DockControls
import casa.nerds.lookout.navigation.LargeScreenSceneStrategy
import casa.nerds.lookout.navigation.ListAnchor
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.navigation.LocalRestOffers
import casa.nerds.lookout.navigation.LocalClusterSwitch
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.navigation.NavPlace
import casa.nerds.lookout.navigation.Navigation
import casa.nerds.lookout.navigation.PaneInfo
import casa.nerds.lookout.navigation.PaneState
import casa.nerds.lookout.navigation.WidePlace
import casa.nerds.lookout.navigation.docks
import casa.nerds.lookout.navigation.openInPanes
import casa.nerds.lookout.navigation.logOwner
import casa.nerds.lookout.navigation.opened
import casa.nerds.lookout.navigation.ownerUnder
import casa.nerds.lookout.navigation.push
import casa.nerds.lookout.navigation.rememberLargeScreen
import casa.nerds.lookout.navigation.underDock
import casa.nerds.lookout.navigation.KeepLastView
import casa.nerds.lookout.navigation.reopenedPages
import casa.nerds.lookout.navigation.LinkPlan
import casa.nerds.lookout.navigation.LinkRoute
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.ui.search.LocalOpenSearch
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.navigation.SilenceKey
import casa.nerds.lookout.navigation.SilencesKey
import casa.nerds.lookout.navigation.Tabs
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.navigation.KindKey
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.objects.KindScreen
import casa.nerds.lookout.ui.objects.ExplainScreen
import casa.nerds.lookout.navigation.TalosFleetTypesKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.navigation.VeleroFileKey
import casa.nerds.lookout.ui.integrations.VeleroFileScreen
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.navigation.TalosResourcesKey
import casa.nerds.lookout.navigation.TalosTypesKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.navigation.closeClusterPages
import casa.nerds.lookout.navigation.asksBeforeClosing
import casa.nerds.lookout.navigation.shellClosedBy
import casa.nerds.lookout.navigation.foldSpan
import casa.nerds.lookout.navigation.closeFrom
import casa.nerds.lookout.navigation.integrationScreen
import casa.nerds.lookout.navigation.machineScreen
import casa.nerds.lookout.navigation.openFrom
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.cloud.CloudSignInSheet
import casa.nerds.lookout.ui.events.EventsScreen
import casa.nerds.lookout.ui.intake.IncomingConfig
import casa.nerds.lookout.ui.intake.ScanScreen
import casa.nerds.lookout.ui.integrations.AlertScreen
import casa.nerds.lookout.ui.integrations.AlertsScreen
import casa.nerds.lookout.ui.integrations.ArgoAppsScreen
import casa.nerds.lookout.ui.integrations.CephScreen
import casa.nerds.lookout.ui.integrations.HelmReleaseScreen
import casa.nerds.lookout.ui.integrations.HelmReleasesScreen
import casa.nerds.lookout.ui.integrations.SilenceScreen
import casa.nerds.lookout.ui.integrations.SilencesScreen
import casa.nerds.lookout.ui.forward.PortForwardsHost
import casa.nerds.lookout.ui.lock.LockScreen
import casa.nerds.lookout.ui.logs.LogsScreen
import casa.nerds.lookout.ui.machines.EtcdScreen
import casa.nerds.lookout.ui.machines.MachineScreen
import casa.nerds.lookout.ui.machines.TalosFilesScreen
import casa.nerds.lookout.ui.machines.TalosFleetScreen
import casa.nerds.lookout.ui.machines.TalosFleetTypesScreen
import casa.nerds.lookout.ui.machines.TalosLogScreen
import casa.nerds.lookout.ui.machines.TalosResourceScreen
import casa.nerds.lookout.ui.machines.TalosResourcesScreen
import casa.nerds.lookout.ui.machines.TalosTypesScreen
import casa.nerds.lookout.ui.now.NowScreen
import casa.nerds.lookout.ui.objects.ObjectScreen
import casa.nerds.lookout.ui.onboarding.OnboardingScreen
import casa.nerds.lookout.ui.orbit.OrbitScreen
import casa.nerds.lookout.ui.search.SearchScreen
import casa.nerds.lookout.ui.settings.ClusterScreen
import casa.nerds.lookout.ui.settings.LicensesScreen
import casa.nerds.lookout.ui.settings.SettingsScreen
import casa.nerds.lookout.ui.settings.TalosScreen
import casa.nerds.lookout.ui.shell.ClosingShell
import casa.nerds.lookout.ui.shell.ShellScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun LookoutApp() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  // The first screen after an update opens on the view the person left; saved state, when the activity has some, wins.
  val restored = remember { app.lastView.take() }
  val backStack = rememberNavBackStack(*(restored?.stack ?: listOf(Tabs)).toTypedArray())
  // The main tabs sit side by side in a pager: a swipe or the bar moves between them.
  val tabs = rememberPagerState(initialPage = restored?.tab?.ordinal ?: 0) { TopLevel.entries.size }
  val scope = rememberCoroutineScope()
  val current = TopLevel.entries[tabs.targetPage]
  val navigate: (NavKey) -> Unit = { backStack.push(it) }
  // Where the window puts the tabs, the panes and a log; it follows a resize, a turn and a fold.
  val screen = rememberLargeScreen()
  val panes = rememberSaveable(saver = PaneState.Saver) { restored?.panes?.state() ?: PaneState() }
  panes.tab = current
  KeepLastView(app.lastView, backStack, panes)
  // In a tall window a log is docked under the panes: what happens in them leaves it where it is.
  val docked = screen.wide == WidePlace.DOCK && backStack.size > 1 && docks(backStack.last())
  // NavDisplay throws on an empty back stack: the last screen stays.
  val back: () -> Unit = { if (backStack.size > 1) backStack.removeLastOrNull() }
  // Opening a tab closes the screens pushed over the tabs first.
  val open: (TopLevel) -> Unit = { tab ->
    val covered = backStack.size > (if (docked) 2 else 1)
    backStack.underDock(docked) { while (size > 1) removeAt(lastIndex) }
    // Another destination: its list is as wide as it goes by itself.
    panes.held = null
    // Under a pushed screen the pager is not laid out, so an animated scroll does nothing: the
    // page is requested instead and taken when the pager comes back.
    if (covered) tabs.requestScrollToPage(tab.ordinal) else scope.launch { tabs.animateScrollToPage(tab.ordinal) }
  }
  // Back from another tab returns to Now; Back from Now leaves the app.
  BackHandler(enabled = backStack.size == 1 && tabs.targetPage != TopLevel.NOW.ordinal) { open(TopLevel.NOW) }

  // The cluster sheet of Now, also opened by a tap on the Now tab while Now shows.
  var clusterSheet by rememberSaveable { mutableStateOf(false) }
  val locked by app.lock.locked.collectAsStateWithLifecycle()
  val onboarding by app.onboarding.showing.collectAsStateWithLifecycle()

  // The cluster of a view reopened after an update, until it is checked against the stored ones.
  var reopenedOf by rememberSaveable { mutableStateOf(restored?.cluster) }
  // A link opens its page over the tab it belongs to, so Back from it stays in the app.
  val follow: (LinkRoute) -> Unit = { route ->
    // The link's pages are of the cluster in use: the check of a reopened view leaves them.
    reopenedOf = null
    clusterSheet = false
    panes.dockExpanded = false
    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    backStack.addAll(route.stack)
    tabs.requestScrollToPage(route.tab.ordinal)
    // A log opens over its pod's page; the page of the pod's workload takes that place once the pod is read.
    (route.stack.lastOrNull() as? LogsKey)?.let { log ->
      scope.launch {
        val pod =
          try {
            app.currentData()?.call(Priority.USER) { it.getPod(log.namespace, log.name) }
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            null
          }
        pod?.let { backStack.ownerUnder(log, logOwner(it)) }
      }
    }
  }
  val pendingLink by app.links.pending.collectAsStateWithLifecycle()
  var linkAsk by remember { mutableStateOf<LinkPlan.Ask?>(null) }
  // The cluster a link switched to: the pages it opened are of that cluster already.
  var linkSwitch by remember { mutableStateOf<String?>(null) }
  // Another cluster: in two panes the pages still open, a docked log above all, read the one left.
  // They close; Settings and the clusters' pages stay, a phone never has others open here. What
  // the lists offered at rest is kept by cluster: back on a cluster, its page shows at once.
  val inUse = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  panes.cluster = inUse
  var lastCluster by rememberSaveable { mutableStateOf(inUse) }
  LaunchedEffect(inUse) {
    if (lastCluster != null && inUse != lastCluster && screen.twoPanes && inUse != linkSwitch) {
      backStack.closeClusterPages()
    }
    linkSwitch = null
    lastCluster = inUse
  }
  // A view reopened after an update is of the cluster it was left on: when that one is gone, the tabs.
  LaunchedEffect(reopenedOf) {
    val cluster = reopenedOf ?: return@LaunchedEffect
    app.clusters.awaitLoaded()
    if (app.clusters.selected.value?.key != cluster) {
      while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
      panes.held = null
      panes.dockStrip = false
      panes.dockExpanded = false
    }
    reopenedOf = null
  }
  // The pane an import was asked from: its sheet opens over it. In two panes only, as every sheet.
  val importSpan = remember { mutableStateOf<Pair<Dp, Dp>?>(null) }
  val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
  // A config from another app asked from no pane: the middle of the window, or the right half of a fold.
  val fold = screen.foldSpan
  val sheetPane = PaneInfo(span = if (screen.twoPanes) importSpan.value ?: ((fold?.second ?: 0.dp) to windowWidth) else null, fold = fold, book = screen.foldHalfOpened)
  // In two panes a switch would close a shell open beside the list: the person says so first.
  var shellExit by remember { mutableStateOf<ShellExit?>(null) }
  // Read when asked, not when composed: a lambda kept by a page (navigateFrom) outlives a cluster switch.
  val clusterNow by rememberUpdatedState(inUse)
  val twoPanesNow by rememberUpdatedState(screen.twoPanes)
  val switchCluster: (StoredCluster) -> Unit = remember(backStack) {
    { c ->
      val shell = (backStack.firstOrNull { it is ShellKey } as ShellKey?)?.takeIf { it.asksBeforeClosing(app.shell.open.value, clusterNow) }
      if (twoPanesNow && c.key != clusterNow && shell != null) shellExit = ShellExit(shell, c) { app.clusters.select(c) } else app.clusters.select(c)
    }
  }
  // So would a row of the list beside it, a tab or Settings: [act] waits for the answer when [change] closes it.
  val askingShell: (MutableList<NavKey>.() -> Unit, () -> Unit) -> Unit = remember(backStack) {
    { change, act ->
      val shell = if (twoPanesNow) backStack.shellClosedBy(change)?.takeIf { it.asksBeforeClosing(app.shell.open.value, clusterNow) } else null
      if (shell != null) shellExit = ShellExit(shell, null, act) else act()
    }
  }
  // A tab opened from the rail, the bar, or a tile or line of a page beside a shell asks too.
  val openTab: (TopLevel) -> Unit = { tab -> askingShell({ underDock(docked) { while (size > 1) removeAt(lastIndex) } }) { open(tab) } }
  // What Now says about the last link, when it could not be followed.
  var linkNote by rememberSaveable { mutableStateOf<String?>(null) }
  // A link may name a kind as kubectl takes it (cephclusters, cephcluster.ceph.rook.io): the
  // cluster's catalog gives its kind, so it opens on the same screen as the kind's own name.
  suspend fun canonical(route: LinkRoute, link: String): LinkRoute {
    val target = Links.parse(link)?.target as? LinkTarget.Object ?: return route
    val data = app.currentData() ?: return route
    val kind = runCatching { data.kindOf(target.kind, target.group) }.getOrNull() ?: return route
    val group = kind.type.group.takeIf { !kind.builtIn && it.isNotEmpty() }
    val catalog = data.catalog.last.value.value
    if (kind.kind == target.kind && group == target.group && catalog == null) return route
    return Links.route(target.copy(kind = kind.kind, group = group), catalog)
  }
  // A link waits behind the lock and the first-run steps, and is read once the stored clusters are.
  LaunchedEffect(pendingLink, locked, onboarding) {
    val incoming = pendingLink ?: return@LaunchedEffect
    val link = incoming.text
    if (locked || onboarding != false) return@LaunchedEffect
    app.clusters.awaitLoaded()
    linkAsk = null
    linkNote = null
    when (val plan = Links.plan(link, app.clusters.clusters.value, app.clusters.selected.value)) {
      is LinkPlan.Open -> follow(canonical(plan.route, link))
      is LinkPlan.Ask -> linkAsk = plan
      is LinkPlan.Unknown -> {
        follow(Links.route(LinkTarget.Now))
        linkNote = app.getString(R.string.link_unknown, plan.link)
      }
      is LinkPlan.NoCluster -> {
        follow(Links.route(LinkTarget.Now))
        linkNote = app.getString(R.string.link_no_cluster, plan.name)
      }
    }
    app.links.done(incoming)
  }
  Box(Modifier.fillMaxSize().dropsSelectionOnTapOutside()) {
    // Around the rail too: its cluster menu asks about a shell as the list's switchers do.
    val onTab: (TopLevel) -> Unit = { tab ->
      // A dock that took the window gives it back: what the tab changes shows.
      panes.dockExpanded = false
      when {
        // A folded list comes back on a tap of its tab, with the cluster and Settings it holds in a bar window; the page beside it stays.
        screen.twoPanes && tab == current && panes.anchor == ListAnchor.FOLDED -> panes.held = null
        tab == TopLevel.NOW && tab == current && backStack.size == 1 -> clusterSheet = true
        else -> openTab(tab)
      }
    }
    // The magnifier of any tab: Browse, ready to type.
    var searchAsked by remember { mutableStateOf(false) }
    val openSearch = {
      searchAsked = true
      onTab(TopLevel.SEARCH)
    }
    CompositionLocalProvider(LocalClusterSwitch provides switchCluster, LocalOpenSearch provides openSearch) {
    Navigation(
      screen,
      current,
      onTab = onTab,
      switching = clusterSheet && screen.nav == NavPlace.RAIL,
      onSwitching = { clusterSheet = it },
      navigate = { key ->
        askingShell({ underDock(docked) { openFrom(Tabs, key) } }) {
          panes.dockExpanded = false
          backStack.underDock(docked) { openFrom(Tabs, key) }
        }
      },
      label = { TabLabel(it) },
    ) {
      // Two panes wait for the window's fold, under the launch screen: no list starts at 400 dp, then jumps to the fold.
      if (screen.pending) return@Navigation
      CompositionLocalProvider(LocalPane provides PaneInfo(large = screen.nav != NavPlace.PHONE, clusterInRail = screen.nav == NavPlace.RAIL, fold = screen.foldSpan, book = screen.foldHalfOpened), LocalImportSpan provides importSpan) {
      Box(Modifier.fillMaxSize()) {
        // With room for two panes, a list keeps the left one and what it opens shows on the right.
        val twoPanes = screen.twoPanes
        val dock =
          remember(panes, backStack) {
            DockControls(expanded = false, onExpand = { panes.dockExpanded = true }, onRestore = { panes.dockExpanded = false; panes.dockStrip = false }, onStrip = { panes.dockStrip = true }, onClose = { if (backStack.size > 1 && docks(backStack.last())) backStack.removeAt(backStack.lastIndex) })
          }
        val expandedDock = remember(dock) { DockControls(expanded = true, onExpand = dock.onExpand, onRestore = dock.onRestore, onStrip = dock.onStrip, onClose = dock.onClose) }
        // The next log opens docked, whatever the last one was left as; a resize, a turn or a restart keeps how this one is.
        // Set while composing, before the scene reads it: the next log's first frame is already docked.
        val logOnTop = backStack.lastOrNull()?.takeIf { backStack.size > 1 && docks(it) }?.toString()
        panes.dockShows(logOnTop)
        // Back from a dock that took the window puts it back under the panes.
        val dockTookWindow = docked && panes.dockExpanded
        // A screen opens and closes from its own pane: what the list on the left opens takes the
        // place of what the right pane showed, and its Back closes both. With one pane, the screen
        // is the top of the stack and these are a push and a pop. The list stays on screen, so
        // its field (Search) lets go of the keyboard once it opened something.
        @Composable
        fun navigateFrom(owner: NavKey): (NavKey) -> Unit {
          val focus = LocalFocusManager.current
          val pane = LocalPane.current
          return remember(owner, twoPanes, focus, docked, pane.beside, pane.atRest) {
            if (twoPanes) { target ->
              focus.clearFocus()
              askingShell({ openInPanes(owner, target, docked, pane.atRest) }) {
                // What opens shows in the panes: a dock that took the window gives it back.
                panes.dockExpanded = false
                // A row of a narrowed list on the left changes the page beside it and keeps the list as narrow.
                if (pane.beside) panes.keepNarrowFor(target.opened)
                backStack.openInPanes(owner, target, docked, pane.atRest)
              }
            } else navigate
          }
        }
        @Composable
        fun backFrom(owner: NavKey): () -> Unit =
          remember(owner, twoPanes, docked) {
            if (!twoPanes) back
            // The arrow of a page under the dock closes that page and leaves the log; the dock closes itself.
            else if (docked && owner == backStack.last()) dock.onClose
            else { { backStack.underDock(docked) { if (owner in this) closeFrom(owner) } } }
          }
        // A log that took the window from the dock offers the way back under the panes. One call
        // site for both, so the log keeps its own state (its place, its filters) across the change.
        @Composable
        fun Dockable(key: NavKey, content: @Composable () -> Unit) {
          CompositionLocalProvider(LocalDock provides if (dockTookWindow && key == backStack.last()) expandedDock else LocalDock.current, content = content)
        }
        val screens =
          entryProvider {
            // Each tab is a page of its own, with its own line (PageFrame).
            entry<Tabs>(metadata = OWN_PAGE_FRAMES) { key ->
              val navigate = navigateFrom(key)
              HorizontalPager(tabs, Modifier.fillMaxSize(), key = { it }, verticalAlignment = Alignment.Top) { page ->
                PageFrame(TopLevel.entries[page].name) {
                // Each tab names what the pane beside it shows at rest; the pane takes the word of the tab in view.
                val offers = remember(page, twoPanes) { if (twoPanes) panes.offers(PaneState.restSlot(Tabs, TopLevel.entries[page])) else null }
                CompositionLocalProvider(LocalRestOffers provides offers) {
                  when (TopLevel.entries[page]) {
                    TopLevel.NOW -> NowScreen(openTab = openTab, navigate = navigate, sheet = clusterSheet && screen.nav != NavPlace.RAIL, onSheet = { clusterSheet = it }, note = linkNote, onDismissNote = { linkNote = null })
                    TopLevel.ORBIT -> OrbitScreen(navigate = navigate)
                    TopLevel.EVENTS -> EventsScreen(onOpenSettings = { navigate(SettingsKey) }, navigate = navigate)
                    TopLevel.SEARCH -> SearchScreen("", onBack = null, navigate = navigate, active = tabs.settledPage == page, raise = searchAsked, onRaised = { searchAsked = false })
                  }
                }
                }
              }
            }
            entry<SettingsKey> { key -> SettingsScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<ClusterKey> { key -> ClusterScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<LicensesKey> { key -> LicensesScreen(onBack = backFrom(key)) }
            entry<TalosKey> { key -> TalosScreen(onBack = backFrom(key), navigate = navigateFrom(key), openTab = openTab) }
            entry<ObjectKey> { key ->
              // An integration kind the cluster serves at no version its screen knows opens on the generic page.
              val catalog = remember(key) { app.clusters.selected.value?.let { app.data(it).catalog.last.value.value } }
              when (val screen = integrationScreen(key, catalog)) {
                CephKey -> CephScreen(onBack = backFrom(key), navigate = navigateFrom(key), openTab = openTab)
                ArgoAppsKey -> ArgoAppsScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                AlertsKey -> AlertsScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                HelmReleasesKey -> HelmReleasesScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                is HelmReleaseKey -> HelmReleaseScreen(screen, onBack = backFrom(key), navigate = navigateFrom(key))
                else ->
                  when (val machine = machineScreen(key)) {
                    null -> ObjectScreen(key, onBack = backFrom(key), navigate = navigateFrom(key), openTab = openTab)
                    else -> MachineScreen(machine, onBack = backFrom(key), navigate = navigateFrom(key))
                  }
              }
            }
            entry<LogsKey> { key -> Dockable(key) { LogsScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) } }
            entry<ShellKey> { key -> ShellScreen(key, onBack = backFrom(key)) }
            entry<SearchKey> { key -> SearchScreen(key.query, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<AlertsKey> { key -> AlertsScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<AlertLinkKey> { key -> AlertsScreen(onBack = backFrom(key), navigate = navigateFrom(key), wanted = key.fingerprint) }
            entry<AlertKey> { key -> AlertScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<SilencesKey> { key -> SilencesScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<SilenceKey> { key -> SilenceScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<ArgoAppsKey> { key -> ArgoAppsScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<CephKey> { key -> CephScreen(onBack = backFrom(key), navigate = navigateFrom(key), openTab = openTab) }
            entry<HelmReleasesKey> { key -> HelmReleasesScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<HelmReleaseKey> { key -> HelmReleaseScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<MachineKey> { key -> MachineScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosLogKey> { key -> Dockable(key) { TalosLogScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) } }
            entry<VeleroFileKey> { key -> Dockable(key) { VeleroFileScreen(key, onBack = backFrom(key)) } }
            entry<TalosFilesKey> { key -> TalosFilesScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<EtcdKey> { key -> EtcdScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosTypesKey> { key -> TalosTypesScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosResourcesKey> { key -> TalosResourcesScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosResourceKey> { key -> TalosResourceScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosFleetTypesKey> { key -> TalosFleetTypesScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosFleetKey> { key -> TalosFleetScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<KindKey> { key -> KindScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<ExplainKey> { key -> ExplainScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
          }
        // The page a list shows beside it at rest is no entry of the back stack: it keeps its view
        // models in a store of its own, emptied when another page takes its place.
        val restStore: RestStore = viewModel()
        val reopened = remember(app.lastView) { reopenedPages(app.lastView) }
        val strategy =
          remember(screen, panes, dockTookWindow, dock) {
            LargeScreenSceneStrategy(screen, panes, dockTookWindow, dock, popIfTop = { key -> if (backStack.size > 1 && backStack.last() == key) backStack.removeAt(backStack.lastIndex) }) { key ->
              // The same key names another object in another cluster: its view models are not kept across a switch.
              val cluster = panes.cluster
              remember(cluster, key) { restStore.show(cluster, key) }
              // No entry of the back stack: it takes its own line, as the decorators give the others.
              CompositionLocalProvider(LocalViewModelStoreOwner provides restStore) { key(cluster, key) { PageFrame { screens(key).Content() } } }
            }
          }
        val entries =
          rememberDecoratedNavEntries(
            backStack,
            // View models live as long as their screen is on the stack, so a screen opened again
            // (Search after a cluster switch, say) starts fresh.
            listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), reopened, OpaqueScreen, PageFrames),
          ) { key -> LargeScreenSceneStrategy.withPane(key, screens(key)) }
        // The back gesture is followed here so every page draws Material's predictive back under the finger.
        val gesture = remember { BackGesture() }
        val previewScenes = remember(gesture) { BackPreviewScenes(gesture) }
        val sceneState = rememberSceneState(entries, listOf(strategy), listOf(previewScenes), onBack = back)
        val navigationState = rememberNavigationEventState(sceneState)
        FollowBackGesture(gesture, navigationState)
        NavigationBackHandler(sceneState, navigationState, onBackCancelled = gesture::cancelled, onBackCompleted = {
          gesture.completed()
          back()
        })
        NavDisplay(
          sceneState,
          navigationState,
          transitionSpec = { push() },
          popTransitionSpec = { pop() },
          predictivePopTransitionSpec = { previewPop() },
        )
        // Above the tab bar, so it covers no header and no action. Settings says the same in its
        // Updates section, so the toast leaves it alone there.
        if (backStack.lastOrNull() != SettingsKey) {
          UpdateToast(Modifier.align(Alignment.BottomCenter).padding(12.dp))
          MovedToast(Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
        BackHandler(enabled = dockTookWindow) { panes.dockExpanded = false }
      }
      }
    }
    }
    // Over the app, so Now is already loading behind the last step; under the lock.
    when (onboarding) {
      null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
      true ->
        OnboardingScreen(
          onDone = {
            app.onboarding.finish()
            open(TopLevel.NOW)
          },
        )
      false -> Unit
    }
    // Over the first-run steps too, which offer it; under the lock, which also stops the camera.
    val scan by app.intake.scan.collectAsStateWithLifecycle()
    scan?.takeIf { !locked }?.let { ScanScreen(it) }
    if (locked) LockScreen()
  }
  PortForwardsHost()
  // Over the pane that asked for the import, or the middle of the window for a config from another app.
  CompositionLocalProvider(LocalPane provides sheetPane) {
    // A config from another app or a scan waits behind the lock; the first-run steps take one too.
    IncomingConfig(open = !locked && onboarding != null, firstRun = onboarding == true)
    // A kubeconfig just imported with clusters of a cloud asks for their credentials, one sheet each.
    val cloudToAsk by app.cloudToAsk.collectAsStateWithLifecycle()
    val stored by app.clusters.clusters.collectAsStateWithLifecycle()
    cloudToAsk.firstNotNullOfOrNull { asked -> stored.firstOrNull { it.key == asked } }?.takeIf { !locked }?.let { asking ->
      key(asking.key) { CloudSignInSheet(asking) { app.cloudToAsk.value -= asking.key } }
    }
  }
  // Once nothing waits to be imported, the next import says where it was asked from again.
  val pendingImport by app.intake.pending.collectAsStateWithLifecycle()
  val cloudWaiting by app.cloudToAsk.collectAsStateWithLifecycle()
  LaunchedEffect(pendingImport == null && cloudWaiting.isEmpty()) { if (pendingImport == null && cloudWaiting.isEmpty()) importSpan.value = null }
  // A scan closed without a config leaves nothing to import; one that read a config made it pending first.
  val scanning = app.intake.scan.collectAsStateWithLifecycle().value != null
  LaunchedEffect(scanning) { if (!scanning && app.intake.pending.value == null && app.cloudToAsk.value.isEmpty()) importSpan.value = null }
  // Its confirmation sheet opens over the shell's pane: the right half of a fold, else the window.
  shellExit?.takeIf { !locked }?.let { exit ->
    CompositionLocalProvider(LocalPane provides PaneInfo(span = if (screen.twoPanes) (fold?.second ?: 0.dp) to windowWidth else null, fold = fold, book = screen.foldHalfOpened)) {
    ClosingShell(
      exit.shell,
      exit.switchTo?.let { clusterName(it) },
      onLeave = {
        shellExit = null
        exit.act()
      },
      onCancel = { shellExit = null },
    )
    }
  }
  // Another cluster is the owner's call: nothing is read from it before the answer.
  // Over the middle of the window, or the right half of a fold, as a config from another app.
  linkAsk?.takeIf { !locked }?.let { ask ->
    val inUse = app.clusters.selected.collectAsStateWithLifecycle().value?.let { clusterName(it) }
    CompositionLocalProvider(LocalPane provides sheetPane) {
    PaneDialog(
      onDismissRequest = { linkAsk = null },
      title = { Text(stringResource(R.string.link_switch_title, clusterName(ask.cluster))) },
      text = { Text(if (inUse != null) stringResource(R.string.link_switch_text, inUse) else stringResource(R.string.link_switch_text_none)) },
      confirmButton = {
        TextButton(onClick = {
          linkAsk = null
          linkSwitch = ask.cluster.key
          app.clusters.select(ask.cluster)
          follow(ask.route)
        }) { Text(stringResource(R.string.link_switch)) }
      },
      dismissButton = { TextButton(onClick = { linkAsk = null }) { Text(stringResource(R.string.write_cancel)) } },
    )
    }
  }
  // An etcd snapshot the last process died writing: removed at the start, told once, past the lock and the first-run steps.
  val leftover by app.snapshotLeftover.collectAsStateWithLifecycle()
  leftover?.takeIf { !locked && onboarding == false }?.let { told ->
    CompositionLocalProvider(LocalPane provides sheetPane) {
      PaneDialog(
        onDismissRequest = { app.leftoverShown() },
        title = { Text(stringResource(R.string.etcd_snapshot_leftover_title)) },
        text = { Text(told.text()) },
        confirmButton = { TextButton(onClick = { app.leftoverShown() }) { Text(stringResource(R.string.drain_close)) } },
      )
    }
  }
}

/** A way out of two panes that closes [shell]: a switch to [switchTo], or a row, a tab or Settings; [act] once the person agrees. */
private class ShellExit(val shell: ShellKey, val switchTo: StoredCluster?, val act: () -> Unit)

/**
 * Every screen paints its own background, so while the back gesture previews the screen behind,
 * the two never show through each other.
 */
private val OpaqueScreen =
  NavEntryDecorator<NavKey>(decorate = { entry -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { entry.Content() } })

// A screen opened slides in from the right over the one it leaves, which drifts left and dims.
// Going back plays it in reverse, and the back gesture drives the same slide under the finger.
private fun push(): ContentTransform =
  (slideInHorizontally { it } togetherWith slideOutHorizontally { -it / 4 } + fadeOut(targetAlpha = DIMMED))

private fun pop(): ContentTransform =
  // The screen leaving stays on top while the one behind comes back from under it.
  ContentTransform(slideInHorizontally { -it / 4 } + fadeIn(initialAlpha = DIMMED), slideOutHorizontally { it }, targetContentZIndex = -1f)

private const val DIMMED = 0.5f

/** A tab label stays on one line at any font size: it shrinks to fit instead of wrapping. */
@Composable
private fun TabLabel(text: String) {
  val style = LocalTextStyle.current
  val size = if (style.fontSize.isSpecified) style.fontSize else MaterialTheme.typography.labelMedium.fontSize
  BasicText(text, style = style.copy(color = LocalContentColor.current), maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = size))
}

/**
 * The view models of the page a list shows beside it at rest: they live until another page takes
 * its place, or the same page of another cluster.
 */
class RestStore : ViewModel(), ViewModelStoreOwner {
  override val viewModelStore = ViewModelStore()
  private var shown: Pair<String?, NavKey>? = null

  /** [key] of [cluster] is the page at rest: the view models of the one before it are cleared. */
  fun show(cluster: String?, key: NavKey) {
    val next = cluster to key
    if (shown != null && shown != next) viewModelStore.clear()
    shown = next
  }

  override fun onCleared() = viewModelStore.clear()
}
