package casa.nerds.lookout.store

/**
 * Where an imported talosconfig goes among the stored ones: the stored contexts it takes the
 * place of ([replaced]) and the stored file it is written over ([fileId]), null for a file of its
 * own.
 */
data class TalosImport(val fileId: String?, val replaced: List<StoredTalos>) {

  /** [pairs] once the import is stored as the file [id]: a cluster paired with a replaced context uses the imported one of that name. */
  fun pairs(pairs: Map<String, String>, id: String): Map<String, String> {
    val moved = replaced.associate { it.key to "$id/${it.context}" }
    return pairs.mapValues { (_, choice) -> moved[choice] ?: choice }
  }

  companion object {
    /**
     * The plan for a file whose contexts are [incoming], each name with its endpoints, given what
     * is [stored]. An incoming context replaces the stored one of its name; where several stored
     * files hold that name, the ones with its endpoints, and none when no endpoints match: that
     * is the context of another cluster. The import is written over the first stored file all of
     * whose contexts it replaces, so it keeps that file's place.
     */
    fun plan(stored: List<StoredTalos>, incoming: Map<String, List<String>>): TalosImport {
      val replaced =
        stored.filter { s ->
          val endpoints = incoming[s.context] ?: return@filter false
          stored.count { it.context == s.context } == 1 || s.endpoints == endpoints
        }
      val over = stored.groupBy { it.fileId }.entries.firstOrNull { (_, contexts) -> replaced.containsAll(contexts) }?.key
      return TalosImport(over, replaced)
    }
  }
}
