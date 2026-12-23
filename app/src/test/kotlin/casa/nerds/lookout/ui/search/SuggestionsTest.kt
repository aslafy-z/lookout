package casa.nerds.lookout.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SuggestionsTest {

  private fun bar(query: String, completions: List<String> = emptyList()) = suggestions(query, completions, talos = true, pools = true)

  @Test
  fun aFilterReplacesTheWordThatStartsIt() {
    assertEquals("kind:", pick("kin", "kind:"))
    assertEquals("ns:", pick("ns", "ns:"))
    assertEquals("ns:monitoring kind:", pick("ns:monitoring kin", "kind:"))
    assertEquals("is:failing ", pick("is", "is:failing"))
    assertEquals("app=", pick("ap", "app="))
    // A keyboard may capitalize the first letter.
    assertEquals("kind:", pick("Ki", "kind:"))
  }

  @Test
  fun aFilterGoesAfterAWordItDoesNotStart() {
    assertEquals("nginx ns:", pick("nginx", "ns:"))
    assertEquals("nginx ns:", pick("nginx ", "ns:"))
    assertEquals("kind:", pick("", "kind:"))
    assertEquals("nginx is:failing ", pick("nginx", "is:failing"))
  }

  @Test
  fun aValueReplacesTheWholeToken() {
    assertEquals("ns:monitoring ", pick("ns:mon", "ns:monitoring"))
    assertEquals("kind:pod ns:monitoring ", pick("kind:pod ns:mon", "ns:monitoring"))
    assertEquals("kind:pod ", pick("kind:po", "kind:pod"))
    assertEquals("is:talos kind:staticpods ", pick("is:talos kind:sta", "kind:staticpods"))
    // A value may hold a colon of its own: the whole word is replaced.
    assertEquals("kind:pod on:node:a ", pick("kind:pod on:node", "on:node:a"))
  }

  @Test
  fun theFilterTypedGoesFirst() {
    assertEquals("kind:", bar("k").first())
    assertEquals("kind:", bar("ki").first())
    assertEquals("ns:", bar("n").first())
    assertEquals("on:", bar("o").first())
    assertEquals("pool:", bar("p").first())
    assertEquals(listOf("is:talos", "is:kubernetes", "is:failing"), bar("is").take(3))
    assertEquals("ns:", bar("kind:pod n").first())
  }

  @Test
  fun theOtherFiltersFollowInTheirOrder() {
    assertEquals(listOf("ns:", "kind:", "on:", "pool:", "is:failing", "app="), bar("n"))
    assertEquals(listOf("kind:", "ns:", "on:", "pool:", "is:failing", "app="), bar(""))
    assertEquals(listOf("kind:", "ns:", "on:", "pool:", "is:failing", "app="), bar("nginx"))
  }

  @Test
  fun filtersAlreadyInTheQueryOrUnavailableAreLeftOut() {
    assertEquals(listOf("kind:", "on:", "is:failing", "app="), bar("ns:media "))
    assertEquals(listOf("ns:", "kind:", "on:", "is:failing", "app="), suggestions("n", emptyList(), talos = false, pools = false))
  }

  @Test
  fun aPoolAndWhatFindsNothingInItAreNotOfferedTogether() {
    assertEquals(listOf("kind:", "app="), bar("pool:arm64 "))
    for (q in listOf("ns:media ", "on:node-a ", "is:failing ")) assertFalse(q, "pool:" in bar(q))
    assertEquals(listOf("pool:", "ns:", "on:", "is:failing", "app="), bar("kind:node p"))
  }

  @Test
  fun theTwoSidesAreOfferedWhereResultsMixThem() {
    fun mixed(query: String, talos: Boolean = true) = suggestions(query, emptyList(), talos, pools = false, mixed = true)
    assertEquals(listOf("kind:", "is:talos", "is:kubernetes", "ns:", "on:", "is:failing", "app="), mixed("service"))
    assertEquals("service is:talos ", pick("service", "is:talos"))
    // One of them in the query, or a cluster without Talos: neither.
    assertEquals(listOf("kind:", "ns:", "on:", "is:failing", "app="), mixed("service is:kubernetes "))
    assertEquals("only the name of a type is left to say", listOf("kind:"), mixed("service is:talos "))
    assertEquals(listOf("kind:", "ns:", "on:", "is:failing", "app="), mixed("service", talos = false))
    assertEquals("is:failing", suggestions("is", emptyList(), talos = false, pools = false).first())
  }

  @Test
  fun completionsOfTheWordComeAlone() {
    assertEquals(listOf("ns:media", "ns:monitoring"), bar("ns:m", listOf("ns:media", "ns:monitoring")))
  }

  @Test
  fun aFilterTypedCapitalizedOrAfterATabIsKnown() {
    // Keyboards capitalize the first letter: `Kind:pod` already holds the kind filter.
    assertFalse("kind:" in suggestions("Kind:pod ", emptyList(), talos = false, pools = false))
    assertEquals("nginx\tkind:", pick("nginx\tki", "kind:"))
  }
}
