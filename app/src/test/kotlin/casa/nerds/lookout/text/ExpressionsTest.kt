package casa.nerds.lookout.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpressionsTest {
  /** Java's engine doubles its time for each letter here: 60 of them would outlive the test. */
  @Test(timeout = 10_000)
  fun noExpressionHoldsTheThread() {
    val heavy = checkNotNull(Expressions.of("(\\w+ ?)+:"))
    assertFalse(heavy.matcher("a".repeat(60)).find())
    assertFalse(heavy.matcher("a".repeat(20_000)).find())
    assertTrue(heavy.matcher("a".repeat(60) + ":").find())
  }

  @Test
  fun whatRe2DoesNotReadIsNoExpression() {
    listOf("(", "[", "(?=a)", "(a)\\1", "a{2000}").forEach { assertNull(it, Expressions.of(it)) }
    listOf("", "a|b", "^\\d+ms$", "(?i)error").forEach { assertNotNull(it, Expressions.of(it)) }
  }

  @Test
  fun theCaseCountsUnlessTold() {
    assertEquals(listOf(false, true), listOf(false, true).map { Expressions.of("erreur é", ignoreCase = it)!!.matcher("ERREUR É").find() })
  }
}
