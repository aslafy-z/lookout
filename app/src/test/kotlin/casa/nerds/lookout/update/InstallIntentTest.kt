package casa.nerds.lookout.update

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallIntentTest {
  @Test
  fun theNotificationTapAsksForTheInstall() {
    assertTrue(Updater.asksInstall(Updater.ACTION_INSTALL, Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
  }

  @Test
  fun theSameIntentReplayedFromRecentsDoesNot() {
    assertFalse(Updater.asksInstall(Updater.ACTION_INSTALL, Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
  }

  @Test
  fun anyOtherIntentDoesNot() {
    assertFalse(Updater.asksInstall(Intent.ACTION_MAIN, 0))
    assertFalse(Updater.asksInstall(null, 0))
  }
}
