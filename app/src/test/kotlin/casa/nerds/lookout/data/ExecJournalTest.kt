package casa.nerds.lookout.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ExecJournalTest {

  private fun record(id: Int, commands: List<ExecCommand> = emptyList()) =
    ExecRecord("s$id", startedAt = id.toLong(), cluster = "lab", namespace = "media", pod = "web-1", container = "app", argv = listOf("sh", "-c"), mode = ExecRecord.MODE_LINE, commands = commands)

  @Test
  fun keepsTheNewest200Sessions() = runTest {
    var stored = (1..ExecJournal.CAP).map(::record)
    val journal = ExecJournal({ stored }, { stored = it })
    journal.put(record(201))
    journal.put(record(202))
    assertEquals(200, stored.size)
    assertEquals("s3", stored.first().id)
    assertEquals("s202", stored.last().id)
    assertEquals(stored, journal.all())
  }

  @Test
  fun aSessionWrittenAgainKeepsItsPlace() {
    val records = listOf(record(1), record(2), record(3))
    val updated = record(2, listOf(ExecCommand("ls", exit = 0)))
    assertEquals(listOf(record(1), updated, record(3)), ExecJournal.keep(records, updated))
    assertEquals(listOf(updated, record(3)), ExecJournal.keep(records, updated, cap = 2))
  }

  @Test
  fun readsWhatWasStoredOnlyOnce() = runTest {
    var loads = 0
    var stored = listOf(record(1))
    val journal = ExecJournal({ loads++; stored }, { stored = it })
    journal.put(record(2))
    journal.put(record(3))
    assertEquals(3, journal.all().size)
    assertEquals(1, loads)
  }
}
