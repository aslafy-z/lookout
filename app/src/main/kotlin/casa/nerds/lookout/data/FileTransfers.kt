package casa.nerds.lookout.data

import android.content.Context
import java.io.File

/**
 * The copies of machine files on their way to a download or a share. They live in a directory
 * of the cache of their own, which the FileProvider serves (`res/xml/file_paths.xml`), one file
 * at a time: each transfer starts by emptying it, the page that started one empties it when it
 * is left, and so does the start of the app, for a copy a killed process left behind.
 */
object FileTransfers {
  private const val DIR = "transfers"

  private fun dir(context: Context) = File(context.cacheDir, DIR)

  /** Deletes every copy. */
  fun clear(context: Context) {
    dir(context).listFiles()?.forEach { it.delete() }
  }

  /** An empty place for the copy of a file called [name], the copies before it deleted. */
  fun place(context: Context, name: String): File {
    clear(context)
    val dir = dir(context).apply { mkdirs() }
    // A name is kept as the machine gave it, short of what would leave the directory.
    return File(dir, name.replace('/', '_').ifEmpty { "file" }.takeIf { it != "." && it != ".." } ?: "file")
  }
}
