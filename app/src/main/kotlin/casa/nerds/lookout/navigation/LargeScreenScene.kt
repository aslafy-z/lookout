package casa.nerds.lookout.navigation

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * The panes of a window with room for two ([LargeScreen.twoPanes]): a list on the left, what it
 * opened on the right, and in a tall window a log docked under both, as [largePanes] places
 * them. Without that room, or once the dock took the window ([dockExpanded]), every screen shows
 * alone. Each entry carries what the panes need of its key in its metadata ([withPane]).
 *
 * [rest] draws the page a list offers ([OfferRest]) while nothing is open beside it; [dock] acts
 * on the docked log.
 */
class LargeScreenSceneStrategy(
  private val screen: LargeScreen,
  private val state: PaneState,
  private val dockExpanded: Boolean,
  private val dock: DockControls,
  private val rest: @Composable (NavKey) -> Unit,
) : SceneStrategy<NavKey> {
  override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
    if (!screen.twoPanes) return null
    val slots = entries.map { Slot(it.metadata[PANE] as? Pane ?: Pane.DETAIL, docks(keyOf(it)), it.contentKey) }
    val panes = largePanes(slots, { it.pane }, { it.docks }, screen.wide) ?: return null
    if (panes.dock != null && dockExpanded) return null
    // The row the list marks is the page it opened, whatever that page opened over itself since.
    val opened = entries.getOrNull(panes.list + 1)?.takeIf { panes.detail != null }
    return LargeScene(entries[panes.list], panes.detail?.let(entries::get), panes.dock?.let(entries::get), opened?.let(::keyOf), entries.dropLast(1), screen, state, dock, rest)
  }

  /** What [largePanes] compares: two entries of the same content are the same screen. */
  private data class Slot(val pane: Pane, val docks: Boolean, val content: Any)

  companion object {
    private const val PANE = "casa.nerds.lookout.pane"
    private const val KEY = "casa.nerds.lookout.key"

    /** The key of [entry], as [withPane] kept it. */
    fun keyOf(entry: NavEntry<NavKey>): NavKey = entry.metadata.getValue(KEY) as NavKey

    /** [entry], the screen of [key], with its pane ([paneOf]) and its key in its metadata. */
    fun withPane(key: NavKey, entry: NavEntry<NavKey>): NavEntry<NavKey> = NavEntry(key, entry.contentKey, entry.metadata + (PANE to paneOf(key)) + (KEY to key)) { entry.Content() }
  }
}

/**
 * [list], beside it [detail], and under both [dock]. The scene is the list's: what opens beside
 * it changes in place, and the page turns only when another list takes the left pane or the
 * window changes where a log goes.
 */
