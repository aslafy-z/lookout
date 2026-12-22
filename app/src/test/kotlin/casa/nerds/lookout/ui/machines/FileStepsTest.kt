package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.R
import casa.nerds.lookout.talos.TalosDownload
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.UnlockException
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The order of a file's way out of a machine, with a phone and a machine that write down what is asked of them. */
class FileStepsTest {
  @get:Rule val folder = TemporaryFolder()

  /** What happened, in order: "unlock credentials" or "unlock bytes", "pick", "open", "place", then "save", "send <type>" or "discard". */
  private val log = mutableListOf<String>()

  private inner class Doors(
    private val chunks: List<ByteArray>,
    private val linked: Txt? = null,
    private val picks: Boolean = true,
    /** The prompt that is turned down, by its place among those asked. */
    private val refused: Int? = null,
    private val waiting: CompletableDeferred<Unit>? = null,
    private val full: Boolean = false,
  ) : FileDoors<String> {
    private var prompts = 0
    val copy = File(folder.root, "copy")
    var saved: ByteArray? = null

    override suspend fun unlock(size: Long, credentials: Boolean) {
      log += if (credentials) "unlock credentials" else "unlock bytes"
      if (waiting != null) {
        waiting.complete(Unit)
        CompletableDeferred<Unit>().await()
      }
      if (prompts++ == refused) throw UnlockException(txt(R.string.files_unlock_not_confirmed))
    }

    override suspend fun pick(): String? {
      log += "pick"
      return "document".takeIf { picks }
    }

    override suspend fun open(): TalosDownload {
      log += "open"
      return TalosDownload("/somewhere", chunks.sumOf { it.size }.toLong(), linked, chunks.asFlow())
    }

    override suspend fun place(size: Long): File {
      log += "place"
      if (full) throw TxtException(txt(R.string.files_no_room))
      return copy
    }

    override suspend fun save(copy: File, to: String) {
      log += "save"
      saved = copy.readBytes()
    }

    override fun send(copy: File, mime: String) {
      log += "send $mime"
      saved = copy.readBytes()
    }

    override suspend fun discard(to: String) {
      log += "discard"
    }
  }

  private fun target(path: String, credentials: Txt? = null) = FileTarget(path, 10, TalosFiles.guess(path.substringAfterLast('/')), credentials)

  private val plain = listOf("ID=talos\n".toByteArray(), "VERSION=1\n".toByteArray())
  private val key = listOf("ID=talos\n".toByteArray(), "-----BEGIN PRIVATE KEY-----\n".toByteArray(), "more\n".toByteArray())
  private val binary = listOf("ID=talos\n".toByteArray(), byteArrayOf(0, 1, 2))
  private val why = checkNotNull(TalosFileGate.credentials("/etc/kubernetes/admin.kubeconfig"))

  /** The transfer of [target], which must fail; what was thrown. */
  private suspend fun failing(doors: Doors, target: FileTarget, share: Boolean): Throwable = checkNotNull(runCatching { FileSteps(doors).run(target, share) }.exceptionOrNull())

  @Test
  fun aPlainTextTakesNoUnlock() = runTest {
    val download = Doors(plain)
    assertTrue(FileSteps(download).run(target("/etc/os-release"), share = false))
    assertEquals(listOf("pick", "open", "place", "save"), log)
    assertEquals("ID=talos\nVERSION=1\n", String(download.saved!!))
    assertFalse("the copy goes once it is saved", download.copy.exists())

    log.clear()
    val share = Doors(plain)
    assertTrue(FileSteps(share).run(target("/etc/os-release"), share = true))
    assertEquals(listOf("open", "place", "send text/plain"), log)
    assertTrue("the app picked still has to read the copy", share.copy.exists())
  }

  @Test
  fun credentialsKnownBeforehandAreUnlockedFirstAndOnce() = runTest {
    // Its text shows a key too: the unlock given covers the whole file.
    FileSteps(Doors(key)).run(target("/etc/kubernetes/admin.kubeconfig"), share = false)
    assertEquals(listOf("unlock credentials", "pick", "open", "place", "save"), log)

    log.clear()
    FileSteps(Doors(key, linked = why)).run(target("/var/plain", credentials = why), share = true)
    assertEquals(listOf("unlock credentials", "open", "place", "send text/plain"), log)

    log.clear()
    FileSteps(Doors(binary)).run(target("/etc/kubernetes/admin.kubeconfig"), share = false)
    assertEquals(listOf("unlock credentials", "pick", "open", "place", "save"), log)
  }

