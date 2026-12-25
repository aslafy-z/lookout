package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.Unlocked
import casa.nerds.lookout.store.StoredCluster
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Why a write could not go ahead before reaching the cluster. */
class UnlockException(txt: Txt) : TxtException(txt)

private const val ALLOWED = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

/** Whether the phone can confirm its owner: a fingerprint, face or at least a screen lock. */
fun canUnlock(context: Context): Boolean = BiometricManager.from(context).canAuthenticate(ALLOWED) == BiometricManager.BIOMETRIC_SUCCESS

/** Shows the system prompt (fingerprint, face or screen lock); true when the owner confirmed. */
suspend fun authenticate(context: Context, title: String, subtitle: String?): Boolean {
  val activity = context.findActivity() ?: return false
  // The screen-lock prompt can be another screen: coming back from it must not lock the app.
  val lock = (activity.application as? LookoutApplication)?.lock
  lock?.ownTrip()
  var confirmed = false
  try {
    confirmed = showPrompt(activity, title, subtitle)
  } finally {
    lock?.tripOver(confirmed)
  }
  return confirmed
}

private suspend fun showPrompt(activity: FragmentActivity, title: String, subtitle: String?): Boolean =
  suspendCancellableCoroutine { cont ->
    val prompt =
      BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
          override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            if (cont.isActive) cont.resume(true)
          }

          override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            if (cont.isActive) cont.resume(false)
          }
        },
      )
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title).apply { subtitle?.let(::setSubtitle) }.setAllowedAuthenticators(ALLOWED).build())
    cont.invokeOnCancellation { prompt.cancelAuthentication() }
  }

/**
 * Asks for a fingerprint or the screen lock before a write, and gives the proof every change,
 * shell window and forward is opened with. A phone without a screen lock cannot write at all:
 * anyone holding it would otherwise hold the cluster. The prompt's title is [cluster], the one
 * acted on ("On homelab"), the last thing read before it leaves; [title], what is
 * done and to what, [target], where when the title does not say, and who the cluster acts as are its subtitle.
 */
suspend fun requireUnlock(context: Context, title: String, target: String, cluster: StoredCluster?): Unlocked {
  if (!canUnlock(context)) throw UnlockException(txt(R.string.unlock_no_screen_lock))
  val on = unlockTitle(context, cluster)
  val actAs = cluster?.let { c -> (context.applicationContext as? LookoutApplication)?.clusters?.actAsOf(c) }?.let { actAsLabel(context, it) }
  val confirmed = if (on == null) authenticate(context, title, target) else authenticate(context, on, unlockSubtitle(title, target, actAs))
  if (!confirmed) throw UnlockException(txt(R.string.unlock_not_confirmed))
  return Unlocked(Unlocked.now())
}

/** "On homelab"; null with no cluster. */
private fun unlockTitle(context: Context, cluster: StoredCluster?): String? {
  val clusters = (context.applicationContext as? LookoutApplication)?.clusters ?: return null
  cluster ?: return null
  val name = clusters.nameOf(cluster)
  return context.getString(R.string.unlock_on, name)
}

/** What is done, what to, and as whom when the cluster acts as another user: "Restart web · shop · as alice". */
internal fun unlockSubtitle(title: String, target: String, actAs: String? = null): String = listOfNotNull(title, target, actAs).filter { it.isNotEmpty() }.joinToString(" · ")

private fun Context.findActivity(): FragmentActivity? {
  var c: Context? = this
  while (c is ContextWrapper) {
    if (c is FragmentActivity) return c
    c = c.baseContext
  }
  return null
}
