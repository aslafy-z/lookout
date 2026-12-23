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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.PageSkeleton
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
  /** Takes the screen off the top of the back stack, if it is still there. */
  private val popIfTop: (NavKey) -> Unit,
  private val rest: @Composable (NavKey) -> Unit,
) : SceneStrategy<NavKey> {
  override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
    if (!screen.twoPanes) return null
    val slots = entries.map { Slot(it.metadata[PANE] as? Pane ?: Pane.DETAIL, docks(keyOf(it)), it.contentKey) }
    val panes = largePanes(slots, { it.pane }, { it.docks }, screen.wide) ?: return null
    if (panes.dock != null && dockExpanded) return null
    // The row the list marks is the page it opened, whatever that page opened over itself since.
    val opened = entries.getOrNull(panes.list + 1)?.takeIf { panes.detail != null }
    // Back that leaves the list where it is plays in the right pane or the dock, not across the page.
    val pop = panePop(slots, { it.pane }, { it.docks }, screen.wide)
    val backTo = (pop as? PanePop.Detail)?.under?.let(entries::get)
    return LargeScene(entries[panes.list], panes.detail?.let(entries::get), panes.dock?.let(entries::get), opened?.let(::keyOf), entries.dropLast(1), screen, state, dock, rest, pop, backTo, keyOf(entries.last()), popIfTop, onBack)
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
 * it changes in place, a log that changes pane with the window too, and the page turns only when
 * another list takes the left pane.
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
  /** What Back changes when it leaves the list: the right pane, then showing [backTo], or the dock. */
  val pop: PanePop?,
  val backTo: NavEntry<NavKey>?,
  /** The top of the back stack: what Back leaves. */
  val top: NavKey,
  val popIfTop: (NavKey) -> Unit,
  val onBack: () -> Unit,
) : Scene<NavKey> {
  // The same scene however the window is turned or resized: a list that moved to another scene with a field in focus closes the app, as Compose updates the field while it is detached.
  override val key: Any = LargeScene::class to list.contentKey
  override val entries: List<NavEntry<NavKey>> = listOfNotNull(list, detail, dock)

  /** This state of the back stack, for the gesture to tell when the screen it leaves is gone. */
  private val place: Any
    get() = top to previousEntries.size

  override val content: @Composable () -> Unit = {
    val back = rememberPaneBack(enabled = pop != null, top = top, place = place, pop = popIfTop, back = onBack)
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val area = maxHeight
      // In a book posture the dock keeps to the right half: a line of log does not bend around the fold.
      val underDetail = screen.foldHalfOpened
      Column(Modifier.fillMaxSize()) {
        // Over a dock the panes end above it: their action bars leave no room for the navigation bar, which the dock takes.
        Panes(Modifier.weight(1f).then(if (dock != null && !underDetail) Modifier.consumeWindowInsets(NAV_BOTTOM) else Modifier), docked = dock != null && underDetail, back = back) {
          if (dock != null && underDetail) Docked(dock, area, pastFold = true, back = back)
        }
        if (dock != null && !underDetail) Docked(dock, area, pastFold = false, back = back)
      }
    }
  }

  /** The two panes, the divider between them and its handle; [under] goes at the foot of the right one, a dock when [docked]. */
  @Composable
  private fun Panes(modifier: Modifier, docked: Boolean, back: PaneBack, under: @Composable () -> Unit) {
    val density = LocalDensity.current
    val listKey = LargeScreenSceneStrategy.keyOf(list)
    val slot = PaneState.restSlot(listKey, state.tab)
    val resting = state.resting(slot).takeIf { detail == null }
    // What the person did to the list beside a page at rest holds for any page the list shows there.
    val page = (detail?.let(LargeScreenSceneStrategy::keyOf)?.toString() ?: resting?.let { "rest:$slot" } ?: listKey.toString())
    val wantsWidth = detail?.let { wantsWidth(LargeScreenSceneStrategy.keyOf(it)) } == true
    val anchor = state.anchorFor(screen, page, wantsWidth)
    val target = with(density) { screen.anchors.getValue(anchor).toPx() }
    val shownAnchor = remember { mutableStateOf<ListAnchor?>(null) }
    LaunchedEffect(target, anchor) {
      // A new anchor slides there; the same anchor in a window that changed (a fold read after the first frame, a resize) is there at once.
      val slide = state.listWidth.value >= 0f && shownAnchor.value.let { it != null && it != anchor }
      shownAnchor.value = anchor
      state.anchor = anchor
      if (slide) state.listWidth.animateTo(target, spring(stiffness = SLIDE_STIFFNESS)) else state.listWidth.snapTo(target)
    }
    // The width as drawn is read where the panes are laid out, not composed: a drag or a slide moves them without composing them again.
    val drawn = { if (state.listWidth.value < 0f) target else state.listWidth.value }
    val compactBelow = with(density) { LargeScreen.COMPACT_BELOW.toPx() }
    val compact by remember(drawn, compactBelow) { derivedStateOf { drawn() < compactBelow } }
    val leastPx = with(density) { LargeScreen.COMPACT_WIDTH.roundToPx() }
    // A screen reader reads the list, then the handle, then the page beside it.
    BoxWithConstraints(modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
      // Where each pane lies across the window, once the list has settled: a sheet opens over the pane that asked.
      val rail = if (screen.nav == NavPlace.RAIL) LargeScreen.RAIL_WIDTH else 0.dp
      val parts = rail + screen.anchors.getValue(anchor)
      val listPane = LocalPane.current.copy(beside = true, compact = compact, selected = (opened ?: resting)?.let { listOfNotNull(it.toString(), subjectOf(it)?.toString()) }.orEmpty(), span = rail to parts, overDock = dock != null && !docked && !state.dockStrip)
      val detailPane = LocalPane.current.copy(span = parts to rail + maxWidth)
      Row(Modifier.fillMaxSize()) {
        Box(
          Modifier.fillMaxHeight().clipToBounds().semantics {
            isTraversalGroup = true
            traversalIndex = 0f
          }.layout { measurable, constraints ->
            val width = drawn().roundToInt().coerceAtLeast(0)
            // Under its compact width the list slides out from under the divider instead of being squeezed.
            val list = measurable.measure(Constraints.fixed(maxOf(width, leastPx), constraints.maxHeight))
            layout(width, constraints.maxHeight) { list.placeRelative(0, 0) }
          },
        ) {
          Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(
              LocalPane provides listPane,
              LocalRestOffers provides remember(listKey) { state.offers(PaneState.restSlot(listKey, state.tab)) },
            ) {
              list.Content()
            }
          }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // Past a hinge that hides a band of the screen, the page starts where the screen shows again,
        // and after the handle where it stands in the page's pane: no tab or card lies under it.
        Column(
          Modifier.weight(1f).fillMaxHeight().padding(start = handleGutter(screen, anchor)).semantics {
            isTraversalGroup = true
            traversalIndex = 2f
          }
        ) {
          Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().then(if (docked) Modifier.consumeWindowInsets(NAV_BOTTOM) else Modifier)) {
            // While Back previews, the page it goes to lies under the one it leaves.
            val previewing = pop is PanePop.Detail && back.active(place)
            val shown = listOfNotNull(if (previewing) RightPage.of(backTo, state.resting(slot)) else null, RightPage.of(detail, resting))
            shown.forEach { page ->
              key(page.key) {
                val leaving = previewing && page === shown.last()
                BackLayer(look = { size -> if (previewing) back.look(this, size, leaving) else null }) {
                  when {
                    page.entry != null -> CompositionLocalProvider(LocalPane provides detailPane) { page.entry.Content() }
                    page.rest != null -> CompositionLocalProvider(LocalPane provides detailPane.copy(atRest = true)) { rest(page.rest) }
                    else -> RestSkeleton()
                  }
                }
              }
            }
          }
          under()
        }
      }
      // With one width to rest at (a book) the divider has nothing to move to.
      if (screen.anchors.size > 1) ListHandle(page, wantsWidth, anchor)
    }
  }

  /**
   * The handle on the divider: a drag moves the list to another anchor, a tap narrows or widens
   * it. The divider itself drags too, through a band along it; the handle is the target to tap.
   */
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
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dragged = Modifier.draggable(drag, Orientation.Horizontal, reverseDirection = rtl, onDragStopped = { velocity -> settle(screen.anchorNear(with(density) { state.listWidth.value.toDp() }, with(density) { velocity.toDp() })) })
    val widerLabel = stringResource(R.string.pane_wider)
    val narrowerLabel = stringResource(R.string.pane_narrower)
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
    // Centred on the divider; on a fold it sits past it and past a hinge, in the gutter the page leaves it: nothing to grab lies on the crease.
    val shift = if (screen.foldAt != null && anchor == ListAnchor.FULL) HANDLE_WIDTH / 2 + screen.foldGap else 0.dp
    // Before the width is first set, the handle stands where the list is drawn: at its anchor.
    val rest = with(density) { screen.anchors.getValue(anchor).toPx() }
    val along: Density.(Dp) -> IntOffset = { half -> IntOffset(((state.listWidth.value.takeIf { it >= 0f } ?: rest) + (shift - half).toPx()).toInt().coerceAtLeast(0), 0) }
    Box(Modifier.align(Alignment.CenterStart).offset { along(DIVIDER_BAND / 2) }.width(DIVIDER_BAND).fillMaxHeight().then(dragged))
    val wider = screen.anchorBeside(anchor, wider = true).takeIf { it != anchor }
    val narrower = screen.anchorBeside(anchor, wider = false).takeIf { it != anchor }
    Box(
      Modifier.align(Alignment.CenterStart)
        .offset { along(HANDLE_WIDTH / 2) }
        .size(HANDLE_WIDTH, HANDLE_HEIGHT)
        .then(dragged)
        .clickable(onClickLabel = tapLabel) { settle(tapTo) }
        .semantics {
          contentDescription = label
          stateDescription = at
          role = Role.Button
          traversalIndex = 1f
          // Said with the handle's own name, so a screen reader offers the tap on the node it reads.
          onClick(tapLabel) {
            settle(tapTo)
            true
          }
          // Only the moves the list can make from where it is.
          customActions =
            listOfNotNull(
              wider?.let {
                CustomAccessibilityAction(widerLabel) {
                  settle(it)
                  true
                }
              },
              narrower?.let {
                CustomAccessibilityAction(narrowerLabel) {
                  settle(it)
                  true
                }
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
  private fun Docked(dock: NavEntry<NavKey>, area: Dp, pastFold: Boolean, back: PaneBack) {
    val key = LargeScreenSceneStrategy.keyOf(dock)
    val density = LocalDensity.current
    // Back closing the dock previews it as a sheet: narrower and lower toward the window's foot, then it lowers away.
    val closing = pop == PanePop.Dock && back.active(place)
    Column(
      Modifier.fillMaxWidth()
        .clipToBounds()
        .layout { measurable, constraints ->
          val placeable = measurable.measure(constraints)
          val kept = if (closing) back.dockKept() else 1f
          layout(placeable.width, (placeable.height * kept).roundToInt()) { placeable.placeRelative(0, 0) }
        }
        .graphicsLayer {
          val scales = if (closing) back.sheet(this, size) else null
          scaleX = scales?.first ?: 1f
          scaleY = scales?.second ?: 1f
          transformOrigin = TransformOrigin(0.5f, 1f)
        }
    ) {
      DockBody(dock, key, area, pastFold, density)
    }
  }

  @OptIn(ExperimentalLayoutApi::class)
  @Composable
  private fun DockBody(dock: NavEntry<NavKey>, key: NavKey, area: Dp, pastFold: Boolean, density: Density) {
    Hairline()
    // With the keyboard up the dock is its strip: the keyboard has its place, and the page being typed in keeps the rest.
    var typedIn by remember { mutableStateOf(false) }
    if (state.dockStrip || WindowInsets.isImeVisible && !typedIn) {
      DockStrip(key)
      return
    }
    val toFold = dockToFold(area, screen.dockFold, screen.dockFoldGap)
    val fraction = state.dockFraction ?: dockFraction(area)
    val height = dockHeight(area, fraction, toFold)
    var dragged by remember { mutableStateOf<Dp?>(null) }
    val drag = rememberDraggableState { delta -> dragged = dockDragged(dragged ?: height, with(density) { delta.toDp() }, area) }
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
    // The dock keeps its last line and Follow above the navigation bar the panes left it, and starts past a hinge on its fold.
    val hinge = if (toFold != null) screen.dockFoldGap else 0.dp
    Box(Modifier.fillMaxWidth().height(height).background(MaterialTheme.colorScheme.background).windowInsetsPadding(NAV_BOTTOM).padding(top = hinge)) {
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
    val HANDLE_HEIGHT = 96.dp

    /** The band along the divider that drags it. */
    val DIVIDER_BAND = 16.dp
    /** The grip of the dock, at the top of its header row. */
    val DOCK_GRIP_HEIGHT = 8.dp

    /** How far under its least height the dock is pulled before it becomes the strip. */
    val STRIP_PULL = 40.dp
    const val DOCK_STEP = 0.1f
    const val SLIDE_STIFFNESS = 500f
  }
}

/** The handle: a target of 48 dp across the divider. */
internal val HANDLE_WIDTH = 48.dp

/**
 * How far the page beside the list starts from the divider: past a hinge's gap and the handle
 * where the handle is not centred on the divider (past a fold, or at the edge of a folded list),
 * so the handle covers no tab or card of the page.
 */
internal fun handleGutter(screen: LargeScreen, anchor: ListAnchor): Dp =
  when {
    anchor == ListAnchor.FULL && screen.foldAt != null -> screen.foldGap + if (screen.anchors.size > 1) HANDLE_WIDTH else 0.dp
    anchor == ListAnchor.FOLDED -> HANDLE_WIDTH
    else -> 0.dp
  }

/** What the strip names: the pod or workload of a log, the machine and service of a Talos log. */
@Composable
private fun dockSubject(key: NavKey): String =
  when (key) {
    is LogsKey -> key.name
    is TalosLogKey -> "${key.machine} · ${key.service ?: stringResource(R.string.machine_dmesg_title)}"
    is IntegrationScreen -> key.dock.orEmpty()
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

/** What the right pane shows: a screen of the back stack, else the list's page at rest, else the shape of a page. */
private class RightPage(val entry: NavEntry<NavKey>?, val rest: NavKey?) {
  val key: Any = entry?.contentKey ?: rest?.let { "rest:$it" } ?: "skeleton"

  companion object {
    fun of(entry: NavEntry<NavKey>?, rest: NavKey?) = RightPage(entry, if (entry == null) rest else null)
  }
}

/** The right pane while its list has not read what to show: the shape of a page. */
@Composable
private fun RestSkeleton() = PageSkeleton()
