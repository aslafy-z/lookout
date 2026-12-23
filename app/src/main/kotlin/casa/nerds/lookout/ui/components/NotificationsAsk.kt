package casa.nerds.lookout.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.Channel

/**
 * Asks to show notifications where Android wants them allowed, and waits for the answer: a
 * notification is how what runs out of the app is seen and stopped. Refused, it runs all the
 * same. To be called before an unlock: the proof is good for a minute, and a person may take
 * longer to answer.
 */
@Composable
fun rememberNotificationsAsk(): suspend () -> Unit {
  val context = LocalContext.current
  val answers = remember { Channel<Boolean>(Channel.CONFLATED) }
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { val _ = answers.trySend(it) }
  return remember(launcher) {
    suspend {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        val _ = answers.receive()
      }
    }
  }
}
