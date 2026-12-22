package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EndedRun
import casa.nerds.lookout.kube.PodFailure
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FailingWordsTest {
  private val now = Instant.parse("2026-12-07T16:41:53Z")

  private fun item(reason: String = "CrashLoopBackOff", restarts: Int = 6) = AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", "ml"), reason, restarts, emptyList())

  private fun failure(run: EndedRun? = EndedRun(1, null, Duration.ofSeconds(3)), retryAt: Instant? = null, said: String? = null) = PodFailure(run, retryAt, said, hasLog = true)

  @Test
  fun aCrashLoopKeepsOneStateFromOnePollToTheNext() {
    for (reason in listOf("CrashLoopBackOff", "Error", "OOMKilled")) assertEquals(reason, "Keeps crashing", FailingWords.state(item(reason)).en())
    assertEquals("Crashed", FailingWords.state(item("Error", restarts = 0)).en())
    // An init container's restarts are not counted.
    assertEquals("Keeps crashing", FailingWords.state(item(restarts = 0)).en())
  }

  @Test
  fun aContainerThatCannotStartSaysWhich() {
    assertEquals("Cannot pull its image", FailingWords.state(item("ErrImagePull", 0)).en())
    assertEquals("Cannot start a container", FailingWords.state(item("CreateContainerConfigError", 0)).en())
  }

  @Test
  fun theNextTryIsToldInMinutesAndLeavesOnceItsTimeIsPast() {
    fun told(seconds: Long) = FailingWords.headline(item(), failure(retryAt = now.plusSeconds(seconds)), now).en()
    assertEquals("Keeps crashing · next try within 5 min", told(290))
    assertEquals("Keeps crashing · next try within 1 min", told(60))
    assertEquals("Keeps crashing · next try within 1 min", told(20))
    assertEquals("Keeps crashing · next try within 2 min", told(61))
    assertEquals("Keeps crashing", told(0))
    assertEquals("Keeps crashing", told(-30))
  }

  @Test
  fun theFactsLeaveOutWhatIsNotKnown() {
    assertEquals("Exit 1 after 3 s · 6 restarts · Deployment in media", FailingWords.facts(item(), failure()).en())
    assertEquals("OOMKilled after 12 min · 1 restart · Deployment in media", FailingWords.facts(item(restarts = 1), failure(EndedRun(137, "OOMKilled", Duration.ofMinutes(12)))).en())
    assertEquals("Exit 2 · 6 restarts · Deployment in media", FailingWords.facts(item(), failure(EndedRun(2, null, null))).en())
    assertEquals("Deployment in media", FailingWords.facts(item("ImagePullBackOff", 0), failure(run = null)).en())
  }

  @Test
  fun aRowOfOneLineSaysTheSameState() = assertEquals("Keeps crashing · 6 restarts · Deployment in media", FailingWords.line(item()).en())

  @Test
  fun theErrorIsTheLogsLastLineElseWhatWasSaid() {
    assertEquals(Cause("CUDA error", fromLog = true), FailingWords.cause(item(), failure(said = "bye"), "CUDA error"))
    assertEquals(Cause("bye", fromLog = false), FailingWords.cause(item(), failure(said = "bye"), null))
    assertNull(FailingWords.cause(item(), failure(), null))
  }

  @Test
  fun theLogOfARunBeforeIsNotTheErrorOfAnImageThatCannotBePulled() {
    assertEquals(Cause("not found", fromLog = false), FailingWords.cause(item("ErrImagePull"), failure(said = "not found"), "listening on :8080"))
    assertNull(FailingWords.cause(item("ErrImagePull"), failure(), "listening on :8080"))
  }
}
