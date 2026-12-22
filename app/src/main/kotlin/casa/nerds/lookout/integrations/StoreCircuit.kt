package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A metrics store that does not answer: it timed out, has no pod behind it, or refuses queries. */
class StoreUnreachable(txt: Txt) : TxtException(txt)

/** The [store] that did not answer, in the words of the read that found out, and when. */
data class StoreDown(val store: String, val message: Txt, val at: Long)

/**
 * What the reads of a metrics store found out about it, together. A page asks one store for
 * several charts, a few at a time: the first read the store does not answer marks it [down],
 * and for [HOLD_MS] the reads behind it fail at once with the same words, where each would wait
 * its own timeout. Past that the next reads ask again, and an answer clears the mark, be it
 * an error of one query.
 */
class StoreCircuit(private val clock: () -> Long = System::currentTimeMillis) {
  private val _down = MutableStateFlow<StoreDown?>(null)
  val down: StateFlow<StoreDown?> = _down.asStateFlow()

  private val lock = Any()

  /** The store that answered last, and when. */
  private var answered: Pair<String, Long>? = null

  /** Counts [retry]: a read begun before one tells nothing about the store after it. */
  private var tries = 0

  /** Runs [block], a read of [store], unless the store was just found down. */
  suspend fun <T> call(store: String, block: suspend () -> T): T {
    val startedAt = clock()
    val began =
      synchronized(lock) {
        _down.value?.takeIf { it.store == store && startedAt - it.at < HOLD_MS }?.let { throw StoreUnreachable(it.message) }
        tries
      }
    try {
      return block().also { answered(store) }
    } catch (e: StoreUnreachable) {
      synchronized(lock) {
        // An answer to another read since this one began: the store is there, this query alone was too slow.
        val answeredSince = answered?.let { (name, at) -> name == store && at > startedAt } == true
        if (began == tries && !answeredSince) _down.value = StoreDown(store, e.txt, clock())
      }
      throw e
    } catch (e: Exception) {
      // An error the store itself answered with (a query it refuses, a path it does not serve)
      // tells that it is there. A link that failed on the way to it tells nothing.
      if (e !is CancellationException && (e !is IOException || e is KubeApiException)) answered(store)
      throw e
    }
  }

  private fun answered(store: String) =
    synchronized(lock) {
      answered = store to clock()
      if (_down.value?.store == store) _down.value = null
    }

  /** Forgets that a store was down, so the next reads ask it again: a person asked to, or the cluster changed. */
  fun retry() =
    synchronized(lock) {
      tries++
      _down.value = null
    }

  companion object {
    /** Shorter than the 30 s between two reads of a chart, so each round of reads asks the store once. */
    const val HOLD_MS = 20_000L

    /** What tells one store from another: the Service asked and what it is asked with (a Mimir tenant, one cluster of several). */
    fun key(store: Integration): String = "${store.id}|${store.headers.entries.joinToString { "${it.key}=${it.value}" }}${store.within?.let { "|" + it.matcher }.orEmpty()}"
  }
}
