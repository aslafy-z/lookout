package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosFilesTest {
  private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

  private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10, 0x4A, 0x46, 0x49, 0x46, 0, 1)
  private val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)
  private val gif = "GIF89a".toByteArray() + bytes(1, 0, 1, 0, 0, 0)
  private val webp = "RIFF".toByteArray() + bytes(0x24, 0, 0, 0) + "WEBP".toByteArray()
  private val flac = "fLaC".toByteArray() + bytes(0, 0, 0, 0x22, 0x10, 0, 0x10, 0)

  @Test
  fun thePathSplitsIntoStepsFromTheRoot() {
    assertEquals(listOf(Crumb("/", "/")), TalosFiles.crumbs("/"))
    assertEquals(
      listOf(Crumb("/", "/"), Crumb("var", "/var"), Crumb("lib", "/var/lib"), Crumb("kubelet", "/var/lib/kubelet")),
      TalosFiles.crumbs("/var//lib/./kubelet/"),
    )
    assertEquals("/var/lib", TalosFiles.crumbs("/var/lib/kubelet/..").last().path)
  }

  @Test
  fun thePathShowsItsLastStepApart() {
    assertEquals("" to "/", TalosFiles.split("/"))
    assertEquals("/" to "etc", TalosFiles.split("/etc"))
    assertEquals(
      "/var/lib/kubelet/pods/be8f5656-a958-4634-af7d-eec0a1b2c3d4/volume-subpaths/pvc-1/jellyfin/0/downloads/" to "An Album (2024)",
      TalosFiles.split("/var/lib/kubelet/pods/be8f5656-a958-4634-af7d-eec0a1b2c3d4/volume-subpaths/pvc-1/jellyfin/0/downloads/An Album (2024)/"),
    )
  }

  @Test
  fun theFirstBytesTellAnImageWhateverItIsCalled() {
    assertEquals(FileType(FileKind.IMAGE, "image/jpeg"), TalosFiles.sniff("cover.jpg", jpeg))
    assertEquals(FileType(FileKind.IMAGE, "image/png"), TalosFiles.sniff("cover.jpg", png))
    assertEquals(FileType(FileKind.IMAGE, "image/gif"), TalosFiles.sniff("notes.txt", gif))
    assertEquals(FileType(FileKind.IMAGE, "image/gif"), TalosFiles.sniff("a", "GIF87a".toByteArray() + bytes(0, 0)))
    assertEquals(FileType(FileKind.IMAGE, "image/webp"), TalosFiles.sniff("x.bin", webp))
  }

  @Test
  fun aNameAloneDoesNotMakeAnImage() {
    assertEquals(FileKind.TEXT, TalosFiles.sniff("cover.jpg", "not an image\n".toByteArray()).kind)
    assertEquals(FileKind.BINARY, TalosFiles.sniff("cover.jpg", bytes(0, 1, 2, 3)).kind)
    // A RIFF file that is not WebP (a WAV), and a magic number cut short.
    assertEquals(FileKind.BINARY, TalosFiles.sniff("a.wav", "RIFF".toByteArray() + bytes(0x24, 0, 0, 0) + "WAVE".toByteArray()).kind)
    assertEquals(FileKind.BINARY, TalosFiles.sniff("a.png", bytes(0x89, 0x50, 0x4E, 0)).kind)
  }

  @Test
  fun bytesWithoutNulAreTextAndTheOthersTakeTheTypeOfTheirName() {
    assertEquals(FileType(FileKind.TEXT, "text/plain"), TalosFiles.sniff("os-release", "ID=talos\n".toByteArray()))
    assertEquals(FileType(FileKind.TEXT, "text/plain"), TalosFiles.sniff("empty.flac", ByteArray(0)))
    assertEquals(FileType(FileKind.BINARY, "audio/flac"), TalosFiles.sniff("01 - Song.FLAC", flac))
    assertEquals(FileType(FileKind.BINARY, "application/octet-stream"), TalosFiles.sniff("runc", bytes(0x7f, 0x45, 0x4c, 0x46, 0, 0)))
    // The name of an image on bytes that are none gives no image type.
    assertEquals(FileType(FileKind.BINARY, "application/octet-stream"), TalosFiles.sniff("cover.jpg", bytes(0, 0)))
  }

  @Test
  fun theNameGuessesBeforeAnythingIsRead() {
    assertEquals(FileType(FileKind.IMAGE, "image/jpeg"), TalosFiles.guess("/a/b/cover.JPG"))
    assertEquals(FileType(FileKind.BINARY, "audio/flac"), TalosFiles.guess("01 - Song.flac"))
    assertEquals(FileType(FileKind.BINARY, "application/gzip"), TalosFiles.guess("backup.tar.gz"))
    assertEquals(FileKind.TEXT, TalosFiles.guess("os-release").kind)
    assertEquals(FileKind.TEXT, TalosFiles.guess("config.yaml").kind)
    assertEquals(FileKind.TEXT, TalosFiles.guess("/dir.flac/readme").kind)
  }

  @Test
  fun aPreviewIsDecodedSmallEnough() {
    assertEquals(1, TalosFiles.sampleSize(800, 600))
    assertEquals(1, TalosFiles.sampleSize(2048, 2048))
    assertEquals(2, TalosFiles.sampleSize(4000, 3000))
    assertEquals(8, TalosFiles.sampleSize(12000, 900))
  }

  @Test
  fun aTransferWritesEveryChunkAndCountsThem() = runBlocking {
    val out = ByteArrayOutputStream()
    val seen = mutableListOf<Long>()
    val got = TalosTransfer.receive(flowOf(flac, bytes(1, 2, 3), bytes(4)), out, progress = { seen += it })
    assertEquals(Received(flac.size + 4L, text = false, credentials = null), got)
    assertArrayEquals(flac + bytes(1, 2, 3, 4), out.toByteArray())
    assertEquals(listOf(flac.size.toLong(), flac.size + 3L, flac.size + 4L), seen)
  }

  private val keyInThree = listOf("a plain line\n-----BEGIN EC PRIV", "ATE KEY-----\nMHc\n", "the rest of the file\n")

  @Test
  fun credentialsFoundOnTheWayWaitForTheUnlockThenTheTransferGoesOn() = runBlocking {
    val out = ByteArrayOutputStream()
    val asked = mutableListOf<String>()
    var writtenWhenAsked = ""
    var sent = 0
    val chunks = flow {
      keyInThree.forEach {
        emit(it.toByteArray())
        sent++
      }
    }
    val got =
      TalosTransfer.receive(chunks, out) { why ->
        asked += why.en()
        writtenWhenAsked = out.toString()
      }
    // Asked once, on the chunk that completed the key, before that chunk was written and with the read not started over.
    assertEquals(listOf("it holds a private key"), asked)
    assertEquals(keyInThree[0], writtenWhenAsked)
    assertEquals(keyInThree.joinToString(""), out.toString())
    assertEquals(3, sent)
    assertEquals("it holds a private key", got.credentials?.en())
    assertTrue(got.text)
  }

  @Test
  fun anUnlockThatIsNotGivenEndsTheTransferBeforeTheCredentialsAreWritten() = runBlocking {
    val out = ByteArrayOutputStream()
    var sent = 0
    val chunks = flow {
      keyInThree.forEach {
        emit(it.toByteArray())
        sent++
      }
    }
    val failure = runCatching { TalosTransfer.receive(chunks, out) { throw IllegalStateException("not confirmed") } }.exceptionOrNull()
    assertEquals("not confirmed", failure?.message)
    assertEquals(keyInThree[0], out.toString())
    assertEquals(1, sent)
  }

  @Test
  fun credentialsOnALastLineWithoutAnEndAreAskedForAtTheEnd() = runBlocking {
    val asked = mutableListOf<String>()
    val got = TalosTransfer.receive(flowOf("[auth]\n".toByteArray(), "password = \"x\"".toByteArray()), ByteArrayOutputStream()) { asked += it.en() }
    assertEquals(listOf("it holds a key or a login"), asked)
    assertEquals("it holds a key or a login", got.credentials?.en())
  }

  @Test
  fun aTransferAlreadyUnlockedForCredentialsIsNotJudgedAgain() = runBlocking {
    val out = ByteArrayOutputStream()
    var asked = 0
    val got = TalosTransfer.receive(flowOf(*keyInThree.map { it.toByteArray() }.toTypedArray()), out, scan = false) { asked++ }
    assertEquals(0, asked)
    assertEquals(keyInThree.joinToString(""), out.toString())
    assertNull(got.credentials)
  }

  @Test
  fun bytesAfterTextEndTheJudgingAndSayTheFileIsNotText() = runBlocking {
    var asked = 0
    val got = TalosTransfer.receive(flowOf("plain\n".toByteArray(), bytes(0, 1, 2), "-----BEGIN PRIVATE KEY-----\n".toByteArray()), ByteArrayOutputStream()) { asked++ }
    assertFalse(got.text)
    assertNull(got.credentials)
    assertEquals(0, asked)
    assertEquals(37L, got.bytes)
  }

  @Test
  fun aPlainTextPasses() = runBlocking {
    val got = TalosTransfer.receive(flowOf("ID=talos\n".toByteArray(), "VERSION=1\n".toByteArray()), ByteArrayOutputStream())
    assertEquals(Received(19, text = true, credentials = null), got)
  }
}
