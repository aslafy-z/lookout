package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.update.BlockedInstall
import casa.nerds.lookout.update.InstallBlock
import casa.nerds.lookout.update.ReleaseManifest
import casa.nerds.lookout.update.UpdateError
import casa.nerds.lookout.update.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateToastModelTest {
  private val release = ReleaseManifest(140, "edge-140-abc1234", "edge", "lookout-edge-140-abc1234.apk", "0".repeat(64), 4)

  private fun of(state: UpdateState, dismissed: Long = 0, error: UpdateError? = null) = UpdateToastModel.of(state, dismissed, error)

  @Test
  fun nothingShowsWithoutANewerReleaseOrWhileChecking() {
    assertNull(of(UpdateState.Idle))
    assertNull(of(UpdateState.Checking))
  }

  @Test
  fun aReleaseFoundOrDownloadedIsOffered() {
    assertEquals(UpdateToastModel.Offer(release, null), of(UpdateState.Available(release)))
    assertEquals(UpdateToastModel.Offer(release, null), of(UpdateState.Ready(release)))
  }

  @Test
  fun theToastStaysWhileTheReleaseDownloadsAndInstalls() {
    val downloading = of(UpdateState.Downloading(release, 0.4f)) as UpdateToastModel.Downloading
    assertEquals(40, downloading.percent)
    assertEquals(UpdateToastModel.Installing(release), of(UpdateState.Installing(release)))
  }

  @Test
  fun progressStaysBetweenNothingAndAll() {
    assertEquals(100, (of(UpdateState.Downloading(release, 1.2f)) as UpdateToastModel.Downloading).percent)
    assertEquals(0, (of(UpdateState.Downloading(release, -0.1f)) as UpdateToastModel.Downloading).percent)
  }

  @Test
  fun aFailedDownloadOrInstallComesBackWithUpdateAndWhy() {
    val offline = UpdateError(UpdateError.Step.DOWNLOAD, "This device is offline: try again once it is back.")
    assertEquals(UpdateToastModel.Offer(release, offline.words), of(UpdateState.Available(release), error = offline))
    val refused = UpdateError(UpdateError.Step.INSTALL, "Android did not install edge-140-abc1234: no reason given")
    assertEquals(UpdateToastModel.Offer(release, refused.words), of(UpdateState.Ready(release), error = refused))
  }

  @Test
  fun aFailedCheckIsLeftToSettings() {
    assertEquals(UpdateToastModel.Offer(release, null), of(UpdateState.Available(release), error = UpdateError(UpdateError.Step.CHECK, "HTTP 500")))
  }

  @Test
  fun theDismissedReleaseShowsNothingInAnyState() {
    for (state in listOf(UpdateState.Available(release), UpdateState.Downloading(release, 0.4f), UpdateState.Ready(release), UpdateState.Installing(release))) {
      assertNull(of(state, dismissed = release.versionCode))
    }
    assertEquals(UpdateToastModel.Offer(release, null), of(UpdateState.Available(release), dismissed = 139))
  }

  @Test
  fun theGearKeepsItsDotForTheDismissedReleaseInEveryPendingStep() {
    val failed = UpdateState.Available(release) // a failed download leaves the release found
    for (state in listOf(failed, UpdateState.Downloading(release, 0.4f), UpdateState.Ready(release), UpdateState.Installing(release))) {
      assertTrue(UpdateToastModel.gearDot(state, dismissed = release.versionCode))
      assertFalse(UpdateToastModel.gearDot(state, dismissed = 0))
    }
    assertFalse(UpdateToastModel.gearDot(UpdateState.Idle, dismissed = release.versionCode))
    assertFalse(UpdateToastModel.gearDot(UpdateState.Checking, dismissed = release.versionCode))
  }

  @Test
  fun aBlockedInstallIsSaidButAStopThatMayBeACancelIsNot() {
    val blocked = UpdateError(UpdateError.Step.INSTALL, "blocked", BlockedInstall(InstallBlock.RESTRICTED, samsung = true, said = null))
    assertEquals(UpdateToastModel.Offer(release, "blocked"), of(UpdateState.Ready(release), error = blocked))
    val stopped = blocked.copy(blocked = BlockedInstall(InstallBlock.STOPPED, samsung = true, said = null))
    assertEquals(UpdateToastModel.Offer(release, null), of(UpdateState.Ready(release), error = stopped))
  }
}
