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

  /** The filters that empty [q]: each with the values near its own, and what is found without it. */
  private fun emptied(q: String, all: List<IndexedObject> = index) =
    searchUiState("c", all, null, q, 50, null, null, talos = false).emptied.map { f -> Triple(f.token, f.values.map { it.token to it.count }, f.without) }

  @Test
  fun aSearchThatFindsNothingSaysWhichFilterEmptiesIt() {
    val none = emptyList<Pair<String, Int>>()
    assertEquals(listOf(Triple("ns:media", none, 1)), emptied("db ns:media "))
    assertEquals("typed to its last letter", listOf(Triple("ns:media", none, 1)), emptied("db ns:media"))
    assertEquals(listOf(Triple("on:n1", none, 1)), emptied("on:n1 db kind:pod "))
    assertEquals(listOf(Triple("is:failing", none, 3)), emptied("web is:failing "))
    assertEquals(listOf(Triple("app=db", none, 3)), emptied("web app=db "))
    assertEquals("either gives something", listOf("ns:media", "kind:svc"), emptied("web ns:media kind:svc ").map { it.first })
    assertEquals("neither does alone", emptyList<Any>(), emptied("db ns:media kind:svc "))
    listOf("web", "web ns:shop ", "zzz", "zzz ns:shop ", "").forEach { assertEquals(it, emptyList<Any>(), emptied(it)) }
  }

  @Test
  fun aValueTheClusterDoesNotHaveIsGivenTheClosestOnes() {
    assertEquals(listOf(Triple("ns:shpo", listOf("ns:shop" to 1), 1)), emptied("db ns:shpo "))
    assertEquals("alone, the rest is everything", listOf(Triple("ns:shpo", listOf("ns:shop" to 3), 0)), emptied("ns:shpo "))
    assertEquals("a part of its name", listOf(Triple("ns:sho", listOf("ns:shop" to 1), 1)), emptied("db ns:sho "))
    assertEquals(listOf(Triple("kind:servce", listOf("kind:svc" to 1), 3)), emptied("web kind:servce "))
    assertEquals("nothing of what the rest finds is there", emptyList<Any>(), emptied("zzz ns:shpo "))
    val typo = searchUiState("c", index, null, "db ns:shpo ", 50, null, null, talos = false).emptied.single()
    assertEquals("db ns:shop ", typo.replaced(typo.values.single().token))
    assertEquals("db ", typo.replaced(null))
  }

  @Test
  fun onlyAFilterTheCursorIsInIsTouched() {
    // At the end one types more; a word of a name, a filter left out or of another shape is text.
    for (other in listOf("ns:shop|", "ns:shop |", "ns:shop w|eb", "ns:a| web ns:b", "deploy/w|eb ns:shop", "-n sh|op web", "is:ta|los links", "n|s: web")) assertNull(other, touch(other))
    assertNull(searchUiState("c", index, null, "ns:shop web", 50, null, null, talos = false).touched)
  }
}
