package casa.nerds.lookout.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
  private val sha = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"

  private fun manifest(code: Long = 138, name: String = "edge-138-e8a2932", channel: String = "edge", apk: String = "lookout-$name.apk", sha256: String = sha, size: Long = 4) =
    """{"versionCode":$code,"versionName":"$name","channel":"$channel","apk":"$apk","sha256":"$sha256","size":$size,"commit":"e8a2932"}"""

  @Test
  fun theVersionNameTellsTheChannel() {
    assertEquals(Channel.EDGE, Channel.of("edge-138-e8a2932"))
    assertEquals(Channel.STABLE, Channel.of("1.2.3"))
    assertEquals(Channel.STABLE, Channel.of("10.0.0"))
    assertNull(Channel.of("dev"))
    assertNull(Channel.of("1.2"))
    assertNull(Channel.of("1.2.3-rc1"))
    assertNull(Channel.of(null))
  }

  @Test
  fun onlySideloadedInstallsUpdateThemselves() {
    val self = "casa.nerds.lookout"
    listOf(null, "com.android.shell", "com.google.android.packageinstaller", "com.android.packageinstaller", "com.samsung.android.packageinstaller", self).forEach {
      assertTrue("$it", isSideload(it, self))
    }
    listOf("com.android.vending", "org.fdroid.fdroid", "com.aurora.store", "com.sec.android.app.samsungapps", "dev.imranr.obtainium", "").forEach {
      assertFalse(it, isSideload(it, self))
    }
  }

  @Test
  fun versionsCompareByNumberNotByText() {
    assertTrue(SemVer.parse("v1.10.0")!! > SemVer.parse("v1.9.9")!!)
    assertTrue(SemVer.parse("2.0.0")!! > SemVer.parse("1.99.99")!!)
    assertEquals(SemVer(1, 2, 3), SemVer.parse("v1.2.3"))
    assertNull(SemVer.parse("v1.2"))
    assertNull(SemVer.parse("edge"))
  }

  @Test
  fun readsAManifestAndIgnoresFieldsItDoesNotKnow() {
    val release = ReleaseManifest.parse(manifest(), Channel.EDGE)
    assertEquals(138, release.versionCode)
    assertEquals("edge", release.tag)
    assertEquals(release, ReleaseManifest.parse(release.encode(), Channel.EDGE))
    assertEquals("v2.0.0", ReleaseManifest.parse(manifest(name = "2.0.0", channel = "stable"), Channel.STABLE).tag)
  }

  @Test
  fun aListOfChangesThatDoesNotReadLeavesTheUpdateAsItIs() {
    fun with(changes: String) = ReleaseManifest.parse(manifest().dropLast(1) + ",\"changes\":$changes}", Channel.EDGE)
    val read = with("[{\"commit\":\"e8a2932\",\"title\":\"feat: a\"}]")
    assertEquals(listOf(ReleaseChange("e8a2932", "feat: a")), ReleaseChange.list(read.changes))
    assertEquals("kept with the release", read, ReleaseManifest.parse(read.encode(), Channel.EDGE))
    assertEquals(138, with("\"none\"").versionCode)
    assertEquals(emptyList<ReleaseChange>(), ReleaseChange.list(with("\"none\"").changes))
  }

  @Test
  fun aBuildIsNewerOnlyWithAHigherCode() {
    val release = ReleaseManifest.parse(manifest(code = 138), Channel.EDGE)
    assertTrue(release.isNewerThan(137))
    assertFalse(release.isNewerThan(138))
    assertFalse(release.isNewerThan(139))
  }

  @Test
  fun refusesAManifestOfAnotherChannelOrWithUnsafeFields() {
    val bad =
      listOf(
        manifest() to Channel.STABLE,
        manifest(name = "1.2.3") to Channel.EDGE,
        manifest(channel = "stable") to Channel.EDGE,
        manifest(apk = "../evil.apk") to Channel.EDGE,
        manifest(apk = "https://example.com/a.apk") to Channel.EDGE,
        manifest(apk = "lookout.zip") to Channel.EDGE,
        manifest(sha256 = "abc") to Channel.EDGE,
        manifest(sha256 = sha.uppercase()) to Channel.EDGE,
        manifest(code = 0) to Channel.EDGE,
        manifest(size = 0) to Channel.EDGE,
        "<html>Not Found</html>" to Channel.EDGE,
        """{"versionCode":1}""" to Channel.EDGE,
      )
    bad.forEach { (text, channel) -> assertThrows(text, UpdateException::class.java) { ReleaseManifest.parse(text, channel) } }
  }

  @Test
  fun offersOnlyAnApkOfTheRunningApp() {
    val edgeApp = manifest().replace("}", ""","id":"casa.nerds.lookout.edge"}""")
    assertEquals("casa.nerds.lookout.edge", ReleaseManifest.parse(edgeApp, Channel.EDGE, "casa.nerds.lookout.edge").id)
    for (other in listOf("casa.nerds.lookout", "casa.nerds.lookout.dev")) assertThrows(other, UpdateException::class.java) { ReleaseManifest.parse(edgeApp, Channel.EDGE, other) }
    // A release made before the ids split names none: it is the regular app's.
    assertNull(ReleaseManifest.parse(manifest(name = "1.2.3", channel = "stable"), Channel.STABLE, "casa.nerds.lookout").id)
  }

  @Test
  fun picksTheHighestPublishedTagAcrossMajors() {
    val releases =
      """[{"tag_name":"edge","prerelease":false,"draft":false},
          {"tag_name":"v1.9.2","prerelease":false,"draft":false,"name":"1.9.2"},
          {"tag_name":"v2.0.0","prerelease":false,"draft":false},
          {"tag_name":"v1.10.0","prerelease":false,"draft":false},
          {"tag_name":"v3.0.0","prerelease":true,"draft":false},
          {"tag_name":"v4.0.0","prerelease":false,"draft":true},
          {"tag_name":"v2.1.0-rc1","prerelease":false,"draft":false}]"""
    assertEquals("v2.0.0", newestStableTag(releases))
    assertNull(newestStableTag("""[{"tag_name":"edge"}]"""))
    assertThrows(UpdateException::class.java) { newestStableTag("""{"message":"API rate limit exceeded"}""") }
  }

  @Test
  fun hashesWhatItCopies() {
    val copied = StringBuilder()
    val hash = copyHashing("test".byteInputStream()) { buffer, count -> copied.append(String(buffer, 0, count)) }
    assertEquals("test", copied.toString())
    assertEquals(sha, hash)
  }
}
