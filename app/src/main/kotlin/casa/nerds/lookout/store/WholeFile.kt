package casa.nerds.lookout.store

import java.io.File
import java.io.IOException

/**
 * Writes [bytes] whole or not at all: to a file beside this one, then moved over it, so neither a
 * reader nor a process ended on the way meets half a file. One writer at a time.
 */
internal fun File.writeWhole(bytes: ByteArray) {
  val next = beside()
  next.writeBytes(bytes)
  if (!next.renameTo(this)) throw IOException("not moved over $name")
}

/** Deletes this file and what a write cut off left beside it. */
internal fun File.deleteWhole() {
  delete()
  beside().delete()
}

private fun File.beside() = File(parentFile, "$name.new")
