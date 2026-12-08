package casa.nerds.lookout.navigation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkInboxTest {

  @Test
  fun theSameLinkSentAgainReachesTheScreenAgain() = runTest {
    val inbox = LinkInbox()
    val seen = mutableListOf<String>()
    // The screen collects on the main thread: between two links it may not run at all.
    backgroundScope.launch(StandardTestDispatcher(testScheduler)) { inbox.pending.filterNotNull().collect { seen += it.text } }
    inbox.send("lookout://alerts")
    runCurrent()
    inbox.done(inbox.pending.value!!)
    inbox.send("lookout://alerts")
    runCurrent()
    assertEquals(listOf("lookout://alerts", "lookout://alerts"), seen)
  }

  @Test
  fun aLinkDoneLeavesTheOneThatCameAfterIt() {
    val inbox = LinkInbox()
    inbox.send("lookout://alerts")
    val first = inbox.pending.value!!
    inbox.send("lookout://alerts")
    inbox.done(first)
    assertEquals("lookout://alerts", inbox.pending.value?.text)
    inbox.done(inbox.pending.value!!)
    assertNull(inbox.pending.value)
  }
}
