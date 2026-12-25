package casa.nerds.lookout.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import casa.nerds.lookout.LookoutApplication

/** The intent that opens [url] in a Custom Tab of the phone's browser: the extra asks for one, and a browser without them opens the page as any other. */
fun browserIntent(url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(Bundle().apply { putBinder(EXTRA_CUSTOM_TAB_SESSION, null) })

/**
 * Opens [url] in a Custom Tab of the phone's browser, so the page opens in the app's own task
 * and closing it comes back here. False when no browser takes it.
 */
fun openBrowser(context: Context, url: String): Boolean {
  val lock = (context.applicationContext as LookoutApplication).lock
  return try {
    // A trip of the app's own: coming back from the browser must not lock the app.
    lock.ownTrip()
    context.startActivity(browserIntent(url))
    true
  } catch (e: ActivityNotFoundException) {
    // Nothing was left for: the next absence is one of the person's.
    lock.tripOver(confirmed = false)
    false
  }
}

private const val EXTRA_CUSTOM_TAB_SESSION = "android.support.customtabs.extra.SESSION"
