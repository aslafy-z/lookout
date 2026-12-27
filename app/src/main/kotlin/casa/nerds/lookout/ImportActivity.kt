package casa.nerds.lookout

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import casa.nerds.lookout.intake.HandedOver
import casa.nerds.lookout.intake.Incoming
import kotlin.concurrent.thread

/**
 * Takes what another app shares with Lookout or opens with it: text, or a file read here, while
 * the grant of the other app holds. It goes to memory only and waits for the app's one
 * [MainActivity], brought to the front, to show it once unlocked. Nothing is stored from here.
 */
class ImportActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    take(intent)
  }

  /** Another share while this one is still being read: it is read too, and the last one read waits. */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    take(intent)
  }

  private fun take(intent: Intent) {
    val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
    when (val handed = HandedOver.of(intent.action, intent.getCharSequenceExtra(Intent.EXTRA_TEXT), stream?.toString(), intent.dataString)) {
      // A text may be long and a provider slow (a drive in the cloud): both are read off the main thread.
      is HandedOver.Text -> read { Incoming.ofBytes(handed.text.toByteArray()) }
      is HandedOver.File -> read { Incoming.ofStream { contentResolver.openInputStream(Uri.parse(handed.uri)) } }
      HandedOver.Nothing -> deliver(Incoming.ofBytes(null))
    }
  }

  private fun read(what: () -> Incoming) {
    thread { what().let { runOnUiThread { deliver(it) } } }
  }

  private fun deliver(incoming: Incoming) {
    (application as LookoutApplication).intake.pending.value = incoming
    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    finish()
  }
}