  @Test
  fun aLinkToCredentialsIsUnlockedBeforeItsBytes() = runTest {
    FileSteps(Doors(key, linked = why)).run(target("/var/link"), share = false)
    assertEquals(listOf("pick", "open", "unlock credentials", "place", "save"), log)

    // The unlock for bytes said nothing of credentials: it does not stand for the other.
    log.clear()
    FileSteps(Doors(plain, linked = why)).run(target("/var/link.tar"), share = false)
    assertEquals(listOf("unlock bytes", "pick", "open", "unlock credentials", "place", "save"), log)
  }

  @Test
  fun credentialsFoundOnTheWayAreUnlockedBeforeTheFileLeaves() = runTest {
    val doors = Doors(key)
    FileSteps(doors).run(target("/var/notes"), share = true)
    assertEquals(listOf("open", "place", "unlock credentials", "send text/plain"), log)
    assertEquals(key.sumOf { it.size }, doors.saved!!.size)

    log.clear()
    FileSteps(Doors(key)).run(target("/var/notes.tar"), share = false)
    assertEquals(listOf("unlock bytes", "pick", "open", "place", "unlock credentials", "save"), log)
  }

  @Test
  fun bytesNobodyCanJudgeAreUnlockedOnce() = runTest {
    FileSteps(Doors(binary)).run(target("/var/backup.tar"), share = false)
    assertEquals(listOf("unlock bytes", "pick", "open", "place", "save"), log)

    // A name that promised text: known only once the bytes are here, and shared as what they are.
    log.clear()
    FileSteps(Doors(binary)).run(target("/var/notes"), share = true)
    assertEquals(listOf("open", "place", "unlock bytes", "send ${TalosFiles.BYTES}"), log)
  }

  @Test
  fun anUnlockTurnedDownLetsNothingOut() = runTest {
    data class Case(val doors: Doors, val target: FileTarget, val share: Boolean, val log: List<String>)
    val cases =
      listOf(
        Case(Doors(key, refused = 0), target("/etc/kubernetes/admin.kubeconfig"), false, listOf("unlock credentials")),
        Case(Doors(binary, refused = 0), target("/var/backup.tar"), true, listOf("unlock bytes")),
        Case(Doors(key, linked = why, refused = 0), target("/var/link"), false, listOf("pick", "open", "unlock credentials", "discard")),
        Case(Doors(key, refused = 0), target("/var/notes"), false, listOf("pick", "open", "place", "unlock credentials", "discard")),
        Case(Doors(key, refused = 0), target("/var/notes"), true, listOf("open", "place", "unlock credentials")),
        Case(Doors(binary, refused = 0), target("/var/notes"), false, listOf("pick", "open", "place", "unlock bytes", "discard")),
        Case(Doors(binary, refused = 0), target("/var/notes"), true, listOf("open", "place", "unlock bytes")),
        Case(Doors(key, refused = 1), target("/var/notes.tar"), false, listOf("unlock bytes", "pick", "open", "place", "unlock credentials", "discard")),
      )
    cases.forEach { case ->
      log.clear()
      assertTrue(failing(case.doors, case.target, case.share) is UnlockException)
      assertEquals(case.log, log)
      assertFalse("no copy stays behind", case.doors.copy.exists())
    }
  }

  @Test
  fun aTransferCancelledAtThePromptLeavesNothing() = runTest {
    val prompted = CompletableDeferred<Unit>()
    val doors = Doors(key, waiting = prompted)
    val run = async { FileSteps(doors).run(target("/var/notes"), share = false) }
    prompted.await()
    assertTrue("the copy so far is there while the prompt shows", doors.copy.exists())
    run.cancelAndJoin()
    assertEquals(listOf("pick", "open", "place", "unlock credentials", "discard"), log)
    assertFalse(doors.copy.exists())
  }

  @Test
  fun noPlacePickedReadsNothing() = runTest {
    assertFalse(FileSteps(Doors(plain, picks = false)).run(target("/etc/os-release"), share = false))
    assertEquals(listOf("pick"), log)
  }

  @Test
  fun aPathThatIsNoFileIsAskedNothing() = runTest {
    assertTrue(failing(Doors(plain), target("/dev/sda"), share = false) is TxtException)
    assertEquals(emptyList<String>(), log)
  }

  @Test
  fun noRoomForTheCopyRemovesTheDocument() = runTest {
    assertTrue(failing(Doors(plain, full = true), target("/etc/os-release"), share = false) is TxtException)
    assertEquals(listOf("pick", "open", "place", "discard"), log)
  }

  @Test
  fun progressStartsAtNothingAndEndsAtTheWholeFile() = runTest {
    val seen = mutableListOf<Pair<Long, Long>>()
    FileSteps(Doors(plain)) { received, size -> seen += received to size }.run(target("/etc/os-release"), share = false)
    val size = plain.sumOf { it.size }.toLong()
    assertEquals(listOf(0L to size, size to size), seen)
  }
}
