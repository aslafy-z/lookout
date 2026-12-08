package casa.nerds.lookout

import androidx.activity.compose.BackHandler
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.settings.UpdateToast
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertLinkKey
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephClusterKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.CephPoolKey
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.navigation.LicensesKey
import casa.nerds.lookout.navigation.ListDetailSceneStrategy
import casa.nerds.lookout.navigation.LinkPlan
import casa.nerds.lookout.navigation.LinkRoute
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.navigation.SilenceKey
import casa.nerds.lookout.navigation.SilencesKey
import casa.nerds.lookout.navigation.Tabs
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.navigation.TalosFleetTypesKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.navigation.TalosResourcesKey
import casa.nerds.lookout.navigation.TalosTypesKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.navigation.closeFrom
import casa.nerds.lookout.navigation.hasRoomForTwoPanes
import casa.nerds.lookout.navigation.integrationScreen
import casa.nerds.lookout.navigation.listPaneWidth
import casa.nerds.lookout.navigation.machineScreen
import casa.nerds.lookout.navigation.openFrom
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.cloud.CloudSignInSheet
import casa.nerds.lookout.ui.events.EventsScreen
import casa.nerds.lookout.ui.intake.IncomingConfig
import casa.nerds.lookout.ui.intake.ScanScreen
import casa.nerds.lookout.ui.integrations.AlertScreen
import casa.nerds.lookout.ui.integrations.AlertsScreen
import casa.nerds.lookout.ui.integrations.ArgoAppScreen
import casa.nerds.lookout.ui.integrations.ArgoAppsScreen
import casa.nerds.lookout.ui.integrations.CephPoolScreen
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
import casa.nerds.lookout.ui.shell.ShellScreen
import kotlinx.coroutines.launch

