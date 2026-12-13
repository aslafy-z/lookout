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
    assertEquals("talos:staticpods ", pick("kind:sta", "talos:staticpods"))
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
    assertEquals("is:failing", bar("is").first())
    assertEquals("talos:", bar("ta").first())
    assertEquals("ns:", bar("kind:pod n").first())
  }

  @Test
  fun theOtherFiltersFollowInTheirOrder() {
    assertEquals(listOf("ns:", "kind:", "talos:", "on:", "pool:", "is:failing", "app="), bar("n"))
    assertEquals(listOf("kind:", "talos:", "ns:", "on:", "pool:", "is:failing", "app="), bar(""))
    assertEquals(listOf("kind:", "talos:", "ns:", "on:", "pool:", "is:failing", "app="), bar("nginx"))
  }

  @Test
  fun filtersAlreadyInTheQueryOrUnavailableAreLeftOut() {
    assertEquals(listOf("kind:", "talos:", "on:", "pool:", "is:failing", "app="), bar("ns:media "))
    assertEquals(listOf("ns:", "kind:", "on:", "is:failing", "app="), suggestions("n", emptyList(), talos = false, pools = false))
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
