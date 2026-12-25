package casa.nerds.lookout.ui.events

import androidx.compose.runtime.saveable.SaverScope
import casa.nerds.lookout.kube.EventQuery
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.kube.ObjectReference
import org.junit.Assert.assertEquals
import org.junit.Test

class EventFiltersTest {

  @Test
  fun theFiltersComeBackWholeAfterTheProcessEnded() {
    val everything = SaverScope { true }
    val filters = EventFilters(warningsOnly = false, foldRepeats = true, EventQuery(setOf("shop", "db"), setOf("Pod"), emptySet(), "web"), talos = false)
    for (f in listOf(filters, EventFilters())) assertEquals(f, EventFilters.Saver.restore(with(EventFilters.Saver) { everything.save(f)!! }))
  }

  @Test
  fun aSearchFindsTheNormalEventsThatWarningsAloneLeaveOut() {
    fun event(name: String, reason: String, type: String) = KubeEvent(ObjectMeta(name = "$name.1"), ObjectReference(kind = "Pod", name = name, namespace = "shop"), reason, "", type)
    val events = listOf(event("web-1", "Pulled", "Normal"), event("db-0", "BackOff", "Warning"))
    val query = EventQuery(text = "pulled")
    assertEquals(emptyList<String>(), indexOf(events, emptyList(), warningsOnly = true, foldRepeats = true).filter(query).map { it.reason })
    assertEquals(listOf("Pulled"), indexOf(events, emptyList(), warningsOnly = false, foldRepeats = true).filter(query).map { it.reason })
  }
}
