package casa.nerds.lookout.ui.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirstRunStepTest {
  @Test
  fun theWaysInGoBackToTheWelcomeUntilAClusterIsAdded() {
    assertEquals(FirstRunStep.WELCOME, FirstRunStep.SOURCE.back(added = false))
    assertEquals(FirstRunStep.ADDED, FirstRunStep.SOURCE.back(added = true))
    assertEquals(FirstRunStep.SOURCE, FirstRunStep.FOUND.back(added = true))
  }

  @Test
  fun theFirstAndTheLastPageLeaveBackToTheSystem() {
    for (added in listOf(false, true)) {
      assertNull(FirstRunStep.WELCOME.back(added))
      assertNull(FirstRunStep.ADDED.back(added))
    }
  }
}
