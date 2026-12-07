package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.store.StoredCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshScheduleTest {
  private val lab = StoredCluster("f1", "lab", "https://10.0.0.1:6443", null)
  private val prod = StoredCluster("f2", "prod", "https://10.0.0.2:6443", null)
  private val edge = StoredCluster("f2", "edge", "https://10.0.0.3:6443", null)
  private val stored = listOf(lab, prod, edge)
  private val half = 30 * 60_000L

  @Test
  fun aJobOnlyWhileAWidgetIsThereAndTheRefreshIsOn() {
    assertNull(RefreshSchedule.job(0, RefreshInterval.MIN_30, unmeteredOnly = false))
    assertNull(RefreshSchedule.job(2, RefreshInterval.OFF, unmeteredOnly = false))
    assertEquals(RefreshJob(half, unmeteredOnly = true), RefreshSchedule.job(1, RefreshInterval.MIN_30, unmeteredOnly = true))
    assertEquals(15 * 60_000L, RefreshSchedule.job(1, RefreshInterval.MIN_15, unmeteredOnly = false)!!.intervalMs)
  }

  @Test
  fun anIntervalNotOfferedFallsBackToHalfAnHour() {
    assertEquals(RefreshInterval.MIN_30, RefreshInterval.of(null))
    assertEquals(RefreshInterval.MIN_30, RefreshInterval.of(7))
    assertEquals(RefreshInterval.HOURS_2, RefreshInterval.of(120))
    assertEquals(RefreshInterval.OFF, RefreshInterval.of(0))
  }

  @Test
  fun aClusterThatWorksIsReadOnEveryRun() {
    assertTrue(RefreshSchedule.due(null, NOW, half))
    assertTrue(RefreshSchedule.due(ReadStatus(triedAt = NOW - 1_000), NOW, half))
  }

  @Test
  fun failuresBackOffTwiceAsLongEachTimeUpToFourHours() {
    assertEquals(half, RefreshSchedule.backoff(1, ReadTrouble.UNREACHABLE, half))
    assertEquals(2 * half, RefreshSchedule.backoff(2, ReadTrouble.UNREACHABLE, half))
    assertEquals(4 * half, RefreshSchedule.backoff(3, ReadTrouble.UNREACHABLE, half))
    assertEquals(RefreshSchedule.MAX_BACKOFF, RefreshSchedule.backoff(30, ReadTrouble.UNREACHABLE, half))
    val twoHours = 2 * 60 * 60_000L
    assertEquals(2 * twoHours, RefreshSchedule.backoff(3, ReadTrouble.UNREACHABLE, twoHours))
  }

  @Test
  fun aRunSkipsAClusterThatFailsUntilItsWaitIsOver() {
    val twice = ReadStatus(triedAt = NOW - half, failures = 2, trouble = ReadTrouble.UNREACHABLE)
    assertFalse(RefreshSchedule.due(twice, NOW, half))
    assertTrue(RefreshSchedule.due(twice, NOW + half, half))
    // A run that comes a little early still reads.
    assertTrue(RefreshSchedule.due(twice.copy(triedAt = NOW - 2 * half + 60_000), NOW, half))
  }

  @Test
  fun aSignInWaitsTheLongest() {
    val signIn = ReadStatus(triedAt = NOW - half, failures = 1, trouble = ReadTrouble.SIGN_IN)
    assertFalse(RefreshSchedule.due(signIn, NOW, half))
    assertTrue(RefreshSchedule.due(signIn, NOW - half + RefreshSchedule.MAX_BACKOFF, half))
  }

  @Test
  fun refusedCredentialsWaitTheLongestToo() {
    assertEquals(RefreshSchedule.MAX_BACKOFF, RefreshSchedule.backoff(1, ReadTrouble.CREDENTIALS, half))
    assertEquals(half, RefreshSchedule.backoff(1, ReadTrouble.OFFLINE, half))
    assertEquals(half, RefreshSchedule.backoff(1, ReadTrouble.CERTIFICATE, half))
  }

  @Test
  fun aWidgetSaysTheKindNowGivesInFewerWords() {
    assertEquals(ReadTrouble.OFFLINE, ReadTrouble.of(FailureKind.OFFLINE))
    assertEquals(ReadTrouble.UNREACHABLE, ReadTrouble.of(FailureKind.NO_NAME))
    assertEquals(ReadTrouble.UNREACHABLE, ReadTrouble.of(FailureKind.SERVER))
    assertEquals(ReadTrouble.SIGN_IN, ReadTrouble.of(FailureKind.SIGN_IN))
    assertEquals(ReadTrouble.CREDENTIALS, ReadTrouble.of(FailureKind.CERTIFICATE_ENDED))
    assertEquals(ReadTrouble.CREDENTIALS, ReadTrouble.of(FailureKind.CREDENTIALS))
    assertEquals(ReadTrouble.CERTIFICATE, ReadTrouble.of(FailureKind.WRONG_NAME))
    assertEquals(ReadTrouble.FORBIDDEN, ReadTrouble.of(FailureKind.FORBIDDEN))
  }

  @Test
  fun aReadThatWorksClearsTheFailures() {
    val failed = RefreshSchedule.after(null, NOW, ReadTrouble.UNREACHABLE)
    assertEquals(ReadStatus(NOW, 1, ReadTrouble.UNREACHABLE), failed)
    assertEquals(ReadStatus(NOW + 1, 2, ReadTrouble.UNREACHABLE), RefreshSchedule.after(failed, NOW + 1, ReadTrouble.UNREACHABLE))
    assertEquals(ReadStatus(NOW + 2), RefreshSchedule.after(failed, NOW + 2, null))
  }

  @Test
  fun everyClusterAWidgetNamesIsReadOnce() {
    val widgets = listOf(WidgetClusters.InUse, WidgetClusters.Chosen(setOf(edge.key, lab.key)), WidgetClusters.InUse)
    assertEquals(listOf(prod, lab, edge), RefreshSchedule.clusters(widgets, stored, selected = prod))
    assertEquals(listOf(prod, lab, edge), RefreshSchedule.clusters(listOf(WidgetClusters.All), stored, selected = prod))
    assertEquals(emptyList<StoredCluster>(), RefreshSchedule.clusters(listOf(WidgetClusters.InUse), stored, selected = null))
  }

  @Test
  fun theChoiceOfClustersSurvivesItsStorage() {
    for (choice in listOf(WidgetClusters.InUse, WidgetClusters.All, WidgetClusters.Chosen(setOf(lab.key, edge.key)))) assertEquals(choice, WidgetClusters.of(choice.stored))
    assertEquals(WidgetClusters.InUse, WidgetClusters.of(null))
    assertEquals(WidgetClusters.InUse, WidgetClusters.of(""))
    // A chosen cluster that is gone is left out.
    assertEquals(listOf(lab), WidgetClusters.Chosen(setOf(lab.key, "f9/gone")).resolve(stored, prod))
  }

  private companion object {
    const val NOW = 1_765_100_000_000L
  }
}
