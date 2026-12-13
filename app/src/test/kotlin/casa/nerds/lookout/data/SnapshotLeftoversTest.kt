package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotLeftoversTest {
  private val dir = Files.createTempDirectory("leftovers").toFile().apply { deleteOnExit() }
  private val uri = "content://downloads/document/raw%3A%2Fstorage%2Fetcd-cp-1.db"

  private fun leftovers() = SnapshotLeftovers(dir.resolve("etcd-snapshot-in-flight"))

  @Test
  fun aSaveThatEndsLeavesNothingRecorded() {
    val l = leftovers()
    assertNull(l.recorded())
    l.record(uri)
    assertEquals(uri, l.recorded())
    // Another instance reads what the last process wrote.
    assertEquals(uri, leftovers().recorded())
    l.clear(uri)
    assertNull(leftovers().recorded())
    assertFalse(dir.resolve("etcd-snapshot-in-flight").exists())
  }

  @Test
  fun aNewDocumentReplacesTheRecordedOne() {
    val l = leftovers()
    l.record(uri)
    l.record("$uri-2")
    assertEquals("$uri-2", l.recorded())
    // Clearing a document that is no longer the recorded one leaves the record alone.
    l.clear(uri)
    assertEquals("$uri-2", l.recorded())
  }

  @Test
  fun nothingRecordedTellsNothingAndDeletesNothing() {
    var asked = false
    assertNull(leftovers().sweep(delete = { asked = true; true }, nameOf = { "x" }))
    assertFalse(asked)
  }

  @Test
  fun aLeftoverIsRemovedOnceAndToldWithItsName() {
    leftovers().record(uri)
    val deleted = mutableListOf<String>()
    val told = leftovers().sweep(delete = { deleted += it; true }, nameOf = { "etcd-cp-1-20261213T095802Z.db" })
    assertEquals(listOf(uri), deleted)
    assertEquals("Lookout stopped while it saved an etcd snapshot. The partial file, etcd-cp-1-20261213T095802Z.db, was removed.", told?.en())
    // Removed once; told again at each start until the dialog was shown (a start in the background shows nothing).
    assertNull(leftovers().recorded())
    assertEquals(told?.en(), leftovers().sweep(delete = { fail() }, nameOf = { null })?.en())
    leftovers().shown()
    assertNull(leftovers().sweep(delete = { fail() }, nameOf = { null }))
  }

  @Test
  fun aLeftoverThatCannotBeRemovedSaysWhereItIs() {
    leftovers().record(uri)
    val told = leftovers().sweep(delete = { false }, nameOf = { "etcd-cp-1-20261213T095802Z.db" })
    assertEquals(
      "Lookout stopped while it saved an etcd snapshot, and the partial file could not be removed: delete etcd-cp-1-20261213T095802Z.db yourself, in the place you picked for it. It holds every Secret of the cluster.",
      told?.en(),
    )
    assertNull(leftovers().recorded())
  }

  @Test
  fun aDeleteThatThrowsOrADocumentWithoutANameIsStillTold() {
    leftovers().record(uri)
    val told = leftovers().sweep(delete = { throw SecurityException("no grant") }, nameOf = { null })
    assertTrue(told!!.en().startsWith("Lookout stopped while it saved an etcd snapshot, and the partial file could not be found or removed"))
    leftovers().record(uri)
    assertEquals("Lookout stopped while it saved an etcd snapshot. The partial file was removed.", leftovers().sweep(delete = { true }, nameOf = { throw SecurityException("no grant") })?.en())
  }

  private fun fail(): Boolean = throw AssertionError("asked to delete")
}