private data class LargeScene(
  val list: NavEntry<NavKey>,
  val detail: NavEntry<NavKey>?,
  val dock: NavEntry<NavKey>?,
  val opened: NavKey?,
  override val previousEntries: List<NavEntry<NavKey>>,
  val screen: LargeScreen,
  val state: PaneState,
  val controls: DockControls,
  val rest: @Composable (NavKey) -> Unit,
) : Scene<NavKey> {
  // A window resized across the height where a log docks is another scene: the log's page changes pane, which Navigation does between scenes, not inside one.
  override val key: Any = Triple(LargeScene::class, list.contentKey, screen.wide)
  override val entries: List<NavEntry<NavKey>> = listOfNotNull(list, detail, dock)
  override val content: @Composable () -> Unit = {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val area = maxHeight
      // In a book posture the dock keeps to the right half: a line of log does not bend around the fold.
      val underDetail = screen.foldHalfOpened
      Column(Modifier.fillMaxSize()) {
        // Over a dock the panes end above it: their action bars leave no room for the navigation bar, which the dock takes.
        Panes(Modifier.weight(1f).then(if (dock != null && !underDetail) Modifier.consumeWindowInsets(NAV_BOTTOM) else Modifier), docked = dock != null && underDetail) {
          if (dock != null && underDetail) Docked(dock, area, pastFold = true)
        }
        if (dock != null && !underDetail) Docked(dock, area, pastFold = false)
      }
    }
  }

  /** The two panes, the divider between them and its handle; [under] goes at the foot of the right one, a dock when [docked]. */
  @Composable
  private fun Panes(modifier: Modifier, docked: Boolean, under: @Composable () -> Unit) {
    val density = LocalDensity.current
    val listKey = LargeScreenSceneStrategy.keyOf(list)
    val slot = PaneState.restSlot(listKey, state.tab)
    val resting = state.resting(slot).takeIf { detail == null }
    // What the person did to the list beside a page at rest holds for any page the list shows there.
    val page = (detail?.let(LargeScreenSceneStrategy::keyOf)?.toString() ?: resting?.let { "rest:$slot" } ?: listKey.toString())
    val wantsWidth = detail?.let { wantsWidth(LargeScreenSceneStrategy.keyOf(it)) } == true
    val anchor = state.anchorFor(screen, page, wantsWidth)
    val target = with(density) { screen.anchors.getValue(anchor).toPx() }
    LaunchedEffect(target, anchor) {
      state.anchor = anchor
      if (state.listWidth.value < 0f) state.listWidth.snapTo(target) else state.listWidth.animateTo(target, spring(stiffness = SLIDE_STIFFNESS))
    }
    val width = with(density) { (if (state.listWidth.value < 0f) target else state.listWidth.value).toDp() }
    BoxWithConstraints(modifier.fillMaxWidth()) {
      // Where each pane lies across the window, once the list has settled: a sheet opens over the pane that asked.
      val rail = if (screen.nav == NavPlace.RAIL) LargeScreen.RAIL_WIDTH else 0.dp
      val parts = rail + screen.anchors.getValue(anchor)
      val listPane = LocalPane.current.copy(beside = true, compact = width < LargeScreen.COMPACT_BELOW, selected = (opened ?: resting)?.let { listOfNotNull(it.toString(), subjectOf(it)?.toString()) }.orEmpty(), span = rail to parts)
      val detailPane = LocalPane.current.copy(span = parts to rail + maxWidth)
      Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(width).fillMaxHeight().clipToBounds()) {
          // Under its compact width the list slides out from under the divider instead of being squeezed.
          Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(max(width, LargeScreen.COMPACT_WIDTH)).fillMaxHeight()) {
            CompositionLocalProvider(
              LocalPane provides listPane,
              LocalRestOffers provides remember(listKey) { state.offers(PaneState.restSlot(listKey, state.tab)) },
            ) {
              list.Content()
            }
          }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).fillMaxHeight()) {
          Box(Modifier.weight(1f).fillMaxWidth().then(if (docked) Modifier.consumeWindowInsets(NAV_BOTTOM) else Modifier)) {
            when {
              detail != null -> CompositionLocalProvider(LocalPane provides detailPane) { detail.Content() }
              resting != null -> CompositionLocalProvider(LocalPane provides detailPane.copy(atRest = true)) { rest(resting) }
              else -> RestSkeleton()
            }
          }
          under()
        }
      }
      ListHandle(page, wantsWidth, anchor)
    }
  }

  /** The handle on the divider: a drag moves the list to another anchor, a tap narrows or widens it. */
  @Composable
  private fun BoxScope.ListHandle(page: String, wantsWidth: Boolean, anchor: ListAnchor) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val most = with(density) { screen.anchors.values.max().toPx() }
    fun settle(to: ListAnchor) {
      state.hold(screen, page, wantsWidth, to)
      state.anchor = to
      scope.launch { state.listWidth.animateTo(with(density) { screen.anchors.getValue(to).toPx() }, spring(stiffness = SLIDE_STIFFNESS)) }
    }
    val drag = rememberDraggableState { delta -> scope.launch { state.listWidth.snapTo((state.listWidth.value + delta).coerceIn(0f, most)) } }
    val wider = stringResource(R.string.pane_wider)
    val narrower = stringResource(R.string.pane_narrower)
    val label = stringResource(R.string.pane_handle)
    val at = stringResource(anchorName(anchor))
    // A tap brings a hidden list back to where it goes by itself, and otherwise swaps compact and full.
    val tapTo =
      when (anchor) {
        ListAnchor.FOLDED -> screen.restingAnchor(wantsWidth)
        ListAnchor.COMPACT -> ListAnchor.FULL
        else -> ListAnchor.COMPACT
      }
    val tapLabel = stringResource(if (tapTo == ListAnchor.COMPACT) R.string.pane_narrower else R.string.pane_wider)
    // On a fold the handle sits past it, in the right pane: nothing to grab lies on the crease.
    val shift = if (screen.foldAt != null && anchor == ListAnchor.FULL) HANDLE_WIDTH / 2 else 0.dp
    Box(
      Modifier.align(Alignment.CenterStart)
        .offset { IntOffset((state.listWidth.value.coerceAtLeast(0f) + (shift - HANDLE_WIDTH / 2).toPx()).toInt().coerceAtLeast(0), 0) }
        .size(HANDLE_WIDTH, HANDLE_HEIGHT)
        .draggable(drag, Orientation.Horizontal, reverseDirection = LocalLayoutDirection.current == LayoutDirection.Rtl, onDragStopped = { velocity -> settle(screen.anchorNear(with(density) { state.listWidth.value.toDp() }, with(density) { velocity.toDp() })) })
        .clickable(onClickLabel = tapLabel) { settle(tapTo) }
        .semantics {
          contentDescription = label
          stateDescription = at
          role = Role.Button
          // Said with the handle's own name, so a screen reader offers the tap on the node it reads.
          onClick(tapLabel) {
            settle(tapTo)
            true
          }
          customActions =
            listOf(
              CustomAccessibilityAction(wider) {
                settle(screen.anchorBeside(anchor, wider = true))
                true
              },
              CustomAccessibilityAction(narrower) {
                settle(screen.anchorBeside(anchor, wider = false))
                true
              },
            )
        },
      contentAlignment = Alignment.Center,
    ) {
      Box(Modifier.size(4.dp, 32.dp).background(MaterialTheme.colorScheme.outline, Corners.pill))
    }
  }

  /**
   * [dock] under the panes of an [area] high window, or its strip. Its header row is its handle
   * ([DockControls.handle]): a drag there sets its height, and let go under its least height it
   * becomes the strip. A grip marks it, clear of a flat fold. [pastFold]: it is drawn under the
   * right pane only, already clear of the fold.
   */
  @OptIn(ExperimentalLayoutApi::class)
  @Composable
  private fun Docked(dock: NavEntry<NavKey>, area: Dp, pastFold: Boolean) {
    val key = LargeScreenSceneStrategy.keyOf(dock)
    val density = LocalDensity.current
    Hairline()
    // With the keyboard up the dock is its strip: the keyboard has its place, and the page being typed in keeps the rest.
    var typedIn by remember { mutableStateOf(false) }
    if (state.dockStrip || WindowInsets.isImeVisible && !typedIn) {
      DockStrip(key)
      return
    }
    val toFold = screen.dockFold?.let { area - it }?.takeIf { it > 0.dp }
    val fraction = state.dockFraction ?: dockFraction(area)
    val height = dockHeight(area, fraction, toFold)
    var dragged by remember { mutableStateOf<Dp?>(null) }
    val drag = rememberDraggableState { delta -> dragged = (dragged ?: height) - with(density) { delta.toDp() } }
    LaunchedEffect(dragged) { dragged?.let { state.dockFraction = dockHeight(area, it / area) / area } }
    // On a horizontal fold the dock's top is the fold: nothing to drag.
    val handle =
      if (toFold != null) Modifier
      else
        Modifier.draggable(
          drag,
          Orientation.Vertical,
          onDragStopped = {
            if ((dragged ?: height) < LargeScreen.DOCK_MIN - STRIP_PULL) state.dockStrip = true
            dragged = null
          },
        )
    val docked = remember(controls, handle) { controls.withHandle(handle) }
    // The dock keeps its last line and Follow above the navigation bar the panes left it.
    Box(Modifier.fillMaxWidth().height(height).background(MaterialTheme.colorScheme.background).windowInsetsPadding(NAV_BOTTOM)) {
      // A filter typed in the dock itself keeps it open over the keyboard.
      Box(Modifier.fillMaxSize().onFocusChanged { typedIn = it.hasFocus }.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        CompositionLocalProvider(LocalDock provides docked) { dock.Content() }
      }
      if (toFold == null) DockGrip(area, height, pastFold)
    }
  }

  /** The mark of the dock's handle, over its header row; a screen reader gets "Taller dock" and "Shorter dock" on it. */
  @Composable
  private fun BoxScope.DockGrip(area: Dp, height: Dp, pastFold: Boolean) {
    fun resize(by: Float) {
      state.dockFraction = dockHeight(area, height / area + by) / area
    }
    val taller = stringResource(R.string.dock_taller)
    val shorter = stringResource(R.string.dock_shorter)
    val label = stringResource(R.string.dock_handle)
    val start = screen.dockHandleStart(pastFold)
    Box(Modifier.align(Alignment.TopStart).padding(start = start).fillMaxWidth().height(DOCK_GRIP_HEIGHT), contentAlignment = Alignment.TopCenter) {
      Box(
        Modifier.size(48.dp, DOCK_GRIP_HEIGHT).semantics {
          contentDescription = label
          customActions =
            listOf(
              CustomAccessibilityAction(taller) {
                resize(DOCK_STEP)
                true
              },
              CustomAccessibilityAction(shorter) {
                resize(-DOCK_STEP)
                true
              },
            )
        },
        contentAlignment = Alignment.Center,
      ) {
        Box(Modifier.size(32.dp, 4.dp).background(MaterialTheme.colorScheme.outline, Corners.pill))
      }
    }
  }

  /** The dock as one line: what is docked, still read behind it, and the way back to it. */
  @Composable
  private fun DockStrip(key: NavKey) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).windowInsetsPadding(NAV_BOTTOM).height(LargeScreen.DOCK_STRIP).clickable(onClickLabel = stringResource(R.string.dock_restore), onClick = controls.onRestore).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.dock_logs), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.width(12.dp))
      Text(dockSubject(key), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
      IconButton(onClick = controls.onRestore) { Icon(painterResource(R.drawable.ic_dock_up), contentDescription = stringResource(R.string.dock_restore)) }
      IconButton(onClick = controls.onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.dock_close)) }
    }
  }

  private companion object {
    val HANDLE_WIDTH = 24.dp
    val HANDLE_HEIGHT = 72.dp
    /** The grip of the dock, at the top of its header row. */
    val DOCK_GRIP_HEIGHT = 8.dp

    /** How far under its least height the dock is pulled before it becomes the strip. */
    val STRIP_PULL = 40.dp
    const val DOCK_STEP = 0.1f
    const val SLIDE_STIFFNESS = 500f
  }
}

