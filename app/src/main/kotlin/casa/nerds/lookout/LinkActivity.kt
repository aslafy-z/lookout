package casa.nerds.lookout

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Takes a `lookout://` link from a notification or another app and hands it to the app's one
 * [MainActivity], brought to the front in its own task, which opens the page once it is unlocked.
 * The link of a drain that ended is left out while the sheet of that drain is open: the app comes
 * back on it.
 */
class LinkActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val onSheet = intent.getStringExtra(EXTRA_DRAIN)?.let((application as LookoutApplication).drains::sheetOpen) == true
    val open = if (onSheet) Intent(this, MainActivity::class.java) else Intent(Intent.ACTION_VIEW, intent.data, this, MainActivity::class.java)
    startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    finish()
  }

  companion object {
    private const val EXTRA_DRAIN = "drain"

    /** Opens [link], the page of a node, unless the sheet of its drain [tag] is still open. */
    fun toNode(context: Context, link: String, tag: String): Intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(link), context, LinkActivity::class.java).putExtra(EXTRA_DRAIN, tag).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
}
