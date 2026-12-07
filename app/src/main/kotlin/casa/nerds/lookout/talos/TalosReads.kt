package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The resource reads of a cluster's machines, each type passed through [TalosGate] against
 * [catalog] before anything is sent. [list], [get] and [watch] feed reads that are kept and
 * shared, so a type that holds secrets is refused there before any call. [reveal] and
 * [revealEach] read one for a screen, once, only after the device unlock it is handed was
 * given, and keep nothing; the demo cluster holds none and refuses them before asking.
 */
class TalosReads(private val catalog: suspend () -> TalosCatalog, private val client: suspend () -> TalosClient, private val demo: Boolean = false) {

  suspend fun list(node: String?, type: TalosType): List<CosiResource> {
    val admitted = TalosGate.admit(catalog(), type.type)
    return client().list(admitted.defaultNamespace, admitted.type, node)
  }

  suspend fun get(node: String?, type: TalosType, id: String): CosiResource? {
    val admitted = TalosGate.admit(catalog(), type.type)
    return client().get(admitted.defaultNamespace, admitted.type, id, node)
  }

  /** The watch of [type] on [node], or of its resource [id]; admitted when collected. */
  fun watch(node: String?, type: TalosType, id: String?): Flow<CosiEvent> = flow {
    val admitted = TalosGate.admit(catalog(), type.type)
    emitAll(client().watch(admitted.defaultNamespace, admitted.type, id, node))
  }

  /**
   * Every resource of [type] on [node], or its resource [id] alone, for a screen of a type that
   * holds secrets: [unlock] first, which throws when the device unlock is not given, then one
   * read within the deadline of a call. Nothing is sent before [unlock] returns.
   */
  suspend fun reveal(node: String?, type: TalosType, id: String?, unlock: suspend () -> Unit): List<CosiResource> {
    val admitted = unlocked(type, unlock)
    return talosCall { read(admitted, node, id) }
  }

  /** [reveal] of [type] on each of [nodes], behind one unlock: what each answered, or why it did not. */
  suspend fun revealEach(nodes: List<String?>, type: TalosType, unlock: suspend () -> Unit): Map<String?, Result<List<CosiResource>>> {
    val admitted = unlocked(type, unlock)
    return coroutineScope { nodes.map { node -> async { node to answer { talosCall { read(admitted, node, null) } } } }.awaitAll().toMap() }
  }

  /** What [block] gave, or why it failed; a cancellation goes through. */
  private suspend fun <T> answer(block: suspend () -> T): Result<T> =
    try {
      Result.success(block())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }

  private suspend fun unlocked(type: TalosType, unlock: suspend () -> Unit): TalosType {
    if (demo) throw TxtException(txt(R.string.talos_locked_demo))
    val admitted = TalosGate.admit(catalog(), type.type, unlocked = true)
    unlock()
    return admitted
  }

  private suspend fun read(type: TalosType, node: String?, id: String?): List<CosiResource> {
    val c = client()
    return if (id == null) c.list(type.defaultNamespace, type.type, node) else listOfNotNull(c.get(type.defaultNamespace, type.type, id, node))
  }
}
