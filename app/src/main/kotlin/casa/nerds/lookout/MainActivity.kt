package casa.nerds.lookout

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.update.Updater

/** A FragmentActivity because the fingerprint and screen-lock prompt needs one. */
class MainActivity : FragmentActivity() {
  private val app
    get() = application as LookoutApplication

  private val allowInstalls =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (packageManager.canRequestPackageInstalls()) app.updater.install() }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // The app is dark whatever the system theme, so system bar icons stay light.
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    setContent { LookoutTheme(dark = true) { LookoutApp() } }
    if (savedInstanceState == null) open(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    open(intent)
  }

  private fun open(intent: Intent) {
    if (intent.action == Updater.ACTION_INSTALL) installUpdate()
  }

  /**
   * Installs the downloaded update. Android only lets an app install packages once its owner
   * allowed it in the system settings, so the first time this opens that page and goes on from
   * there when the owner comes back having allowed it.
   */
  fun installUpdate() {
    if (packageManager.canRequestPackageInstalls()) return app.updater.install()
    app.lock.ownTrip()
    allowInstalls.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
  }

  override fun onStart() {
    super.onStart()
    app.lock.onReturn()
  }

  override fun onStop() {
    super.onStop()
    app.lock.onLeave()
  }
}
