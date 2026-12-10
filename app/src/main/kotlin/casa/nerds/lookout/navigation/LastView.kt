package casa.nerds.lookout.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

/** The view on screen: the cluster in use, the tab, the back stack (the tabs first) and what was done to the panes. */
data class ShownView(val cluster: String?, val tab: TopLevel, val stack: List<NavKey>, val panes: PanesShown = PanesShown())

/** What [PaneState] keeps across a restart, as its saver does. */
@Serializable
data class PanesShown(val heldPage: String? = null, val heldAnchor: String? = null, val dockFraction: Float? = null, val dockStrip: Boolean = false, val dockExpanded: Boolean = false, val dockLog: String? = null) {
  fun state(): PaneState {
    val anchor = heldAnchor?.let { name -> ListAnchor.entries.firstOrNull { it.name == name } }
    return PaneState(if (heldPage != null && anchor != null) heldPage to anchor else null, dockFraction, dockStrip, dockExpanded, dockLog)
  }

  companion object {
    fun of(panes: PaneState) = PanesShown(panes.held?.first, panes.held?.second?.name, panes.dockFraction, panes.dockStrip, panes.dockExpanded, panes.dockLog)
  }
}

/**
 * The view on screen, kept in a file of the app's own that no backup takes, so the first screen
 * after an update is the one the person left. Android ends the process to replace the app, and
 * the saved state of its activity goes with it: without this the new build opens on the tabs.
 * Only after an update ([installedAt] differs from the build that wrote the file), and only when
 * the view is at most [MAX_AGE_MS] old; any other start begins on the tabs as before.
 */
class LastView(private val file: File, installedAt: () -> Long, private val now: () -> Long, private val scope: CoroutineScope) {
  private val installedAt by lazy(installedAt)
  private val shown = MutableStateFlow<ShownView?>(null)
  private var taken = false
  // By identity: a page the person opens is another instance, even when its key is equal.
  private val reopening = Collections.newSetFromMap(IdentityHashMap<NavKey, Boolean>())

  /** Once per process: the view to open on, or null to start on the tabs. The file is gone after. */
  @Synchronized
  fun take(): ShownView? {
    if (taken) return null
    taken = true
    if (!file.exists()) return null
    val text = runCatching { file.readText() }.getOrNull()
    file.delete()
    return ViewFile.restore(text, installedAt, now())?.also { view -> reopening += view.stack.drop(1) }
  }

  /** Whether the page of [key] is one [take] reopened, asked once for each such page. */
  @Synchronized
  fun reopens(key: NavKey): Boolean = reopening.remove(key)

  /** [view] is on screen: it is written once it held still a moment ([WRITE_DELAY_MS]). */
  fun show(view: ShownView) {
    shown.value = view
  }

  /** The app leaves the screen, or a prompt covers it: the view is written now. */
  fun flush() {
    scope.launch(Dispatchers.IO) { write() }
  }

  init {
    scope.launch(Dispatchers.IO) {
      shown.collectLatest { view ->
        if (view == null) return@collectLatest
        delay(WRITE_DELAY_MS)
        write()
      }
    }
  }

  @Synchronized
  private fun write() {
    val view = shown.value ?: return
    val text = ViewFile.text(view, installedAt, now())
    if (text == null) {
      file.delete()
      return
    }
    runCatching {
      val next = File(file.parentFile, file.name + ".new")
      next.writeText(text)
      if (!next.renameTo(file)) next.delete()
    }
  }

  companion object {
    /**
     * How old a view may be and still open. An update started from Lookout reopens it within
     * seconds (Android 17), or from the heads-up notification soon after; an update installed
     * behind the person's back and noticed hours later starts on the tabs, as any start does.
     */
    const val MAX_AGE_MS = 60 * 60_000L

    const val WRITE_DELAY_MS = 1_000L

    const val FILE = "last-view.json"
  }
}

/**
 * Whether the page is one the first screen after an update reopened, not one the person opened:
 * what a page asks for as it opens (the device unlock of a locked Talos file or type) waits for a tap.
 */
val LocalReopened = compositionLocalOf { false }

/** Gives each page of the back stack [LocalReopened], decided when it is first drawn. */
fun reopenedPages(lastView: LastView) =
  NavEntryDecorator<NavKey>(
    decorate = { entry ->
      val reopened = rememberSaveable { lastView.reopens(LargeScreenSceneStrategy.keyOf(entry)) }
      CompositionLocalProvider(LocalReopened provides reopened) { entry.Content() }
    }
  )

