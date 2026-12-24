package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.Revisions
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What is known of the charts of a cluster's revisions, each by its `Helm.summaryKey`: the
 * summary of the ones read, and why the last read of the others [failed].
 */
data class HelmCharts(val summaries: Map<String, HelmSummary> = emptyMap(), val failed: Map<String, String> = emptyMap())

/**
 * The chart each revision of a cluster's releases ran. A stored revision keeps its chart, so its
 * payload is read once: its summary stays in memory for as long as the cluster's data does, and
 * on disk through [save], from where [load] brings it back after a restart. The payload itself
 * is dropped once its summary, and the names of what the next one changed, are taken.
 */
class HelmHistory(
  private val queue: FetchQueue,
  private val load: suspend () -> Map<String, HelmSummary>?,
  private val save: suspend (Map<String, HelmSummary>) -> Unit,
  private val read: suspend (HelmRevision) -> HelmPayload,
) {
  private val _state = MutableStateFlow(HelmCharts())
  val state: StateFlow<HelmCharts> = _state

  private val changing = Mutex()
  private val filling = Mutex()
  private var restored = false

  /** What [brought] said, by the key of the revision before and the number of the one after. */
  private val brought = ConcurrentHashMap<String, List<String>>()

  /** Brings back what was saved, once: what was learned since stays ahead of it. */
  suspend fun restore() = changing.withLock { restoreLocked() }

  private suspend fun restoreLocked() {
    if (restored) return
    val saved = load().orEmpty()
    _state.update { it.copy(summaries = saved + it.summaries) }
    restored = true
  }

  /** Keeps the summary of [payload], which is what [revision] stores. */
  suspend fun learned(revision: HelmRevision, payload: HelmPayload) {
    val key = Helm.summaryKey(revision) ?: return
    change { it.copy(summaries = it.summaries + (key to payload.summary), failed = it.failed - key) }
  }

  /**
   * Reads the revisions of [release] older than its latest whose chart is not known, one at a
   * time from the newest, each waiting behind every read a screen or a person asked for. One
   * that cannot be read says why in [state] and is tried again by the next call.
   */
  suspend fun fill(release: HelmRelease) {
    restore()
    filling.withLock {
      for (revision in Helm.olderToRead(release, _state.value.summaries.keys)) {
        val key = Helm.summaryKey(revision) ?: continue
        try {
          learned(revision, queue.run(queue.ticket(Priority.BACKGROUND)) { read(revision) })
        } catch (e: Exception) {
          if (e is CancellationException && !currentCoroutineContext().isActive) throw e
          _state.update { it.copy(failed = it.failed + (key to (e.message ?: e::class.simpleName.orEmpty()))) }
        }
      }
    }
  }

  /**
   * What the latest revision of [release], read as [payload], changed of the one that was deployed
   * before it, in the names of [Helm.changed]: told for a day, and while the release is in trouble.
   * That one is read once, behind every read a screen or a person asked for, and only the names
   * are kept, in memory. Empty when it cannot be read, which its line of the history says.
   */
  suspend fun brought(release: HelmRelease, payload: HelmPayload, now: Instant): List<String> {
    val told = release.latest.modifiedAt?.isAfter(now.minus(Revisions.NEW_FOR)) == true || Helm.troubled(release, now)
    val before = Helm.lastDeployed(release)?.takeIf { told && payload.revision == release.latest.revision } ?: return emptyList()
    val key = Helm.summaryKey(before)?.let { "$it ${payload.revision}" }
    key?.let { brought[it] }?.let { return it }
    val earlier =
      try {
        queue.run(queue.ticket(Priority.BACKGROUND)) { read(before) }
      } catch (e: Exception) {
        if (e is CancellationException && !currentCoroutineContext().isActive) throw e
        return emptyList()
      }
    learned(before, earlier)
    return Helm.changed(earlier, payload).also { if (key != null) brought[key] = it }
  }

  /** Forgets the revisions [releases] no longer hold. */
  suspend fun keep(releases: List<HelmRelease>) = change { state -> HelmCharts(Helm.keptSummaries(state.summaries, releases), state.failed) }

  /** Forgets everything in memory; what is on disk is the caller's to delete. */
  suspend fun clear() =
    changing.withLock {
      restored = true
      brought.clear()
      _state.value = HelmCharts()
    }

  /** Applies [edit] over what was saved, and saves the summaries when they changed. */
  private suspend fun change(edit: (HelmCharts) -> HelmCharts) =
    changing.withLock {
      restoreLocked()
      val before = _state.value.summaries
      val after = _state.updateAndGet(edit).summaries
      if (after != before) save(after)
    }
}
