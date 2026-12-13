package casa.nerds.lookout

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Takes `<application id>:/oidc` ([LookoutApplication.oidcReturn]), where the browser is sent once a sign-in's redirect is in.
 * It carries nothing: the code arrived on the loopback port. It only brings the app back to the
 * front, closing the browser tab opened over it.
 */
class OidcReturnActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    finish()
  }
}