@Composable
fun LookoutApp() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val backStack = rememberNavBackStack(Tabs)
  // The main tabs sit side by side in a pager: a swipe or the bar moves between them.
  val tabs = rememberPagerState { TopLevel.entries.size }
  val scope = rememberCoroutineScope()
  val current = TopLevel.entries[tabs.targetPage]
  val navigate: (NavKey) -> Unit = { backStack.add(it) }
  // NavDisplay throws on an empty back stack: the last screen stays.
  val back: () -> Unit = { if (backStack.size > 1) backStack.removeLastOrNull() }
  // Opening a tab closes the screens pushed over the tabs first.
  val open: (TopLevel) -> Unit = { tab ->
    val covered = backStack.size > 1
    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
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

  // A link opens its page over the tab it belongs to, so Back from it stays in the app.
  val follow: (LinkRoute) -> Unit = { route ->
    clusterSheet = false
    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    backStack.addAll(route.stack)
    tabs.requestScrollToPage(route.tab.ordinal)
  }
  val pendingLink by app.links.pending.collectAsStateWithLifecycle()
  var linkAsk by remember { mutableStateOf<LinkPlan.Ask?>(null) }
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
    NavigationSuiteScaffold(
      navigationSuiteItems = {
        TopLevel.entries.forEach { tab ->
          item(
            selected = tab == current,
            onClick = { if (tab == TopLevel.NOW && tab == current && backStack.size == 1) clusterSheet = true else open(tab) },
            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
            label = { TabLabel(stringResource(tab.label)) },
          )
        }
      }
    ) {
      BoxWithConstraints(Modifier.fillMaxSize()) {
        // With room for two panes, a list keeps the left one and what it opens shows on the right.
        val listWidth = if (hasRoomForTwoPanes(maxWidth, maxHeight)) listPaneWidth(maxWidth) else null
        val twoPanes = listWidth != null
        val panes = remember(listWidth) { ListDetailSceneStrategy(listWidth) }
        // A screen opens and closes from its own pane: what the list on the left opens takes the
        // place of what the right pane showed, and its Back closes both. With one pane, the screen
        // is the top of the stack and these are a push and a pop. The list stays on screen, so
        // its field (Search) lets go of the keyboard once it opened something.
        @Composable
        fun navigateFrom(owner: NavKey): (NavKey) -> Unit {
          val focus = LocalFocusManager.current
          return remember(owner, twoPanes, focus) {
            if (twoPanes) { target ->
              focus.clearFocus()
              backStack.openFrom(owner, target)
            } else navigate
          }
        }
        @Composable fun backFrom(owner: NavKey): () -> Unit = remember(owner, twoPanes) { if (twoPanes) { { backStack.closeFrom(owner) } } else back }
        val screens =
          entryProvider {
            entry<Tabs> { key ->
              val navigate = navigateFrom(key)
              HorizontalPager(tabs, Modifier.fillMaxSize(), key = { it }, verticalAlignment = Alignment.Top) { page ->
                when (TopLevel.entries[page]) {
                  TopLevel.NOW -> NowScreen(openTab = open, navigate = navigate, sheet = clusterSheet, onSheet = { clusterSheet = it }, note = linkNote, onDismissNote = { linkNote = null })
                  TopLevel.ORBIT -> OrbitScreen(navigate = navigate)
                  TopLevel.EVENTS -> EventsScreen(onOpenSettings = { navigate(SettingsKey) }, navigate = navigate)
                  TopLevel.SEARCH -> SearchScreen("", onBack = null, navigate = navigate, active = tabs.settledPage == page)
                }
              }
            }
            entry<SettingsKey> { key -> SettingsScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<ClusterKey> { key -> ClusterScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<LicensesKey> { key -> LicensesScreen(onBack = backFrom(key)) }
            entry<TalosKey> { key -> TalosScreen(onBack = backFrom(key), navigate = navigateFrom(key), openTab = open) }
            entry<ObjectKey> { key ->
              // An integration kind the cluster serves at no version its screen knows opens on the generic page.
              val catalog = remember(key) { app.clusters.selected.value?.let { app.data(it).catalog.last.value.value } }
              when (val screen = integrationScreen(key, catalog)) {
                is ArgoAppKey -> ArgoAppScreen(screen, onBack = backFrom(key), navigate = navigateFrom(key))
                CephKey -> CephScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                is CephClusterKey -> CephScreen(onBack = backFrom(key), navigate = navigateFrom(key), wanted = screen)
                is CephPoolKey -> CephPoolScreen(screen, onBack = backFrom(key), navigate = navigateFrom(key))
                ArgoAppsKey -> ArgoAppsScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                AlertsKey -> AlertsScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                HelmReleasesKey -> HelmReleasesScreen(onBack = backFrom(key), navigate = navigateFrom(key))
                is HelmReleaseKey -> HelmReleaseScreen(screen, onBack = backFrom(key), navigate = navigateFrom(key))
                else ->
                  when (val machine = machineScreen(key)) {
                    null -> ObjectScreen(key, onBack = backFrom(key), navigate = navigateFrom(key), openTab = open)
                    else -> MachineScreen(machine, onBack = backFrom(key), navigate = navigateFrom(key))
                  }
              }
            }
            entry<LogsKey> { key -> LogsScreen(key, onBack = backFrom(key)) }
            entry<ShellKey> { key -> ShellScreen(key, onBack = backFrom(key)) }
            entry<SearchKey> { key -> SearchScreen(key.query, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<AlertsKey> { key -> AlertsScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<AlertLinkKey> { key -> AlertsScreen(onBack = backFrom(key), navigate = navigateFrom(key), wanted = key.fingerprint) }
            entry<AlertKey> { key -> AlertScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<SilencesKey> { key -> SilencesScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<SilenceKey> { key -> SilenceScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<ArgoAppsKey> { key -> ArgoAppsScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<ArgoAppKey> { key -> ArgoAppScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<CephKey> { key -> CephScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<CephClusterKey> { key -> CephScreen(onBack = backFrom(key), navigate = navigateFrom(key), wanted = key) }
            entry<CephPoolKey> { key -> CephPoolScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<HelmReleasesKey> { key -> HelmReleasesScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<HelmReleaseKey> { key -> HelmReleaseScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<MachineKey> { key -> MachineScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosLogKey> { key -> TalosLogScreen(key, onBack = backFrom(key)) }
            entry<TalosFilesKey> { key -> TalosFilesScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<EtcdKey> { key -> EtcdScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosTypesKey> { key -> TalosTypesScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosResourcesKey> { key -> TalosResourcesScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosResourceKey> { key -> TalosResourceScreen(key, onBack = backFrom(key)) }
            entry<TalosFleetTypesKey> { key -> TalosFleetTypesScreen(onBack = backFrom(key), navigate = navigateFrom(key)) }
            entry<TalosFleetKey> { key -> TalosFleetScreen(key, onBack = backFrom(key), navigate = navigateFrom(key)) }
          }
        NavDisplay(
          backStack = backStack,
          onBack = back,
          // View models live as long as their screen is on the stack, so a screen opened again
          // (Search after a cluster switch, say) starts fresh.
          entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), OpaqueScreen),
          sceneStrategies = listOf(panes),
          transitionSpec = { push() },
          popTransitionSpec = { pop() },
          predictivePopTransitionSpec = { pop() },
          entryProvider = { key -> ListDetailSceneStrategy.withPane(key, screens(key)) },
        )
        // Above the tab bar, so it covers no header and no action. Settings says the same in its
        // Updates section, so the toast leaves it alone there.
        if (backStack.lastOrNull() != SettingsKey) UpdateToast(Modifier.align(Alignment.BottomCenter).padding(12.dp))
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
  // A config from another app or a scan waits behind the lock; the first-run steps take one too.
  IncomingConfig(open = !locked && onboarding != null)
  // A kubeconfig just imported with clusters of a cloud asks for their credentials, one sheet each.
  val cloudToAsk by app.cloudToAsk.collectAsStateWithLifecycle()
  val stored by app.clusters.clusters.collectAsStateWithLifecycle()
  cloudToAsk.firstNotNullOfOrNull { asked -> stored.firstOrNull { it.key == asked } }?.takeIf { !locked }?.let { asking ->
    key(asking.key) { CloudSignInSheet(asking) { app.cloudToAsk.value -= asking.key } }
  }
  // Another cluster is the owner's call: nothing is read from it before the answer.
  linkAsk?.takeIf { !locked }?.let { ask ->
    val inUse = app.clusters.selected.collectAsStateWithLifecycle().value?.let { clusterName(it) }
    AlertDialog(
      onDismissRequest = { linkAsk = null },
      title = { Text(stringResource(R.string.link_switch_title, clusterName(ask.cluster))) },
      text = { Text(if (inUse != null) stringResource(R.string.link_switch_text, inUse) else stringResource(R.string.link_switch_text_none)) },
      confirmButton = {
        TextButton(onClick = {
          linkAsk = null
          app.clusters.select(ask.cluster)
          follow(ask.route)
        }) { Text(stringResource(R.string.link_switch)) }
      },
      dismissButton = { TextButton(onClick = { linkAsk = null }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }
}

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
  val size = if (style.fontSize.isSpecified) style.fontSize else 12.sp
  BasicText(text, style = style.copy(color = LocalContentColor.current), maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = size))
}