/** What the strip names: the pod or workload of a log, the machine and service of a Talos log. */
@Composable
private fun dockSubject(key: NavKey): String =
  when (key) {
    is LogsKey -> key.name
    is TalosLogKey -> "${key.machine} · ${key.service ?: stringResource(R.string.machine_dmesg_title)}"
    is VeleroFileKey -> key.file.owner
    else -> ""
  }

/** The navigation bar at the foot of the window. */
private val NAV_BOTTOM: WindowInsets
  @Composable get() = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)

private fun anchorName(anchor: ListAnchor): Int =
  when (anchor) {
    ListAnchor.FOLDED -> R.string.pane_folded
    ListAnchor.COMPACT -> R.string.pane_compact
    ListAnchor.FULL -> R.string.pane_full
    ListAnchor.HALF -> R.string.pane_half
  }

/** The right pane while its list has not read what to show: the shape of a page, header, headline and rows. */
@Composable
private fun RestSkeleton() {
  val bar = MaterialTheme.colorScheme.surfaceContainerHigh
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp)) {
    Box(Modifier.size(220.dp, 24.dp).background(bar, Corners.inset))
    Spacer(Modifier.height(8.dp))
    Box(Modifier.size(120.dp, 12.dp).background(bar, Corners.inset))
    Spacer(Modifier.height(32.dp))
    Box(Modifier.size(160.dp, 20.dp).background(bar, Corners.inset))
    repeat(4) {
      Spacer(Modifier.height(16.dp))
      Box(Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.surfaceContainer, Corners.card))
    }
  }
}
