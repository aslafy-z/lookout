package casa.nerds.lookout.ui.components

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Why a write could not go ahead before reaching the cluster. */
class UnlockException(message: String) : Exception(message)

/**
 * Asks for a fingerprint or the screen lock before a write. A phone without a screen lock
 * cannot write at all: anyone holding it would otherwise hold the cluster.
 */
suspend fun requireUnlock(context: Context, title: String, subtitle: String) {
  val activity = context.findActivity() ?: throw UnlockException("No activity to show the prompt")
  val allowed = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
  if (BiometricManager.from(activity).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
    throw UnlockException("Set a screen lock on this phone to make changes from Lookout")
  }
  val ok =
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
      prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle(subtitle).setAllowedAuthenticators(allowed).build())
      cont.invokeOnCancellation { prompt.cancelAuthentication() }
    }
  if (!ok) throw UnlockException("Not confirmed; nothing was changed")
}

private fun Context.findActivity(): FragmentActivity? {
  var c: Context? = this
  while (c is ContextWrapper) {
    if (c is FragmentActivity) return c
    c = c.baseContext
  }
  return null
}
