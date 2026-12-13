package casa.nerds.lookout.data

import casa.nerds.lookout.kube.OpenApiIndex
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The OpenAPI v3 documents of one cluster, by path (one per group and version), indexed and
 * shared for [ttl]: the schemas of two kinds of one group read close together, or both pages'
 * polls, fetch the document once (1.6 MB for the core group). The [kept] asked last are kept,
 * and each is dropped when its time is over, so a document weighs on memory only while pages
 * read it. A document stays up to [ttl] after the last page that asked for it closed. A failed
 * fetch is not kept.
 */
class OpenApiIndexes(
  private val scope: CoroutineScope,
  private val ttl: Long = TTL,
  private val kept: Int = KEPT,
  private val indexing: CoroutineContext = Dispatchers.Default,
) {

  private class Entry(val index: CompletableDeferred<OpenApiIndex?>) {
    var expiry: Job? = null
  }

  /** By path, the one asked last at the end. */
  private val entries = LinkedHashMap<String, Entry>()

  /** The index of the document at [path], fetched by [read] unless one fetched less than [ttl] ago, or on its way, is there. */
  suspend fun of(path: String, read: suspend (String) -> String): OpenApiIndex? {
    while (true) {
      var mine = false
      val entry =
        synchronized(entries) {
          entries.remove(path)?.also { entries[path] = it }
            ?: Entry(CompletableDeferred()).also {
              entries[path] = it
              mine = true
              while (entries.size > kept) entries.remove(entries.keys.first())?.expiry?.cancel()
            }
        }
      if (mine) return fetch(path, entry, read)
      try {
        return entry.index.await()
      } catch (e: CancellationException) {
        // The asker that fetched it was cancelled: this one asks again, unless it was cancelled too.
        currentCoroutineContext().ensureActive()
      }
    }
  }

  private suspend fun fetch(path: String, entry: Entry, read: suspend (String) -> String): OpenApiIndex? =
    try {
      val text = read(path)
      withContext(indexing) { OpenApiIndex.of(text) }.also {
        entry.index.complete(it)
        synchronized(entries) { if (entries[path] === entry) entry.expiry = scope.launch { delay(ttl); drop(path, entry) } }
      }
    } catch (e: Throwable) {
      drop(path, entry)
      entry.index.completeExceptionally(e)
      throw e
    }

  private fun drop(path: String, entry: Entry) = synchronized(entries) { if (entries[path] === entry) entries.remove(path) }

  /** Forgets every document: after a cleared cache or a change of identity (Act as), the next ask fetches anew. */
  fun clear() =
    synchronized(entries) {
      entries.values.forEach { it.expiry?.cancel() }
      entries.clear()
    }

  companion object {
    /** Long enough for the pages of a few kinds of one group opened in a row, short next to the 30 min a schema read polls at. */
    const val TTL = 5 * 60_000L
    const val KEPT = 3
  }
}
