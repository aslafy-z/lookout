package casa.nerds.lookout

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import casa.nerds.lookout.forward.PortForwardService
import casa.nerds.lookout.navigation.Shortcut
import casa.nerds.lookout.navigation.Shortcuts
import casa.nerds.lookout.ui.forward.ForwardsList
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.update.Updater
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** A FragmentActivity because the fingerprint and screen-lock prompt needs one. */
class MainActivity : FragmentActivity() {
  private val app
    get() = application as LookoutApplication

  private val unknownAppsPage =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (!app.updater.refuseIfBlocked(asked = true)) app.updater.install() }

  private val shortcuts = Shortcuts()

  /** The notification's Install action opened this activity, which acts on it once started. */
  private var installTapped = false

  /** Whether the app is drawn dark, which the system bar icons have to read on. */
  private var darkBars = true

  // enableEdgeToEdge keeps the styles of its first call and applies them again on every
  // configuration change, so this one style asks for the theme each time.
  private val barStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkBars }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    app.screenShown.value = true
    val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    styleSystemBars(app.theme.mode.value.isDark(systemDark))
    setContent {
      val mode by app.theme.mode.collectAsStateWithLifecycle()
      val dark = mode.isDark(isSystemInDarkTheme())
      LookoutTheme(dark) {
        val background = MaterialTheme.colorScheme.background.toArgb()
        // The activity handles uiMode changes itself, so a theme switch restyles the window in
        // place. A new configuration is a key too: enableEdgeToEdge styles the bars again on one.
        DisposableEffect(dark, LocalConfiguration.current) {
          styleSystemBars(dark)
          window.setBackgroundDrawable(ColorDrawable(background))
          paintCover(background)
          onDispose {}
        }
        LookoutApp(shortcuts)
      }
    }
    if (savedInstanceState == null) open(intent)
    // With the lock on, the system keeps no picture of the last screen: it would show it in
    // Recents and for a moment on return, before the lock is drawn. Android takes that picture
    // when the app leaves and never again while it is away, so one taken for a short absence
    // would still be shown after a long one: there is none for any delay. There is none either
    // of a page that shows credentials, which a screenshot allowed by the owner leaves open.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) lifecycleScope.launch { combine(app.lock.enabled, app.screenshots.secret) { lock, secret -> !lock && secret.isEmpty() }.distinctUntilChanged().collect(::setRecentsScreenshotEnabled) }
  }

  /**
   * In place of the picture it does not keep, the system fills Recents and the window it shows
   * on return, until the app has drawn, with the colors of the task description. They are the
   * app's own background, bars included, so the screen comes back onto its page and not from
   * under a cover of another color.
   */
  private fun paintCover(background: Int) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    setTaskDescription(ActivityManager.TaskDescription.Builder().setBackgroundColor(background).setStatusBarColor(background).setNavigationBarColor(background).build())
  }

  /** Edge to edge behind clear bars, with bar icons that read on the app's theme. */
  private fun styleSystemBars(dark: Boolean) {
    darkBars = dark
    enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
    // An auto style turns the scrim of the three-button bar on.
    window.isNavigationBarContrastEnforced = false
  }

  /** A key held with Ctrl that no field and no terminal took. */
  override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean =
    (event.hasModifiers(KeyEvent.META_CTRL_ON) && Shortcut.of(keyCode)?.let(shortcuts::press) == true) || super.onKeyShortcut(keyCode, event)

  /**
   * Escape goes back, which Android leaves to the app, but never out of it. A Chromebook and some
   * keyboards have a key that reads the page again, F5 elsewhere.
   */
  override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    if (event.hasNoModifiers() && event.repeatCount == 0) {
      if (keyCode == KeyEvent.KEYCODE_ESCAPE && onBackPressedDispatcher.hasEnabledCallbacks()) {
        onBackPressedDispatcher.onBackPressed()
        return true
      }
      if ((keyCode == KeyEvent.KEYCODE_F5 || keyCode == KeyEvent.KEYCODE_REFRESH) && shortcuts.press(Shortcut.REFRESH)) return true
    }
    return super.onKeyDown(keyCode, event)
  }

  /** The list Android shows of what the keys do. */
  override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
    super.onProvideKeyboardShortcuts(data, menu, deviceId)
    data += KeyboardShortcutGroup(getString(R.string.app_name), Shortcut.entries.map { KeyboardShortcutInfo(getString(it.label), it.key, KeyEvent.META_CTRL_ON) })
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    open(intent)
  }

  private fun open(intent: Intent) {
    if (Updater.asksInstall(intent.action, intent.flags)) {
      if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) installOnOpen(tapped = true) else installTapped = true
    }
    if (intent.action == PortForwardService.ACTION_LIST) ForwardsList.open.value = true
    if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(app.links::send)
    // Screenshots (`mise run shots`) hold the demo's clock still, and show a quiet Now. Any app
    // may send these extras: they change what the read-only demo cluster answers, which a real
    // cluster never reads.
    intent.getStringExtra(DEMO_NOW)?.let { app.demoNow = runCatching { java.time.Instant.parse(it) }.getOrNull() }
    if (intent.hasExtra(DEMO_QUIET)) app.demoQuiet = intent.getBooleanExtra(DEMO_QUIET, false)
    if (intent.hasExtra(DEMO_BUSY)) app.demoBusy = intent.getBooleanExtra(DEMO_BUSY, false)
    // The day a journey of the README is filmed on, from its start: `rollback` or `revert`; any other word ends it.
    if (intent.hasExtra(DEMO_STORY)) app.demoStory = casa.nerds.lookout.demo.DemoStory.of(intent.getStringExtra(DEMO_STORY))
    // The day the demo's Kubernetes API is down, from its start; false ends it.
    if (intent.hasExtra(DEMO_DOWN)) app.demoDown = if (intent.getBooleanExtra(DEMO_DOWN, false)) casa.nerds.lookout.demo.DemoDown() else null
    // A large demo cluster, to look at Machines and to measure it: so many made-up nodes after the demo's own, and no more than [DEMO_MACHINES_MOST].
    intent.getIntExtra(DEMO_MACHINES, -1).takeIf { it >= 0 }?.let { app.demoMachines = it.coerceAtMost(DEMO_MACHINES_MOST) }
  }

  /**
   * Installs the downloaded update. Android only lets an app install packages once its owner
   * allowed it in the system settings, so the first time this opens that page and goes on from
   * there when the owner comes back having allowed it. Only while Lookout is on screen: a session
   * committed from the background brings Android's prompt, or Play Protect's, over another app, so
   * the release then waits for a tap.
   */
  fun installUpdate() {
    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return app.updater.leaveToTap()
    // A restriction also turns the switch gray: the page would only show it locked.
    if (app.updater.refuseIfBlocked(asked = false)) return
    if (packageManager.canRequestPackageInstalls()) return app.updater.install()
    allowInstalls()
  }

  /** Opens Android's "Install unknown apps" page for Lookout; the install starts on return when it was turned on. */
  fun allowInstalls() {
    app.lock.ownTrip()
    try {
      unknownAppsPage.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
    } catch (e: ActivityNotFoundException) {
      // A build without the page: the trip announced never happens, and the notice says installs are off.
      app.lock.tripOver(confirmed = false)
      app.updater.refuseIfBlocked(asked = true)
    }
  }

  override fun onStart() {
    // Before the screens collect again, so the first frame back is already the lock.
    app.lock.onReturn()
    super.onStart()
    app.shell.onReturn()
    installOnOpen(tapped = installTapped)
    installTapped = false
  }

  /** Starts the install of the downloaded release when this open calls for it ([Updater.installOnOpen]). */
  private fun installOnOpen(tapped: Boolean) {
    lifecycleScope.launch {
      // onStart runs before the lifecycle reaches STARTED, which installUpdate needs.
      lifecycle.withStarted {}
      if (app.updater.installOnOpen(tapped)) installUpdate()
    }
  }

  override fun onResume() {
    super.onResume()
    app.lock.onUncovered()
  }

  override fun onPause() {
    super.onPause()
    app.lock.onCovered()
  }

  override fun onStop() {
    super.onStop()
    app.lock.onLeave()
    app.shell.onLeave()
  }

  private companion object {
    /** The instant the demo cluster moves its times to, as `2026-12-07T11:40:00Z`. */
    const val DEMO_NOW = "demo_now"

    /** Whether the demo cluster is the one of `DemoQuiet`, where nothing needs a person. */
    const val DEMO_QUIET = "demo_quiet"

    /** Whether the demo's Argo CD app `monitoring` is the busy one of `DemoBusy`. */
    const val DEMO_BUSY = "demo_busy"

    /** The story the demo cluster is on the day of (`DemoStory`), by the name of its road. */
    const val DEMO_STORY = "demo_story"

    /** Whether the demo cluster is on the day its Kubernetes API is down (`DemoDown`). */
    const val DEMO_DOWN = "demo_down"

    /** How many made-up nodes the demo cluster lists after its six machines. */
    const val DEMO_MACHINES = "demo_machines"

    /** The most of them: any app may send the extra, and each is a node to list and to draw. */
    const val DEMO_MACHINES_MOST = 2000
  }
}
