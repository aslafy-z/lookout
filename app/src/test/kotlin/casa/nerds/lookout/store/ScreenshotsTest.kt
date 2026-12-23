package casa.nerds.lookout.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotsTest {
  private val prefs = FakePrefs()
  private val screenshots = Screenshots(prefs)

  @Test
  fun noneIsAllowedUntilTheOwnerSaysSo() {
    assertFalse(screenshots.always.value)
    assertFalse(screenshots.once.value)
    screenshots.setAlways(true)
    assertTrue(Screenshots(prefs).always.value)
    screenshots.setAlways(false)
    assertFalse(Screenshots(prefs).always.value)
  }

  @Test
  fun oneIsAllowedUntilItIsTaken() {
    screenshots.shown("password")
    screenshots.allowOnce()
    assertTrue(screenshots.once.value)
    assertFalse("kept for no later launch", Screenshots(prefs).once.value)
    screenshots.tried()
    assertFalse(screenshots.once.value)
    assertFalse("it was allowed", screenshots.refused.value)
    screenshots.tried()
    assertTrue("the one after is refused", screenshots.refused.value)
  }

  @Test
  fun aRefusalWaitsForAnAnswerWhileTheCredentialShows() {
    screenshots.tried()
    assertFalse("nothing was refused", screenshots.refused.value)
    screenshots.shown("password")
    screenshots.tried()
    assertTrue(screenshots.refused.value)
    screenshots.allowOnce()
    assertFalse(screenshots.refused.value)
    screenshots.tried()
    screenshots.tried()
    screenshots.hidden("password")
    assertFalse("the page went", screenshots.refused.value)
    screenshots.shown("token")
    screenshots.tried()
    screenshots.setAlways(true)
    assertFalse(screenshots.refused.value)
    screenshots.tried()
    assertFalse("all are allowed", screenshots.refused.value)
  }

  @Test
  fun oneIsForThePageOnScreen() {
    screenshots.allowOnce()
    assertFalse("nothing shows", screenshots.once.value)
    screenshots.shown("name")
    screenshots.shown("password")
    screenshots.allowOnce()
    screenshots.hidden("name")
    assertTrue("a part of the page still shows", screenshots.once.value)
    screenshots.hidden("password")
    assertFalse(screenshots.once.value)
    screenshots.shown("token")
    assertFalse("the next page asks for itself", screenshots.once.value)
  }
}
