package casa.nerds.lookout.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryStepsTest {

  private val steps = QuerySteps()

  @Test
  fun backGivesTheReplacedQueriesAgainLastFirst() {
    steps.ask("pool:arm64")
    steps.narrow("on:node-a ")
    steps.narrow("ns:shop ")
    assertTrue(steps.back())
    assertEquals("on:node-a ", steps.query.value)
    assertTrue(steps.back())
    assertEquals("pool:arm64", steps.query.value)
    assertFalse(steps.back())
    assertEquals("pool:arm64", steps.query.value)
  }

  @Test
  fun typingIsNoStep() {
    steps.ask("pool:arm64")
    steps.narrow("on:node-a ")
    steps.ask("on:node-a web")
    assertTrue(steps.back())
    assertEquals("pool:arm64", steps.query.value)
  }

  @Test
  fun anEmptiedFieldForgetsThem() {
    steps.ask("pool:arm64")
    steps.narrow("on:node-a ")
    steps.ask("")
    assertFalse(steps.back())
    assertEquals("", steps.query.value)
  }
}
