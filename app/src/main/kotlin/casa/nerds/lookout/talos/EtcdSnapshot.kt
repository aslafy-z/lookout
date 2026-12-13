package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Where a snapshot goes: the document the person picked, called [name]. [open] is called once;
 * [complete] gives the document its final name once the snapshot is whole and checked, and
 * returns it; [discard] removes the document when the save does not finish, and says whether it
 * is gone.
 */
interface SnapshotSink {
  val name: String

  fun open(): OutputStream

  fun complete(): String

  fun discard(): Boolean
}

/** A snapshot saved whole and checked: its [bytes], the [machine] whose etcd member made it, when it was [taken], and the [name] of the file it is in. */
data class EtcdSnapshotSaved(val bytes: Long, val machine: String, val taken: Instant, val name: String)

/**
 * An etcd snapshot as `talosctl etcd snapshot` takes it (`MachineService.EtcdSnapshot`). It holds
 * every object of the cluster, Secrets included: it goes from the call straight to the document
 * the person picked, a chunk at a time, and Lookout keeps no copy of it.
 */
object EtcdSnapshots {
  /** The SHA-256 etcd appends to the database it streams; `talosctl bootstrap --recover-from` checks it. */
  const val HASH = 32

  /** A database is whole pages: the snapshot that carries its hash is [HASH] bytes past a multiple of this. */
  private const val ALIGN = 512

  private const val BUFFER = 64 * 1024

  /** What to tell when the partial file called [name] stays where it was picked. */
  fun leftBehind(name: String): Txt = txt(R.string.etcd_snapshot_left_behind, name)

  /** The recovery guide of the Talos release whose API the app speaks (`app/src/main/proto`). */
  const val RECOVERY_DOCS = "https://docs.siderolabs.com/talos/v1.14/build-and-extend-talos/cluster-operations-and-maintenance/disaster-recovery"

  private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

  /** The name a snapshot of [machine] taken at [at] is offered under: the machine and the time in UTC. */
  fun fileName(machine: String, at: Instant): String {
    val safe = machine.map { if (it.isLetterOrDigit() || it == '-' || it == '.' || it == '_') it else '_' }.joinToString("").trim('.').ifEmpty { "machine" }
    return "etcd-$safe-${STAMP.format(at)}.db"
  }

  /**
   * Writes [chunks] to [out] as they come, holding one chunk at a time, and checks the hash etcd
   * appends against the bytes before it, as a restore would. A stream that ends without a hash,
   * or whose hash does not match, fails: the caller removes what was written. [progress] is
   * told the bytes written after each chunk. Returns the size of the snapshot.
   */
  suspend fun write(chunks: Flow<ByteArray>, out: OutputStream, progress: (Long) -> Unit = {}): Long {
    val digest = MessageDigest.getInstance("SHA-256")
    // The last bytes seen, not yet digested: the hash, once the stream has ended.
    val tail = ByteArray(HASH)
    var held = 0
    var bytes = 0L
    chunks.collect { chunk ->
      out.write(chunk)
      val total = held + chunk.size
      if (total <= HASH) {
        chunk.copyInto(tail, held)
        held = total
      } else {
        val digested = total - HASH
        val fromTail = minOf(held, digested)
        digest.update(tail, 0, fromTail)
        val fromChunk = digested - fromTail
        digest.update(chunk, 0, fromChunk)
        val kept = held - fromTail
        tail.copyInto(tail, 0, fromTail, held)
        chunk.copyInto(tail, kept, fromChunk, chunk.size)
        held = HASH
      }
      bytes += chunk.size
      progress(bytes)
    }
    out.flush()
    if (bytes < HASH || bytes % ALIGN != HASH.toLong()) throw TxtException(txt(R.string.etcd_snapshot_no_hash, bytes))
    if (!MessageDigest.isEqual(digest.digest(), tail)) throw TxtException(txt(R.string.etcd_snapshot_bad_hash))
    return bytes
  }

  /**
   * Takes a snapshot of the etcd member of [machine], in this order: the device [unlock] (it
   * throws when not confirmed), the place picked by [pick] (null when none was: nothing is asked
   * of the machine), the [call], then [write] into that place. Once the place exists, a failure
   * or a cancellation removes it before this returns, a partial or unchecked snapshot included;
   * when it cannot be removed, [left] is told its name. Returns null when no place was picked.
   */
  suspend fun save(
    machine: String,
    unlock: suspend () -> Unit,
    pick: suspend (String) -> SnapshotSink?,
    call: () -> Flow<ByteArray>,
    progress: (Long) -> Unit = {},
    left: (String) -> Unit = {},
    clock: () -> Instant = Instant::now,
  ): EtcdSnapshotSaved? {
    unlock()
    val name = fileName(machine, clock())
    val sink = pick(name) ?: return null
    var done = false
    try {
      val taken = clock()
      val bytes = withContext(Dispatchers.IO) { sink.open().buffered(BUFFER).use { write(call(), it, progress) } }
      val saved = withContext(Dispatchers.IO) { sink.complete() }
      done = true
      return EtcdSnapshotSaved(bytes, machine, taken, saved)
    } finally {
      if (!done) {
        val gone = withContext(NonCancellable + Dispatchers.IO) { runCatching { sink.discard() }.getOrDefault(false) }
        if (!gone) left(sink.name)
      }
    }
  }
}
