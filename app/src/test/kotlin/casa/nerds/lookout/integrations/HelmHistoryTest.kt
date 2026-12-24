package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.data.Priority
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HelmHistoryTest {
  private fun revision(n: Int) = HelmRevision("apps", "shop", n, if (n == 3) "deployed" else "superseded", null, HelmStorage.SECRET, "uid-$n")

  private val release = Helm.fold((1..3).map { revision(it) }).single()

  private fun key(n: Int) = Helm.summaryKey(revision(n))!!

  private fun payload(r: HelmRevision) =
    HelmPayload(r.name, r.namespace, r.revision, r.status, null, null, null, "demo", "1.${r.revision}.0", "3.10", "notes", "password: s3cr3t", emptyList(), null)

  private fun summary(n: Int) = payload(revision(n)).summary

  private val reads = mutableListOf<Int>()
  private var disk: Map<String, HelmSummary>? = null
  private var saves = 0
  private var refused = emptySet<Int>()

  private fun history(queue: FetchQueue = FetchQueue()) =
    HelmHistory(
      queue,
      load = { disk },
      save = {
        disk = it
        saves++
      },
      read = { r ->
        reads += r.revision
        if (r.revision in refused) throw IllegalStateException("Secrets cannot be read in apps") else payload(r)
      },
    )

  @Test
  fun readsTheOlderRevisionsOneAtATimeFromTheNewest() = runTest {
    val history = history()
    history.fill(release)
    assertEquals(listOf(2, 1), reads)
    assertEquals(mapOf(key(2) to summary(2), key(1) to summary(1)), history.state.value.summaries)
    assertEquals(history.state.value.summaries, disk)
  }

  @Test
  fun aRevisionReadOnceIsNotReadAgain() = runTest {
    val history = history()
    history.fill(release)
    history.fill(release)
    assertEquals(listOf(2, 1), reads)
  }

  @Test
  fun whatWasSavedShowsWithoutARead() = runTest {
    disk = mapOf(key(2) to summary(2), key(1) to summary(1))
    val history = history()
    history.restore()
    assertEquals(disk, history.state.value.summaries)
    history.fill(release)
    assertEquals(emptyList<Int>(), reads)
    assertEquals(0, saves)
  }

  @Test
  fun aRevisionThatCannotBeReadSaysSoAndTheOthersAreStillRead() = runTest {
    val history = history()
    refused = setOf(2)
    history.fill(release)
    assertEquals(listOf(2, 1), reads)
    assertEquals(mapOf(key(2) to "Secrets cannot be read in apps"), history.state.value.failed)
    assertEquals(setOf(key(1)), history.state.value.summaries.keys)
    refused = emptySet()
    history.fill(release)
    assertEquals(listOf(2, 1, 2), reads)
    assertEquals(emptyMap<String, String>(), history.state.value.failed)
  }

  @Test
  fun thePayloadOfTheLatestRevisionGivesItsSummaryToo() = runTest {
    disk = mapOf(key(1) to summary(1))
    val history = history()
    history.learned(revision(3), payload(revision(3)))
    assertEquals(setOf(key(1), key(3)), disk!!.keys)
    history.learned(revision(3), payload(revision(3)))
    assertEquals(1, saves)
  }

  @Test
  fun aScreenReadGoesAheadOfTheHistory() = runTest {
    val queue = FetchQueue(slots = 1)
    val order = mutableListOf<String>()
    val busy = CompletableDeferred<Unit>()
    val history = HelmHistory(queue, load = { null }, save = {}, read = { r -> payload(r).also { order += "revision ${r.revision}" } })
    launch { queue.run(queue.ticket(Priority.USER)) { busy.await() } }
    runCurrent()
    launch { history.fill(release) }
    runCurrent()
    launch { queue.run(queue.ticket(Priority.VISIBLE)) { order += "screen" } }
    runCurrent()
    busy.complete(Unit)
    advanceUntilIdle()
    assertEquals(listOf("screen", "revision 2", "revision 1"), order)
  }

  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** Three revisions, the latest [status] written [ago] and the others deployed before it but for [failed]. */
  private fun upgraded(status: String = "deployed", ago: Duration = Duration.ofHours(1), failed: Set<Int> = emptySet()) =
    Helm.fold((1..3).map { n -> revision(n).copy(status = if (n == 3) status else if (n in failed) "failed" else "superseded", modifiedAt = now.minus(ago)) }).single()

  @Test
  fun theLatestRevisionSaysWhatItChangedOfTheOneDeployedBefore() = runTest {
    val latest = payload(revision(3))
    assertEquals(listOf("chart 1.2.0 → 1.3.0"), history().brought(upgraded(), latest, now))
    assertEquals("a failed one never ran", listOf("chart 1.1.0 → 1.3.0"), history().brought(upgraded(failed = setOf(2)), latest, now))
    assertEquals("a release in trouble says it past a day", listOf("chart 1.2.0 → 1.3.0"), history().brought(upgraded("failed", Duration.ofDays(9)), latest, now))
  }

  @Test
  fun theRevisionBeforeIsReadOnceForThePageAndTheHistory() = runTest {
    val history = history()
    val said = history.brought(upgraded(), payload(revision(3)), now)
    assertEquals(listOf(2), reads)
    history.fill(release)
    assertEquals(listOf(2, 1), reads)
    assertEquals(said, history.brought(upgraded(), payload(revision(3)), now))
    assertEquals(listOf(2, 1), reads)
  }

  @Test
  fun anOlderChangeAndARevisionThatCannotBeReadSayNothing() = runTest {
    assertEquals(emptyList<String>(), history().brought(upgraded(ago = Duration.ofDays(2)), payload(revision(3)), now))
    assertEquals(emptyList<Int>(), reads)
    refused = setOf(2)
    assertEquals(emptyList<String>(), history().brought(upgraded(), payload(revision(3)), now))
  }

  @Test
  fun forgetsTheRevisionsTheClusterNoLongerLists() = runTest {
    val history = history()
    history.fill(release)
    history.keep(listOf(HelmRelease(revision(3), listOf(revision(3), revision(2)))))
    assertEquals(setOf(key(2)), history.state.value.summaries.keys)
    assertEquals(setOf(key(2)), disk!!.keys)
  }

  @Test
  fun clearingForgetsWhatWasRead() = runTest {
    val history = history()
    refused = setOf(1)
    history.fill(release)
    history.clear()
    assertEquals(HelmCharts(), history.state.value)
    disk = null
    refused = emptySet()
    history.fill(release)
    assertEquals(listOf(2, 1, 2, 1), reads)
  }
}
