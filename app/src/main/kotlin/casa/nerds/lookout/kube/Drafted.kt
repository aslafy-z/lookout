package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import java.io.IOException
import kotlinx.serialization.json.JsonObject

/**
 * What can be made from the object of a page, written out for a person to read and complete: a
 * claim from a snapshot, a database from its backup. [label] is the button that opens its text,
 * [fill] what is left to set or to check in it, [notes] what to know before it is created.
 */
data class Drafted(val label: Txt, val obj: JsonObject, val notes: List<Txt> = emptyList(), val fill: List<Txt> = emptyList()) {
  /** What stands over the text: what is left to set, or the first thing to know when nothing is. */
  val said: List<Txt>
    get() = fill.ifEmpty { notes.take(1) }

  /** What is folded under it. */
  val folded: List<Txt>
    get() = if (fill.isEmpty()) notes.drop(1) else notes
}

/** What a backup was taken from, as it is now: [obj], null when it is [gone] or could not be read. */
data class SavedFrom(val obj: JsonObject?, val gone: Boolean = false) {
  companion object {
    suspend fun read(client: KubeClient, path: String): SavedFrom =
      try {
        SavedFrom(client.raw(path))
      } catch (e: IOException) {
        SavedFrom(null, gone = e is KubeApiException && e.missing)
      }
  }
}
