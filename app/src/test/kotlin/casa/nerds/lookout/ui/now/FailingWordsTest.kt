package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EndedRun
import casa.nerds.lookout.kube.PodFailure
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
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
  fun theRunsOfACronJobSayHowTheLastOneFailed() {
    fun told(count: Int, reason: String, last: String? = "2026-12-07T16:31:53Z") = FailingWords.runs(AttentionItem.FailingCronJob("media", "backup", count, reason, last), now).en()
    assertEquals("1 failed run · Crashed · 10 min ago", told(1, "Error"))
    assertEquals("3 failed runs · Killed for memory · last 10 min ago", told(3, "OOMKilled"))
    assertEquals("1 failed run · Cannot pull its image · 10 min ago", told(1, "ImagePullBackOff"))
    assertEquals("a run without a pod left", "2 failed runs · last 10 min ago", told(2, "Failed"))
    assertEquals("no time known", "1 failed run · Crashed", told(1, "Error", null))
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
    assertEquals("Exit 1 after 3 s · 6 restarts", FailingWords.facts(item(), failure())?.en())
    assertEquals("ContainerStatusUnknown after 12 min · 1 restart", FailingWords.facts(item(restarts = 1), failure(EndedRun(137, "ContainerStatusUnknown", Duration.ofMinutes(12))))?.en())
    assertEquals("Exit 2 · 6 restarts", FailingWords.facts(item(), failure(EndedRun(2, null, null)))?.en())
    assertNull(FailingWords.facts(item("ImagePullBackOff", 0), failure(run = null)))
  }

  @Test
  fun aRowOfOneLineSaysTheSameState() = assertEquals("Keeps crashing · 6 restarts", FailingWords.line(item()).en())

  @Test
  fun theErrorIsTheLogsLastLineElseWhatWasSaid() {
    assertEquals(Cause(raw("CUDA error"), Cause.From.LOG), FailingWords.cause(item(), failure(said = "bye"), "CUDA error"))
    assertEquals(Cause(raw("bye"), Cause.From.KUBELET), FailingWords.cause(item(), failure(said = "bye"), null))
    assertNull(FailingWords.cause(item(), failure(), null))
  }

  @Test
  fun aContainerTheKubeletStoppedSaysWhatForAndNotALineOfItsLog() {
    val stopped = item().copy(stop = raw("Stopped by its liveness probe"))
    assertEquals(Cause(raw("Stopped by its liveness probe"), Cause.From.LOOKOUT), FailingWords.cause(stopped, failure(said = "bye"), "listening on :8080"))
    assertEquals("the memory first", "Killed for memory", FailingWords.cause(stopped, failure().copy(memory = raw("Killed for memory")), null)?.text?.en())
    // An image that cannot be pulled now: the stop is of a run before.
    assertEquals(Cause(raw("bye"), Cause.From.KUBELET), FailingWords.cause(stopped.copy(reason = "ErrImagePull"), failure(said = "bye"), null))
  }

  @Test
  fun aContainerKilledForMemorySaysSoAndNotALineOfItsLog() {
    val killed = failure(EndedRun(137, "OOMKilled", Duration.ofMinutes(12)), said = "bye").copy(memory = raw("Killed for memory"))
    assertEquals(Cause(raw("Killed for memory"), Cause.From.LOOKOUT), FailingWords.cause(item(), killed, "listening on :8080"))
    // The error says how it ended: the line under it only for how long it had run.
    assertEquals("Ran 12 min · 1 restart", FailingWords.facts(item(restarts = 1), killed)?.en())
    // An image that cannot be pulled now: the kill is of a run before.
    assertEquals(Cause(raw("bye"), Cause.From.KUBELET), FailingWords.cause(item("ErrImagePull"), killed, null))
    assertEquals("OOMKilled after 12 min · 1 restart", FailingWords.facts(item("ErrImagePull", restarts = 1), killed)?.en())
  }

  @Test
  fun theLogOfARunBeforeIsNotTheErrorOfAnImageThatCannotBePulled() {
    assertEquals(Cause(raw("not found"), Cause.From.KUBELET), FailingWords.cause(item("ErrImagePull"), failure(said = "not found"), "listening on :8080"))
    assertNull(FailingWords.cause(item("ErrImagePull"), failure(), "listening on :8080"))
    // In Lookout's words, a row that tells no more shows it too.
    val read = failure(said = "rpc error: not found").copy(image = raw("Not in its registry"))
    assertEquals(Cause(raw("Not in its registry"), Cause.From.LOOKOUT), FailingWords.cause(item("ErrImagePull"), read, null))
  }
}
