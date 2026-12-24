package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How many of the [total] pods of a drain are [gone] from the node, and how many a budget or a busy API server holds. */
data class DrainProgress(val gone: Int, val total: Int, val held: Int) {
  /** The same in words, for its notification and its sheet. */
  val words: Txt
    get() = if (held > 0) txt(R.string.drain_far_held, gone, total, held) else txt(R.string.drain_far, gone, total)
}

/** How far this drain is, for the pods it evicts [withBare]. */
fun DrainState.progress(withBare: Boolean): DrainProgress {
  val steps = plan?.targets(withBare).orEmpty().map(::step)
  return DrainProgress(steps.count { it == DrainStep.GONE }, steps.size, steps.count { it == DrainStep.BLOCKED || it == DrainStep.BUSY })
}

/** A drain that runs on [node] of the cluster stored under [clusterKey], or, without a [progress], a reboot of its machine that is followed until it is back. */
data class RunningDrain(val id: Int, val clusterKey: String, val node: String, val progress: DrainProgress?)

/** A drain of [node] that ended by itself, or a reboot of its machine, as [notice] tells it. */
data class EndedDrain(val clusterKey: String, val node: String, val notice: Notice) {
  /** What tells this drain's sheet and notification from those of other nodes. */
  val tag: String
    get() = drainTag(clusterKey, node)
}

/** The [EndedDrain.tag] of a drain of [node] in the cluster stored under [clusterKey]. */
fun drainTag(clusterKey: String, node: String): String = "$clusterKey $node"

/**
 * The drains that run, of every cluster, and the reboots that are followed, for what tells of them
 * out of their sheet or page. [onRun] is called when one starts, [onEnd] when one ended without a
 * person stopping it.
 */
class Drains(private val onRun: () -> Unit, private val onEnd: (EndedDrain) -> Unit) {
  private val _running = MutableStateFlow<List<RunningDrain>>(emptyList())

  /** The drains that run, oldest first. */
  val running: StateFlow<List<RunningDrain>> = _running.asStateFlow()

  private val stops = ConcurrentHashMap<Int, () -> Unit>()
  private val ids = AtomicInteger()

  private val sheets = CopyOnWriteArrayList<String>()

  /** Counts a sheet that drains [node], or the page of its machine, as open until what it returns is called. */
  fun sheet(clusterKey: String, node: String): () -> Unit {
    val tag = drainTag(clusterKey, node)
    sheets += tag
    return { sheets -= tag }
  }

  /** Whether a sheet that drains the node of [tag], or the page of its machine, is open, on screen or behind another app: it tells how the drain or the reboot ended. */
  fun sheetOpen(tag: String): Boolean = tag in sheets

  /** Stops the drain [id] as Stop of its sheet does. */
  fun stop(id: Int) = stops[id]?.invoke() ?: Unit

  /**
   * Runs [block], a drain of [node], listed in [running] from its first [progress] that is not
   * null until it ends. [ended] tells how it ended, given the failure that ended it when one did; null says nothing.
   */
  suspend fun during(clusterKey: String, node: String, progress: Flow<DrainProgress?>, stop: () -> Unit, ended: (String?) -> Notice?, block: suspend () -> Unit) = coroutineScope {
    val id = ids.incrementAndGet()
    stops[id] = stop
    val follow =
      launch {
        progress.collect { now ->
          if (now == null) return@collect
          val drain = RunningDrain(id, clusterKey, node, now)
          val first = _running.value.none { it.id == id }
          _running.update { list -> if (first) list + drain else list.map { if (it.id == id) drain else it } }
          if (first) onRun()
        }
      }
    var said: String? = null
    var stopped = false
    try {
      block()
    } catch (e: CancellationException) {
      stopped = true
      throw e
    } catch (e: Exception) {
      said = e.message ?: e::class.simpleName
      throw e
    } finally {
      follow.cancel()
      stops.remove(id)
      _running.update { list -> list.filterNot { it.id == id } }
      if (!stopped) ended(said)?.let { onEnd(EndedDrain(clusterKey, node, it)) }
    }
  }

  /**
   * Lists the reboot of the machine [node], just sent, in [running] until [end] tells how it
   * ended; null says nothing. It runs in [scope], as the page that sent it may be left meanwhile.
   */
  fun reboot(scope: CoroutineScope, clusterKey: String, node: String, end: suspend () -> Notice?) {
    val id = ids.incrementAndGet()
    // Listed before this returns: a drain that came first is still there, and the service goes from one to the other.
    _running.update { it + RunningDrain(id, clusterKey, node, null) }
    onRun()
    scope.launch {
      val said =
        try {
          end()
        } finally {
          _running.update { list -> list.filterNot { it.id == id } }
        }
      said?.let { onEnd(EndedDrain(clusterKey, node, it)) }
    }
  }
}
