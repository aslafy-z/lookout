package casa.nerds.lookout.talos

import casa.nerds.lookout.text.Txt
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow

/** What a file is to Lookout: text it shows, an image it previews, or bytes it can only hand over. */
enum class FileKind {
  TEXT,
  IMAGE,
  BINARY,
}

/** A [kind] with the media type a download or a share is given. */
data class FileType(val kind: FileKind, val mime: String)

/** One step of a path: the [name] of a directory and the [path] that leads to it. */
data class Crumb(val name: String, val path: String)

/**
 * What a file may do: open a [preview], leave the phone as a download or a share ([export]),
 * and whether leaving takes the device [unlock]. With [credentials], why its path names some,
 * every action takes the unlock, the preview too. A path that is no file gets nothing.
 */
data class FileActions(val preview: Boolean, val export: Boolean, val unlock: Boolean, val credentials: Txt? = null) {
  companion object {
    val NONE = FileActions(preview = false, export = false, unlock = false)
  }
}

/** What a file is, told from its name before it is read and from its first bytes once it is. */
object TalosFiles {
  /** The first bytes that tell a format; every magic number below fits in them. */
  const val SNIFF = 12

  /** The most of an image that is read for its preview. */
  const val IMAGE_CAP = 8 * 1024 * 1024

  /** The longest side a preview is decoded to, in pixels. */
  const val PREVIEW_SIDE = 2048

  const val BYTES = "application/octet-stream"
  private const val TEXT = "text/plain"

  private val IMAGES = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp")

  /** Names of formats that are never text, with the type each is handed over as. */
  private val BINARIES =
    mapOf(
      "flac" to "audio/flac",
      "mp3" to "audio/mpeg",
      "m4a" to "audio/mp4",
      "ogg" to "audio/ogg",
      "opus" to "audio/ogg",
      "wav" to "audio/wav",
      "mp4" to "video/mp4",
      "mkv" to "video/x-matroska",
      "webm" to "video/webm",
      "avi" to "video/x-msvideo",
      "mov" to "video/quicktime",
      "pdf" to "application/pdf",
      "zip" to "application/zip",
      "tar" to "application/x-tar",
      "gz" to "application/gzip",
      "tgz" to "application/gzip",
      "bz2" to "application/x-bzip2",
      "xz" to "application/x-xz",
      "zst" to "application/zstd",
      "7z" to "application/x-7z-compressed",
      "iso" to "application/x-iso9660-image",
      "img" to BYTES,
      "bin" to BYTES,
      "so" to BYTES,
      "db" to BYTES,
      "sqlite" to BYTES,
      "bmp" to "image/bmp",
      "ico" to "image/x-icon",
      "tif" to "image/tiff",
      "tiff" to "image/tiff",
      "heic" to "image/heic",
      "avif" to "image/avif",
      "epub" to "application/epub+zip",
      "jar" to "application/java-archive",
      "apk" to "application/vnd.android.package-archive",
      "woff" to "font/woff",
      "woff2" to "font/woff2",
      "ttf" to "font/ttf",
    )

  private fun extension(name: String): String = name.substringAfterLast('/').substringAfterLast('.', "").lowercase()

  /**
   * What the name of a file promises, before a byte of it is read: an image, a format that is
   * never text, or text for every other name. The first bytes decide once they are read ([sniff]).
   */
  fun guess(name: String): FileType {
    val ext = extension(name)
    IMAGES[ext]?.let { return FileType(FileKind.IMAGE, it) }
    BINARIES[ext]?.let { return FileType(FileKind.BINARY, it) }
    return FileType(FileKind.TEXT, TEXT)
  }

