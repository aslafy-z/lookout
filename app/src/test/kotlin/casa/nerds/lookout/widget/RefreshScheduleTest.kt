package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.store.StoredCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
  fun contentThatMissedItsReadsIsOld() {
    val hour = 60 * 60_000L
    // No network or a low battery: no run at all, so no failure either.
    assertTrue(RefreshSchedule.old(NOW - 7 * hour, NOW, RefreshInterval.MIN_30))
    assertTrue(RefreshSchedule.old(NOW - 7 * hour, NOW, RefreshInterval.HOURS_2))
    // A night of late runs is no reason to doubt it.
    assertFalse(RefreshSchedule.old(NOW - 5 * hour, NOW, RefreshInterval.MIN_15))
    // Nothing is missed with the refresh off, nor by a cluster never read.
    assertFalse(RefreshSchedule.old(NOW - 48 * hour, NOW, RefreshInterval.OFF))
    assertFalse(RefreshSchedule.old(null, NOW, RefreshInterval.MIN_30))
  }

  @Test
  fun theWidgetIsDrawnAgainWithoutANetworkBeforeItsContentIsLongOld() {
    val period = Regex("""updatePeriodMillis="(\d+)"""").find(File("src/main/res/xml/now_widget_info.xml").readText())!!.groupValues[1].toLong()
    // Android draws no more often than every half hour, and never with 0.
    assertTrue("$period", period in 30 * 60_000L..RefreshSchedule.OLD_AFTER)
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
    assertEquals(half, RefreshSchedule.backoff(1, FailureKind.NO_ANSWER, half))
    assertEquals(2 * half, RefreshSchedule.backoff(2, FailureKind.NO_ANSWER, half))
    assertEquals(4 * half, RefreshSchedule.backoff(3, FailureKind.NO_ANSWER, half))
    assertEquals(RefreshSchedule.MAX_BACKOFF, RefreshSchedule.backoff(30, FailureKind.NO_ANSWER, half))
    val twoHours = 2 * 60 * 60_000L
    assertEquals(2 * twoHours, RefreshSchedule.backoff(3, FailureKind.NO_ANSWER, twoHours))
  }

  @Test
  fun aRunSkipsAClusterThatFailsUntilItsWaitIsOver() {
    val twice = ReadStatus(triedAt = NOW - half, failures = 2, trouble = FailureKind.NO_ANSWER)
    assertFalse(RefreshSchedule.due(twice, NOW, half))
    assertTrue(RefreshSchedule.due(twice, NOW + half, half))
    // A run that comes a little early still reads.
    assertTrue(RefreshSchedule.due(twice.copy(triedAt = NOW - 2 * half + 60_000), NOW, half))
  }

  @Test
  fun aSignInWaitsTheLongest() {
    val signIn = ReadStatus(triedAt = NOW - half, failures = 1, trouble = FailureKind.SIGN_IN)
    assertFalse(RefreshSchedule.due(signIn, NOW, half))
    assertTrue(RefreshSchedule.due(signIn, NOW - half + RefreshSchedule.MAX_BACKOFF, half))
  }

  @Test
  fun refusedCredentialsWaitTheLongestToo() {
    assertEquals(RefreshSchedule.MAX_BACKOFF, RefreshSchedule.backoff(1, FailureKind.CREDENTIALS, half))
    assertEquals(half, RefreshSchedule.backoff(1, FailureKind.OFFLINE, half))
    assertEquals(half, RefreshSchedule.backoff(1, FailureKind.UNTRUSTED, half))
  }

  @Test
  fun onlyWhatAPersonMendsInTheAppWaitsTheLongest() {
    val person = setOf(FailureKind.SIGN_IN, FailureKind.CREDENTIALS, FailureKind.CERTIFICATE_ENDED, FailureKind.CLIENT_REFUSED, FailureKind.TALOS_CREDENTIALS, FailureKind.IMPERSONATION, FailureKind.ACT_AS_INVALID)
    for (kind in FailureKind.entries) assertEquals(kind.name, kind in person, kind.waitsOnPerson)
  }

  @Test
  fun aStatusStoredByTheVersionBeforeKeepsItsWaitUntilTheNextRead() {
    assertEquals(FailureKind.OTHER, RefreshSchedule.stored("UNREACHABLE"))
    assertEquals(FailureKind.TLS, RefreshSchedule.stored("CERTIFICATE"))
    assertEquals(FailureKind.FORBIDDEN, RefreshSchedule.stored("FORBIDDEN"))
    assertEquals(FailureKind.OFFLINE, RefreshSchedule.stored("OFFLINE"))
    // What waited on the person waits still; the rest backs off as it did.
    assertTrue(RefreshSchedule.stored("SIGN_IN")!!.waitsOnPerson)
    assertTrue(RefreshSchedule.stored("CREDENTIALS")!!.waitsOnPerson)
    for (other in listOf("UNREACHABLE", "OFFLINE", "CERTIFICATE", "FORBIDDEN")) assertFalse(other, RefreshSchedule.stored(other)!!.waitsOnPerson)
    assertNull(RefreshSchedule.stored("SOMETHING"))
  }

  @Test
  fun aReadThatWorksClearsTheFailures() {
    val failed = RefreshSchedule.after(null, NOW, FailureKind.NO_ANSWER)
    assertEquals(ReadStatus(NOW, 1, FailureKind.NO_ANSWER), failed)
    assertEquals(ReadStatus(NOW + 1, 2, FailureKind.NO_ANSWER), RefreshSchedule.after(failed, NOW + 1, FailureKind.NO_ANSWER))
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

  @Test
  fun aClusterTheAppHasJustReadIsNotReadAgain() {
    assertTrue(RefreshSchedule.recent(NOW - 60_000, NOW, half))
    assertFalse(RefreshSchedule.recent(NOW - half / 3, NOW, half))
    assertFalse("the clock was set back", RefreshSchedule.recent(NOW + 60_000, NOW, half))
    assertFalse("never saved", RefreshSchedule.recent(null, NOW, half))
  }

  @Test
  fun aFailureIsOverOnceTheAppReadTheClusterAfterIt() {
    val lapsed = ReadStatus(triedAt = NOW, failures = 3, trouble = FailureKind.SIGN_IN)
    assertEquals(lapsed, RefreshSchedule.standing(lapsed, null))
    assertEquals("the snapshot is from before the failure", lapsed, RefreshSchedule.standing(lapsed, NOW - 1))
    assertNull(RefreshSchedule.standing(lapsed, NOW + 1))
    assertTrue(RefreshSchedule.due(RefreshSchedule.standing(lapsed, NOW + 1), NOW + 2, half))
    // A failure after that is a first one again.
    assertEquals(ReadStatus(NOW + 3, 1, FailureKind.NO_ANSWER), RefreshSchedule.after(RefreshSchedule.standing(lapsed, NOW + 1), NOW + 3, FailureKind.NO_ANSWER))
  }

  @Test
  fun aChoiceWhoseClustersWereRemovedIsNotTheClusterInUse() {
    val chosen = WidgetClusters.Chosen(setOf(lab.key, edge.key))
    assertEquals(WidgetClusters.Chosen(setOf(edge.key)), chosen.without(setOf(lab.key)))
    val none = WidgetClusters.of(chosen.without(setOf(lab.key, edge.key)).stored)
    assertEquals(WidgetClusters.Chosen(emptySet()), none)
    assertEquals(emptyList<StoredCluster>(), none.resolve(listOf(prod), prod))
    assertEquals(WidgetClusters.All, WidgetClusters.All.without(setOf(lab.key)))
  }

  @Test
  fun theSetupOfAWidgetWithoutItsClustersDoesNotTurnItToTheOneInUse() {
    val none = WidgetClusters.Chosen(emptySet())
    assertEquals(none, none.ticked(emptySet()))
    assertEquals(WidgetClusters.Chosen(setOf(lab.key)), none.ticked(setOf(lab.key)))
    assertEquals(WidgetClusters.InUse, WidgetClusters.All.ticked(emptySet()))
  }

  private companion object {
    const val NOW = 1_765_100_000_000L
  }
}
