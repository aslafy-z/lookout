package casa.nerds.lookout

import android.graphics.Color
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import casa.nerds.lookout.ui.theme.LookoutTheme

/** A FragmentActivity because the fingerprint and screen-lock prompt needs one. */
class MainActivity : FragmentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // The app is dark whatever the system theme, so system bar icons stay light.
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    setContent { LookoutTheme { LookoutApp() } }
  }

  override fun onStart() {
    super.onStart()
    (application as LookoutApplication).lock.onReturn()
  }

  override fun onStop() {
    super.onStop()
    (application as LookoutApplication).lock.onLeave()
  }
}
