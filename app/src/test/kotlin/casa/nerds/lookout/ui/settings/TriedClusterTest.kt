package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class TriedClusterTest {

  private val since = 1_000L

  private val refused = ReadFailure(FailureKind.CLIENT_REFUSED, raw("refused"), raw("refused"))

  @Test
  fun onlyAnAnswerReadSinceTheTryIsOne() {
    assertEquals(TryState.TRYING, tried(Loaded<String>(), since))
    assertEquals(TryState.ANSWERS, tried(Loaded("v1.34.1", fetchedAt = 1_200), since))
    // What the credentials before gave says nothing of the new ones.
    assertEquals(TryState.TRYING, tried(Loaded("v1.34.1", fetchedAt = 900), since))
  }

  @Test
  fun aFailureIsToldOverTheValueKeptFromBefore() {
    assertEquals(TryState.FAILED, tried(Loaded("v1.34.1", fetchedAt = 900, error = refused), since))
    assertEquals(TryState.FAILED, tried(Loaded("v1.34.1", fetchedAt = 1_200, error = refused), since))
    // While it is asked again, the failure before is no answer.
    assertEquals(TryState.TRYING, tried(Loaded<String>(error = refused, refreshing = true), since))
  }
}
