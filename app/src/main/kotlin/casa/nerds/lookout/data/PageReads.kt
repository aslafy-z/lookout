package casa.nerds.lookout.data

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

/** Why a page waits for a read, strongest first. */
enum class Wait {
  /** A person asked for it: a pull, Refresh, clearing the cache. */
  PERSON,

  /** A change was sent and the read that shows it is not in yet. */
  WRITE,

  /** What the page shows is older than its poll, and the read that replaces it is on its way. */
  OVERDUE,
}

/** The stronger of two waits; null is no wait. */
fun stronger(a: Wait?, b: Wait?): Wait? = if (a == null) b else if (b == null) a else minOf(a, b)

/** A read a page may wait for: a [Resource], the [EventsFeed]. */
interface Awaited {
  /** Why a page would wait for this read now; null while nothing is on its way that a page should show. */
  val waiting: StateFlow<Wait?>

  /** The page that shows this read was pulled: it is read again, unless it is one that hardly changes. */
  fun pulled() {}
}

/** In the coroutine context of a one-shot read ([ClusterData.call]), why its page waits for it. */
class Waiting(val why: Wait) : AbstractCoroutineContextElement(Key) {
  companion object Key : CoroutineContext.Key<Waiting>
}

/**
 * The reads one page shows, found where they run: the coroutines of a page carry this element
 * (the scope of its view models, the collections of its composables), so a [Resource] or the
 * [EventsFeed] collected in them, and a call made in them under [Waiting], count here while they
 * do. [waiting] is what the page's progress line follows.
 */
class PageReads : AbstractCoroutineContextElement(Key) {
  companion object Key : CoroutineContext.Key<PageReads>

  /** The reads collected on the page, each with how many collectors it has there. */
  private val reads = MutableStateFlow<Map<Awaited, Int>>(emptyMap())

  /** The calls on their way, by a token of their own. */
  private val calls = MutableStateFlow<Map<Any, Wait>>(emptyMap())

  internal fun add(read: Awaited) = reads.update { it + (read to (it[read] ?: 0) + 1) }

  internal fun remove(read: Awaited) =
    reads.update {
      val left = (it[read] ?: 0) - 1
      if (left <= 0) it - read else it + (read to left)
    }

  /** The page was pulled: every read it shows is read again. */
  fun pulled() = reads.value.keys.forEach { it.pulled() }

  /** Runs [block], a call of the page that [why] says it waits for. */
  internal suspend fun <T> call(why: Wait, block: suspend () -> T): T {
    val token = Any()
    calls.update { it + (token to why) }
    try {
      return block()
    } finally {
      calls.update { it - token }
    }
  }

  /** The strongest wait among the page's reads and calls; null when the page shows what is current. */
  @OptIn(ExperimentalCoroutinesApi::class)
  val waiting: Flow<Wait?> =
    combine(reads.flatMapLatest { shown -> if (shown.isEmpty()) flowOf(null) else combine(shown.keys.map { it.waiting }) { all -> all.fold(null, ::stronger) } }, calls) { read, called ->
        called.values.fold(read, ::stronger)
      }
      .distinctUntilChanged()
}

/** [this], counted as [read] on the page that collects it ([PageReads]) for as long as it does. */
fun <T> Flow<T>.onPage(read: Awaited): Flow<T> = flow {
  val page = currentCoroutineContext()[PageReads]
  page?.add(read)
  try {
    emitAll(this@onPage)
  } finally {
    page?.remove(read)
  }
}
