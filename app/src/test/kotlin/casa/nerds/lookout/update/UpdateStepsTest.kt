package casa.nerds.lookout.update

import casa.nerds.lookout.R
import casa.nerds.lookout.store.FakePrefs
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt
import java.io.File
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The check and download of the updater against a fake GitHub: what is found, kept, downloaded and forgotten. */
class UpdateStepsTest {
  @get:Rule val folder = TemporaryFolder()

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private val prefs = FakePrefs()
  private val waited = mutableListOf<Long>()
  private var clock = 1_000_000L
  private var forgotten = 0

  private val dir: File
    get() = File(folder.root, "updates")

  private fun steps(installed: InstalledBuild = InstalledBuild("edge-138-e8a2932", 138), available: Boolean = true) =
    UpdateSteps(
      dir,
      prefs,
      UpdateClient(OkHttpClient(), downloads = server.url("/dl").toString(), api = server.url("/api").toString(), wait = { waited += it }),
      installed,
      available,
      now = { clock },
      onForget = { forgotten++ },
    )

  // SHA-256 of "test" and of "next".
  private val test = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
  private val next = "c6c1c9a9c8543f1e4cd980064cf1625eeb61a90703b2464fff039f21682508b3"

  private fun manifest(code: Long, name: String = "edge-$code-abc1234", channel: String = "edge", sha256: String = test) =
    """{"versionCode":$code,"versionName":"$name","channel":"$channel","apk":"lookout-$name.apk","sha256":"$sha256","size":4}"""

  private fun release(code: Long, sha256: String = test) = ReleaseManifest.parse(manifest(code, sha256 = sha256), Channel.EDGE)

  private fun answer(body: String) = server.enqueue(MockResponse(body = body))

  private fun answer(code: Int) = server.enqueue(MockResponse(code = code))

  @Test
  fun anUpdateTellsItsChangesBeforeAndAfterItsInstall() = runTest {
    val changes = "[{\"commit\":\"bbbbbb2\",\"title\":\"fix(now): b\"},{\"commit\":\"bbbbbb1\",\"title\":\"feat(now): a\"},{\"commit\":\"e8a2932\",\"title\":\"feat(now): z\"}]"
    val s = steps()
    assertNull("a first install has none", s.news())
    answer(manifest(140, "edge-140-bbbbbb2").dropLast(1) + ",\"changes\":$changes}")
    s.check()
    assertEquals(listOf("A", "B"), s.news()?.first(5))
    // The new build runs, whatever installed it, and starts again later.
    repeat(2) { assertEquals(listOf("A", "B"), steps(InstalledBuild("edge-140-bbbbbb2", 140)).news()?.first(5)) }
    // A build that no list named yet tells nothing.
    assertNull(steps(InstalledBuild("edge-141-ccccccc", 141)).news())
  }