/** Keeps [LastView] told of the view on screen, and written when the app leaves the screen. */
@Composable
fun KeepLastView(lastView: LastView, stack: List<NavKey>, panes: PaneState) {
  LaunchedEffect(lastView, stack, panes) {
    snapshotFlow { ShownView(panes.cluster, panes.tab, stack.toList(), PanesShown.of(panes)) }.collect { lastView.show(it) }
  }
  // A pause comes before the install prompt and before the app leaves: what the person sees then is what they left.
  LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { lastView.flush() }
}

/** The file of [LastView]: its text, and the view it gives back. */
object ViewFile {
  @Serializable
  private data class Saved(val savedAt: Long, val installedAt: Long, val cluster: String? = null, val tab: String = "", val stack: List<JsonElement> = emptyList(), val panes: PanesShown = PanesShown())

  /**
   * The screens a view reopens on, by the name kotlinx gives each in its file: a name written
   * in the code, which R8 does not change from one build to the next as it does class names.
   */
  private val keys by lazy {
    SerializersModule {
    polymorphic(NavKey::class) {
      subclass(Tabs::class)
      subclass(SettingsKey::class)
      subclass(LicensesKey::class)
      subclass(ClusterKey::class)
      subclass(TalosKey::class)
      subclass(ObjectKey::class)
      subclass(LogsKey::class)
      subclass(SearchKey::class)
      subclass(AlertsKey::class)
      subclass(AlertKey::class)
      subclass(AlertLinkKey::class)
      subclass(SilencesKey::class)
      subclass(SilenceKey::class)
      subclass(ArgoAppsKey::class)
      subclass(HelmReleasesKey::class)
      subclass(CephKey::class)
      subclass(MachineKey::class)
      subclass(TalosFilesKey::class)
      subclass(TalosLogKey::class)
      subclass(EtcdKey::class)
      subclass(TalosTypesKey::class)
      subclass(TalosResourcesKey::class)
      subclass(TalosResourceKey::class)
      subclass(TalosFleetTypesKey::class)
      subclass(TalosFleetKey::class)
    }
    }
  }

  private val json by lazy {
    Json {
      serializersModule = keys
      ignoreUnknownKeys = true
      // Some keys have a property named `type`, the default discriminator.
      classDiscriminator = "screen"
    }
  }

  private val key = PolymorphicSerializer(NavKey::class)

  /**
   * Whether the view may reopen on [key] without a tap. A shell is a session in a container,
   * opened after the unlock; a Velero file is a request written to the cluster; a Secret is never
   * read without a tap (as at rest beside a list), nor is a Helm release, whose page reads the
   * Secret that stores it. The view stops before the first of them.
   */
  fun restorable(key: NavKey): Boolean =
    key !is ShellKey && key !is VeleroFileKey && key !is HelmReleaseKey && !(key is ObjectKey && ((key.kind == "Secret" && key.group.isNullOrEmpty()) || integrationScreen(key) is HelmReleaseKey))

  /** The key [key] is written as: the alert list a link opened pushes its alert once read, so it reopens as the plain list. */
  private fun written(key: NavKey): NavKey = if (key is AlertLinkKey) AlertsKey else key

  /** The text that keeps [view], written at [savedAt] by the build installed at [installedAt]; null when there is no cluster to reopen. */
  fun text(view: ShownView, installedAt: Long, savedAt: Long): String? {
    if (view.cluster == null) return null
    val stack = mutableListOf<JsonElement>()
    for (next in view.stack) stack += next.takeIf(::restorable)?.let { runCatching { json.encodeToJsonElement(key, written(it)) }.getOrNull() } ?: break
    return json.encodeToString(Saved.serializer(), Saved(savedAt, installedAt, view.cluster, view.tab.name, stack, view.panes))
  }

  /**
   * The view [text] keeps, to open on now ([now]) in the build installed at [installedAt]: null
   * when this build wrote it (no update since), when it is older than [LastView.MAX_AGE_MS] or
   * from a clock set back, or when it does not read. The stack keeps its screens up to the last
   * one this build still knows as written, the tabs first.
   */
  fun restore(text: String?, installedAt: Long, now: Long): ShownView? {
    text ?: return null
    val saved = runCatching { json.decodeFromString(Saved.serializer(), text) }.getOrNull() ?: return null
    if (saved.installedAt == installedAt || now - saved.savedAt !in 0..LastView.MAX_AGE_MS) return null
    val cluster = saved.cluster ?: return null
    val stack = mutableListOf<NavKey>()
    for (element in saved.stack) {
      val next = runCatching { json.decodeFromJsonElement(key, element) }.getOrNull()?.takeIf(::restorable) ?: break
      stack += next
    }
    if (stack.firstOrNull() != Tabs) return null
    val tab = TopLevel.entries.firstOrNull { it.name == saved.tab } ?: TopLevel.NOW
    return ShownView(cluster, tab, stack, saved.panes)
  }
}
