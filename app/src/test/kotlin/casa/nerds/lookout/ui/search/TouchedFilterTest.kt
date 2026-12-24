package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.IndexedObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TouchedFilterTest {
  private val index =
    listOf(
      IndexedObject("Pod", "shop", "web-0", mapOf("app" to "web"), node = "n1"),
      IndexedObject("Pod", "shop", "db-0", mapOf("app" to "db"), node = "n2"),
      IndexedObject("Pod", "media", "web-1", mapOf("app" to "web"), node = "n1"),
      IndexedObject("Service", "shop", "web", mapOf("app" to "web")),
    )

  /** What is touched in [marked], whose `|` is the cursor. */
  private fun touch(marked: String) = searchUiState("c", index, null, marked.replace("|", ""), 50, null, null, talos = false, cursor = marked.indexOf('|')).touched

  private fun values(marked: String) = touch(marked)!!.values.map { it.token to it.count }

  @Test
  fun theOtherValuesAreCountedInWhatTheRestOfTheQueryFinds() {
    assertEquals(listOf("ns:shop" to 2, "ns:media" to 1).toSet(), values("kind:pod ns:sh|op ").toSet())
    assertEquals(3, touch("kind:pod ns:sh|op ")!!.without)
    assertEquals(listOf("kind:pod" to 2, "kind:svc" to 1), values("ki|nd:svc ns:shop"))
    assertEquals(listOf("app=web" to 2, "app=db" to 1), values("ap|p=db ns:shop"))
    assertEquals(setOf("on:n1" to 1, "on:n2" to 1), values("on:|n1 ns:shop").toSet())
  }

  @Test
  fun theFilterIsChangedOrTakenOutWhereItIs() {
    val touched = touch("kind:pod  ns:shop| web")!!
    assertEquals("kind:pod ns:media web ", touched.replaced("ns:media"))
    assertEquals("kind:pod web ", touched.replaced(null))
    assertEquals("", touch("|ns:shop")!!.replaced(null))
    assertEquals("web ", touch("is:fail|ing web")!!.replaced(null))
  }

  @Test
  fun onlyAFilterTheCursorIsInIsTouched() {
    // At the end one types more; a word of a name, a filter left out or of another shape is text.
    for (other in listOf("ns:shop|", "ns:shop |", "ns:shop w|eb", "ns:a| web ns:b", "deploy/w|eb ns:shop", "-n sh|op web", "is:ta|los links", "n|s: web")) assertNull(other, touch(other))
    assertNull(searchUiState("c", index, null, "ns:shop web", 50, null, null, talos = false).touched)
  }
}