  @Test
  fun aNewerBuildIsFoundKeptAcrossStartsAndDownloaded() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    assertEquals(UpdateState.Available(release(140)), s.state.value)
    assertEquals(clock, s.lastCheck.value)
    assertNull(s.error.value)
    // The next start picks it up without asking GitHub.
    val restarted = steps().apply { restore() }
    assertEquals(UpdateState.Available(release(140)), restarted.state.value)
    assertEquals(clock, restarted.lastCheck.value)
    answer("test")
    s.download(release(140))
    assertEquals(UpdateState.Ready(release(140)), s.state.value)
    assertEquals(UpdateState.Ready(release(140)), steps().apply { restore() }.state.value)
    assertEquals(listOf("/dl/edge/lookout-edge.json", "/dl/edge/lookout-edge-140-abc1234.apk"), List(2) { server.takeRequest().target })
  }

  @Test
  fun onlyAHigherVersionCodeIsAnUpdate() = runTest {
    for (code in listOf(137L, 138L)) {
      val s = steps()
      prefs.edit().putLong(UpdateSteps.KEY_NOTIFIED, 140).apply()
      answer(manifest(code))
      s.check()
      assertEquals(UpdateState.Idle, s.state.value)
      assertFalse(dir.exists())
      assertFalse(prefs.contains(UpdateSteps.KEY_NOTIFIED))
    }
    assertEquals(2, forgotten)
  }

  @Test
  fun aNewerReleaseReplacesTheOneFoundAndItsApk() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    answer("test")
    s.download(release(140))
    answer(manifest(141, sha256 = next))
    s.check()
    assertEquals(UpdateState.Available(release(141, next)), s.state.value)
    assertEquals(listOf("release.json"), dir.list()!!.toList())
  }

  @Test
  fun aTaggedBuildReadsTheNewestTagAndNeverGoesBackByCode() = runTest {
    val stable = InstalledBuild("1.2.3", 150)
    assertEquals(Channel.STABLE, stable.channel)
    answer("""[{"tag_name":"edge"},{"tag_name":"v1.10.0"},{"tag_name":"v1.9.0"}]""")
    answer(manifest(160, name = "1.10.0", channel = "stable"))
    val s = steps(stable)
    s.check()
    assertEquals(160L, (s.state.value as UpdateState.Available).release.versionCode)
    assertEquals("/api/releases?per_page=100", server.takeRequest().target)
    assertEquals("/dl/v1.10.0/version.json", server.takeRequest().target)
    // A higher version with a lower code was built earlier: it would not install over this one.
    answer("""[{"tag_name":"v2.0.0"}]""")
    answer(manifest(149, name = "2.0.0", channel = "stable"))
    s.check()
    assertEquals(UpdateState.Idle, s.state.value)
  }

  @Test
  fun aBuildNeverTakesAReleaseOfTheOtherChannel() = runTest {
    // An edge build reading a stable manifest at its tag: refused, nothing found.
    answer(manifest(140, name = "1.3.0", channel = "stable"))
    val s = steps()
    s.check()
    assertEquals(UpdateState.Idle, s.state.value)
    assertNotNull(s.error.value)
  }

  @Test
  fun aStoreInstallOrALocalBuildNeverAsks() = runTest {
    steps(available = false).check()
    steps(InstalledBuild("dev", 1)).check()
    assertEquals(0, server.requestCount)
  }

  @Test
  fun edgeTriesAgainWhileItsReleaseIsBeingReplaced() = runTest {
    answer(404)
    answer(404)
    answer(manifest(140))
    val s = steps()
    s.check()
    assertEquals(UpdateState.Available(release(140)), s.state.value)
    assertEquals(UpdateClient.EDGE_RETRIES.take(2), waited)
  }

  @Test
  fun aFailedCheckKeepsWhatWasKnownAndSaysWhy() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    answer(500)
    s.check()
    assertEquals(UpdateState.Available(release(140)), s.state.value)
    assertTrue(s.error.value!!.words.contains("HTTP 500"))
    assertEquals(UpdateError.Step.CHECK, s.error.value!!.step)
  }

  @Test
  fun anApkReplacedSinceTheCheckIsFollowedToTheNewerBuildOnce() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    answer(404)
    answer(manifest(141, sha256 = next))
    answer("next")
    s.download(release(140))
    assertEquals(UpdateState.Ready(release(141, next)), s.state.value)
    assertNull(s.error.value)
  }

  @Test
  fun anApkGoneWithNoNewerBuildSaysSo() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    answer(404)
    answer(manifest(140))
    s.download(release(140))
    assertEquals(UpdateState.Available(release(140)), s.state.value)
    assertEquals(Words.say(txt(R.string.update_apk_gone, "lookout-edge-140-abc1234.apk")), s.error.value?.words)
  }

  @Test
  fun anApkGoneWhenTheReleaseCannotBeReadAgainLeavesTheDownload() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    answer(404)
    answer(500)
    s.download(release(140))
    assertEquals(UpdateState.Available(release(140)), s.state.value)
    assertEquals(Words.say(txt(R.string.update_apk_gone, "lookout-edge-140-abc1234.apk")), s.error.value?.words)
  }

  @Test
  fun anApkThatDoesNotMatchIsNotKept() = runTest {
    val s = steps()
    answer(manifest(140))
    s.check()
    answer("tess")
    s.download(release(140))
    assertEquals(UpdateState.Available(release(140)), s.state.value)
    assertEquals(UpdateError.Step.DOWNLOAD, s.error.value?.step)
    assertFalse(s.apkOf(release(140)).exists())
  }

  @Test
  fun theAutomaticPassAsksAtMostEveryTenMinutes() {
    val s = steps()
    assertTrue(s.checkDue())
    val asked = clock
    runTest {
      answer(manifest(138))
      s.check()
    }
    assertFalse(s.checkDue())
    // The time of the last ask is kept across starts.
    assertFalse(steps().checkDue())
    clock = asked + Updater.CHECK_EVERY_MS - 1
    assertFalse(s.checkDue())
    clock = asked + Updater.CHECK_EVERY_MS
    assertTrue(s.checkDue())
    // A clock set back asks again rather than waiting for it to catch up.
    clock = asked - 1
    assertTrue(s.checkDue())
  }

  @Test
  fun aDismissedReleaseIsRememberedAcrossStarts() {
    val s = steps()
    assertEquals(0L, s.dismissed.value)
    s.dismiss(release(140))
    assertEquals(140L, s.dismissed.value)
    assertEquals(140L, steps().dismissed.value)
  }

  @Test
  fun aStartForgetsAReleaseThatIsNoLongerNewerOrCannotBeRead() {
    for (kept in listOf(manifest(138), manifest(137), "{ not json", manifest(140, name = "1.3.0", channel = "stable"))) {
      dir.mkdirs()
      File(dir, "release.json").writeText(kept)
      File(dir, "$test.apk").writeText("test")
      val s = steps().apply { restore() }
      assertEquals(kept, UpdateState.Idle, s.state.value)
      assertFalse(kept, dir.exists())
    }
    // Nothing kept at all.
    assertEquals(UpdateState.Idle, steps().apply { restore() }.state.value)
  }
}
