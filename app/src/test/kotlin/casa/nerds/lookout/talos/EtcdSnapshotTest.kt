package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EtcdSnapshotTest {
  /** A database of [pages] pages of 512 bytes with its SHA-256 appended, as etcd streams it. */
  private fun snapshot(pages: Int = 9): ByteArray {
    val db = ByteArray(pages * 512) { (it * 31 + 7).toByte() }
    return db + MessageDigest.getInstance("SHA-256").digest(db)
  }

  private fun chunked(bytes: ByteArray, size: Int): Flow<ByteArray> = flowOf(*(bytes.indices step size).map { bytes.copyOfRange(it, minOf(it + size, bytes.size)) }.toTypedArray())

  /** A picked document held in memory: what was written, whether it was opened, closed, completed, removed. */
  private class Doc(private val removable: Boolean = true) : SnapshotSink {
    val out = object : ByteArrayOutputStream() {
      override fun close() {
        closed = true
      }
    }
    var opened = false
    var closed = false
    var completed = false
    var discarded = false

    override val name = "picked.db"

    override fun open(): OutputStream {
      opened = true
      return out
    }

    override fun complete(): String {
      completed = true
      return name
    }

    override fun discard(): Boolean {
      discarded = true
      return removable
    }
  }

  private val at = Instant.parse("2026-12-13T09:58:02Z")

  @Test
  fun theNameTellsTheMachineAndTheTimeInUtc() {
    assertEquals("etcd-cp-1-20261213T095802Z.db", EtcdSnapshots.fileName("cp-1", at))
    // A name never leaves the directory it is offered in.
    assertEquals("etcd-_x_y-20261213T095802Z.db", EtcdSnapshots.fileName("../x/y", at))
    assertEquals("etcd-machine-20261213T095802Z.db", EtcdSnapshots.fileName("", at))
  }

  @Test
  fun theStreamIsWrittenAsItComesAndItsHashChecked() = runBlocking {
    val whole = snapshot()
    // Chunks that cut the hash in every way: smaller than it, across it, one byte at a time.
    for (size in listOf(1, 7, 31, 32, 33, 500, 4096, whole.size)) {
      val out = ByteArrayOutputStream()
      val told = mutableListOf<Long>()
      val bytes = EtcdSnapshots.write(chunked(whole, size), out) { told += it }
      assertEquals(whole.size.toLong(), bytes)
      assertArrayEquals(whole, out.toByteArray())
      assertEquals(whole.size.toLong(), told.last())
      assertEquals(told.sorted(), told)
    }
  }

  @Test
  fun aSnapshotWithoutItsHashOrWithAWrongOneFails() = runBlocking {
    val whole = snapshot()
    val noHash = whole.copyOf(whole.size - 32)
    val e = runCatching { EtcdSnapshots.write(flowOf(noHash), ByteArrayOutputStream()) }.exceptionOrNull()!!
    assertEquals("The machine sent 4608 bytes without the checksum etcd ends a snapshot with: it is not complete.", e.en())
    val cut = whole.copyOf(whole.size - 512)
    assertTrue(runCatching { EtcdSnapshots.write(flowOf(cut), ByteArrayOutputStream()) }.isFailure)
    val flipped = whole.copyOf().also { it[100] = (it[100] + 1).toByte() }
    val bad = runCatching { EtcdSnapshots.write(chunked(flipped, 100), ByteArrayOutputStream()) }.exceptionOrNull()!!
    assertEquals("The snapshot does not match the checksum etcd sent with it: it was damaged on its way.", bad.en())
    assertTrue(runCatching { EtcdSnapshots.write(flowOf(), ByteArrayOutputStream()) }.isFailure)
  }

  @Test
  fun aSavedSnapshotStaysWhereItWasPickedWithItsSizeMachineAndTime() = runBlocking {
    val whole = snapshot()
    val doc = Doc()
    val steps = mutableListOf<String>()
    val saved =
      EtcdSnapshots.save(
        "cp-1",
        unlock = { steps += "unlock" },
        pick = { name ->
          steps += "pick $name"
          doc
        },
        call = {
          steps += "call"
          chunked(whole, 1000)
        },
        clock = { at },
      )!!
    assertEquals(listOf("unlock", "pick etcd-cp-1-20261213T095802Z.db", "call"), steps)
    assertEquals(EtcdSnapshotSaved(whole.size.toLong(), "cp-1", at, "picked.db"), saved)
    assertArrayEquals(whole, doc.out.toByteArray())
    assertTrue(doc.closed)
    assertTrue(doc.completed)
    assertFalse(doc.discarded)
  }

  @Test
  fun nothingIsPickedNorAskedWithoutTheUnlock() = runBlocking {
    var picked = false
    var called = false
    val e =
      runCatching {
          EtcdSnapshots.save("cp-1", unlock = { throw IllegalStateException("not confirmed") }, pick = { picked = true; Doc() }, call = { called = true; flowOf() })
        }
        .exceptionOrNull()
    assertEquals("not confirmed", e?.message)
    assertFalse(picked)
    assertFalse(called)
  }

  @Test
  fun noPlacePickedAsksNothingOfTheMachine() = runBlocking {
    var called = false
    assertNull(EtcdSnapshots.save("cp-1", unlock = {}, pick = { null }, call = { called = true; flowOf() }))
    assertFalse(called)
  }

  @Test
  fun aFailedStreamRemovesThePartialFile() = runBlocking {
    val doc = Doc()
    val e =
      runCatching {
          EtcdSnapshots.save("cp-1", unlock = {}, pick = { doc }, call = {
            flow {
              emit(ByteArray(4096))
              throw IOException("stream reset")
            }
          })
        }
        .exceptionOrNull()
    assertEquals("stream reset", e?.message)
    assertTrue(doc.opened)
    assertTrue(doc.discarded)
  }

  @Test
  fun aSnapshotThatFailsItsCheckIsRemoved() = runBlocking {
    val doc = Doc()
    val flipped = snapshot().also { it[0] = (it[0] + 1).toByte() }
    assertTrue(runCatching { EtcdSnapshots.save("cp-1", unlock = {}, pick = { doc }, call = { flowOf(flipped) }) }.isFailure)
    assertTrue(doc.discarded)
  }

  @Test
  fun aPlaceThatCannotBeWrittenIsRemoved() = runBlocking {
    val doc =
      object : SnapshotSink {
        var discarded = false
        override val name = "picked.db"

        override fun open(): OutputStream =
          object : OutputStream() {
            override fun write(b: Int) = throw IOException("no space left")
          }

        override fun complete() = name

        override fun discard(): Boolean {
          discarded = true
          return true
        }
      }
    assertTrue(runCatching { EtcdSnapshots.save("cp-1", unlock = {}, pick = { doc }, call = { flowOf(ByteArray(100_000)) }) }.isFailure)
    assertTrue(doc.discarded)
  }

  @Test
  fun aCancelledSaveRemovesThePartialFile() = runBlocking {
    val doc = Doc()
    val started = CompletableDeferred<Unit>()
    val save = async {
      EtcdSnapshots.save("cp-1", unlock = {}, pick = { doc }, call = {
        flow {
          emit(ByteArray(4096))
          started.complete(Unit)
          awaitCancellation()
        }
      })
    }
    withTimeout(5_000) { started.await() }
    save.cancelAndJoin()
    assertTrue(save.isCancelled)
    assertTrue(doc.discarded)
    assertTrue(doc.closed)
  }

  @Test
  fun aDiscardThatFailsDoesNotHideWhyTheSaveFailed() = runBlocking {
    val doc =
      object : SnapshotSink {
        override val name = "picked.db"

        override fun open(): OutputStream = ByteArrayOutputStream()

        override fun complete() = name

        override fun discard(): Boolean = throw IllegalStateException("already gone")
      }
    val left = mutableListOf<String>()
    try {
      EtcdSnapshots.save("cp-1", unlock = {}, pick = { doc }, call = { flow { throw IOException("stream reset") } }, left = { left += it })
      fail("saved")
    } catch (e: IOException) {
      assertEquals("stream reset", e.message)
    }
    // A delete that throws left the file where it was: the person is told which one.
    assertEquals(listOf("picked.db"), left)
  }

  @Test
  fun aPartialFileThatStaysIsNamedForThePersonToDelete() = runBlocking {
    val doc = Doc(removable = false)
    val left = mutableListOf<String>()
    assertTrue(runCatching { EtcdSnapshots.save("cp-1", unlock = {}, pick = { doc }, call = { flow { throw IOException("stream reset") } }, left = { left += it }) }.isFailure)
    assertTrue(doc.discarded)
    assertFalse(doc.completed)
    assertEquals(listOf("picked.db"), left)
    assertEquals("The partial file could not be removed: delete picked.db yourself.", EtcdSnapshots.leftBehind("picked.db").en())
  }

  @Test
  fun aRemovedPartialFileIsNotReported() = runBlocking {
    val left = mutableListOf<String>()
    assertTrue(runCatching { EtcdSnapshots.save("cp-1", unlock = {}, pick = { Doc() }, call = { flow { throw IOException("stream reset") } }, left = { left += it }) }.isFailure)
    assertTrue(left.isEmpty())
  }
}