  /**
   * What the first bytes of a file say it is, whatever it is called: one of the four image
   * formats by its magic number, text when [head] holds no NUL byte, bytes otherwise. The name
   * only gives the type of what is not an image.
   */
  fun sniff(name: String, head: ByteArray): FileType {
    image(head)?.let { return FileType(FileKind.IMAGE, it) }
    if (head.none { it == 0.toByte() }) return FileType(FileKind.TEXT, TEXT)
    return FileType(FileKind.BINARY, guess(name).takeIf { it.kind == FileKind.BINARY }?.mime ?: BYTES)
  }

  private fun image(head: ByteArray): String? =
    when {
      head.startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
      head.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
      head.startsWith(0x47, 0x49, 0x46, 0x38, 0x37, 0x61) || head.startsWith(0x47, 0x49, 0x46, 0x38, 0x39, 0x61) -> "image/gif"
      head.size >= SNIFF && head.startsWith(0x52, 0x49, 0x46, 0x46) && head.copyOfRange(8, 12).startsWith(0x57, 0x45, 0x42, 0x50) -> "image/webp"
      else -> null
    }

  private fun ByteArray.startsWith(vararg magic: Int): Boolean = size >= magic.size && magic.indices.all { this[it] == magic[it].toByte() }

  /** The steps from the root to [path], the root first. */
  fun crumbs(path: String): List<Crumb> {
    val names = TalosFileGate.normalize(path).split('/').filter { it.isNotEmpty() }
    return listOf(Crumb("/", "/")) + names.indices.map { i -> Crumb(names[i], "/" + names.take(i + 1).joinToString("/")) }
  }

  /** [path] cut in two for display: everything up to its last step with the slash, then the last step. */
  fun split(path: String): Pair<String, String> {
    val normal = TalosFileGate.normalize(path)
    if (normal == "/") return "" to "/"
    return normal.substringBeforeLast('/') + "/" to normal.substringAfterLast('/')
  }

  /** The power of two an image of [width] by [height] is decoded smaller by, so that neither side passes [side]. */
  fun sampleSize(width: Int, height: Int, side: Int = PREVIEW_SIDE): Int {
    var sample = 1
    while (width / sample > side || height / sample > side) sample *= 2
    return sample
  }
}

/**
 * A file about to be read whole: where its links led, the [size] the machine listed, why that
 * place names [credentials] when it does, and its bytes once collected.
 */
class TalosDownload(val path: String, val size: Long, val credentials: Txt?, val chunks: Flow<ByteArray>)

/** What came of receiving a file: its [bytes], whether all of it was [text], and the [credentials] found in it and confirmed on the way. */
data class Received(val bytes: Long, val text: Boolean, val credentials: Txt?)

/** A file on its way from a machine to a stream, a chunk at a time. */
object TalosTransfer {
  /**
   * Writes [chunks] to [out] as they come, so no more than one chunk is held. With [scan],
   * every line passes [TalosFileGate.Scanner] on the way while the file is text. When that
   * finds credentials the transfer waits on [confirm], the call still open and the chunk that
   * showed them not yet written, then goes on where it was without judging further; a
   * [confirm] that throws ends it there, with what was written so far left to the caller to
   * delete. [progress] is told the bytes written after each chunk.
   */
  suspend fun receive(chunks: Flow<ByteArray>, out: OutputStream, scan: Boolean = true, progress: (Long) -> Unit = {}, confirm: suspend (Txt) -> Unit = {}): Received {
    val scanner = TalosFileGate.Scanner()
    var bytes = 0L
    var text = true
    var found: Txt? = null
    chunks.collect { chunk ->
      if (text && chunk.any { it == 0.toByte() }) text = false
      if (scan && text && found == null) {
        scanner.feed(String(chunk, Charsets.ISO_8859_1))
        scanner.found()?.let {
          confirm(it)
          found = it
        }
      }
      out.write(chunk)
      bytes += chunk.size
      progress(bytes)
    }
    // A file that was text to its end is judged once more with its last line, which no newline closed.
    if (scan && text && found == null) {
      scanner.finish()?.let {
        confirm(it)
        found = it
      }
    }
    return Received(bytes, text, found)
  }
}
