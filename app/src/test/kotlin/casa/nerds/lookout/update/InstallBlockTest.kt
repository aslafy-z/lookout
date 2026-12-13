package casa.nerds.lookout.update

import android.content.pm.PackageInstaller
import android.os.UserManager
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.text.English
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallBlockTest {
  private val open = InstallGate(restriction = null, canRequestInstalls = true, samsung = false)
  private val restricted = open.copy(restriction = UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
  private val notAllowed = open.copy(canRequestInstalls = false)

  @Test
  fun aRestrictionBlocksBeforeAnything() {
    assertEquals(InstallBlock.RESTRICTED, InstallBlock.before(restricted, asked = false))
    assertEquals(InstallBlock.RESTRICTED, InstallBlock.before(restricted.copy(canRequestInstalls = false), asked = true))
  }

  @Test
  fun theSwitchOffBlocksOnlyOnceThePersonWasAsked() {
    // The first time, the "Install unknown apps" page is the normal way: it is not a block yet.
    assertNull(InstallBlock.before(notAllowed, asked = false))
    assertEquals(InstallBlock.NOT_ALLOWED, InstallBlock.before(notAllowed, asked = true))
    assertNull(InstallBlock.before(open, asked = true))
  }

  @Test
  fun aBlockedStatusSaysWhatTheGateShows() {
    val blocked = PackageInstaller.STATUS_FAILURE_BLOCKED
    assertEquals(InstallBlock.RESTRICTED, InstallBlock.after(blocked, restricted))
    assertEquals(InstallBlock.NOT_ALLOWED, InstallBlock.after(blocked, notAllowed))
    assertEquals(InstallBlock.REFUSED, InstallBlock.after(blocked, open))
    assertEquals(InstallBlock.REFUSED, InstallBlock.after(blocked, open.copy(samsung = true)))
  }

  @Test
  fun anAbortIsACancelUnlessTheGateOrTheMakerSaysOtherwise() {
    val aborted = PackageInstaller.STATUS_FAILURE_ABORTED
    assertNull(InstallBlock.after(aborted, open))
    assertEquals(InstallBlock.RESTRICTED, InstallBlock.after(aborted, restricted))
    assertEquals(InstallBlock.NOT_ALLOWED, InstallBlock.after(aborted, notAllowed))
    assertEquals(InstallBlock.STOPPED, InstallBlock.after(aborted, open.copy(samsung = true)))
  }

  @Test
  fun otherFailuresKeepAndroidsWordsExceptAPlainFailureOnASamsung() {
    assertNull(InstallBlock.after(PackageInstaller.STATUS_FAILURE, open))
    assertEquals(InstallBlock.STOPPED, InstallBlock.after(PackageInstaller.STATUS_FAILURE, open.copy(samsung = true)))
    assertNull(InstallBlock.after(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, open.copy(samsung = true)))
    assertNull(InstallBlock.after(PackageInstaller.STATUS_FAILURE_STORAGE, restricted))
    assertNull(InstallBlock.after(PackageInstaller.STATUS_SUCCESS, restricted))
    assertNull(InstallBlock.after(PackageInstaller.STATUS_PENDING_USER_ACTION, restricted))
  }

  @Test
  fun aSamsungNoticeSaysWhereAutoBlockerIs() {
    for (block in InstallBlock.entries) {
      val notice = BlockedInstall(block, samsung = true, said = null).notice()
      val body = English.of(notice.body!!)
      assertTrue("$block: $body", "Settings > Security and privacy > Auto Blocker" in body)
      assertTrue(block.name, Fix.SECURITY_SETTINGS in notice.fixes)
      assertEquals(Fix.RELEASE_PAGE, notice.fixes.last())
    }
  }

  @Test
  fun otherPhonesDoNotHearOfAutoBlocker() {
    for (block in listOf(InstallBlock.RESTRICTED, InstallBlock.NOT_ALLOWED, InstallBlock.REFUSED)) {
      val notice = BlockedInstall(block, samsung = false, said = null).notice()
      assertFalse(block.name, "Auto Blocker" in English.of(notice.body!!))
      assertFalse(block.name, Fix.SECURITY_SETTINGS in notice.fixes)
    }
  }

  @Test
  fun onlyTheSwitchOffOpensTheSwitch() {
    for (block in InstallBlock.entries) {
      val fixes = BlockedInstall(block, samsung = false, said = null).notice().fixes
      assertEquals(block.name, block == InstallBlock.NOT_ALLOWED, Fix.ALLOW_INSTALLS in fixes)
    }
    assertEquals(Fix.ALLOW_INSTALLS, BlockedInstall(InstallBlock.NOT_ALLOWED, samsung = true, said = null).notice().fixes.first())
  }

  @Test
  fun aRestrictionOnASamsungNamesBothTheAdminAndAutoBlocker() {
    val body = English.of(BlockedInstall(InstallBlock.RESTRICTED, samsung = true, said = null).notice().body!!)
    assertTrue(body, "device administrator" in body && "may be Auto Blocker" in body)
  }

  @Test
  fun onlyAStopThatMayBeACancelStaysOffTheToast() {
    for (block in InstallBlock.entries) assertEquals(block.name, block != InstallBlock.STOPPED, BlockedInstall(block, samsung = true, said = null).onToast)
  }

  @Test
  fun everyNoticeNamesTheOtherWays() {
    for (block in InstallBlock.entries) {
      for (samsung in listOf(false, true)) {
        val body = English.of(BlockedInstall(block, samsung, said = null).notice().body!!)
        assertTrue("$block: $body", "Obtainium" in body && "release page" in body)
      }
    }
  }

  @Test
  fun androidsWordsAreKeptAsTheDetails() {
    val notice = BlockedInstall(InstallBlock.REFUSED, samsung = false, said = "Install blocked by policy").notice()
    assertEquals("Install blocked by policy", English.of(notice.detail!!))
    assertNull(BlockedInstall(InstallBlock.REFUSED, samsung = false, said = " ").notice().detail)
  }

  @Test
  fun theReleasePageIsTheReleasesTag() {
    assertEquals("https://github.com/aslafy-z/lookout/releases/tag/edge", InstallBlock.releasePage("edge"))
    assertEquals("https://github.com/aslafy-z/lookout/releases/tag/v1.2.3", InstallBlock.releasePage("v1.2.3"))
    assertEquals("https://github.com/aslafy-z/lookout/releases", InstallBlock.releasePage(null))
  }
}
