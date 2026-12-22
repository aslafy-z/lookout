package casa.nerds.lookout.ui.events

import androidx.compose.runtime.saveable.SaverScope
import casa.nerds.lookout.kube.EventQuery
import org.junit.Assert.assertEquals
import org.junit.Test

class EventFiltersTest {

  @Test
  fun theFiltersComeBackWholeAfterTheProcessEnded() {
    val everything = SaverScope { true }
    val filters = EventFilters(warningsOnly = false, foldRepeats = true, EventQuery(setOf("shop", "db"), setOf("Pod"), emptySet(), "web"), talos = false)
    for (f in listOf(filters, EventFilters())) assertEquals(f, EventFilters.Saver.restore(with(EventFilters.Saver) { everything.save(f)!! }))
  }
}
