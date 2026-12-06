package casa.nerds.lookout

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Takes a `lookout://` link from a notification or another app and hands it to the app's one
 * [MainActivity], brought to the front in its own task, which opens the page once it is unlocked.
 */
class LinkActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    startActivity(Intent(Intent.ACTION_VIEW, intent.data, this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    finish()
  }
}
