package casa.nerds.lookout.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ListPollTest {
  @Test
  fun aLongerListIsReadLessOften() {
    val seconds = listOf(null, 0, 1_999, 2_000, 4_999, 5_000, 20_000).map { ListPoll.of(it, ListPoll.PODS) / 1_000 }
    assertEquals(listOf(30L, 30L, 30L, 60L, 60L, 120L, 120L), seconds)
    assertEquals(60_000L, ListPoll.of(100, ListPoll.APPS))
  }
}
