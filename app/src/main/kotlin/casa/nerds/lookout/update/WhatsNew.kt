package casa.nerds.lookout.update

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** A change brought to main: the first characters of the [commit] that merged it, and the [title] of its pull request, a conventional commit. */
@Serializable
data class ReleaseChange(val commit: String, val title: String) {
  companion object {
    private const val MOST = 100
    private val json = Json { ignoreUnknownKeys = true }

    /** The list a manifest carries as `changes`, the newest first; empty when there is none or it does not read. */
    fun list(changes: JsonElement?): List<ReleaseChange> =
      changes?.let { runCatching { json.decodeFromJsonElement(ListSerializer(serializer()), it) }.getOrNull() }.orEmpty().take(MOST)

    /** The same list from its [text]. */
    fun list(text: String?): List<ReleaseChange> = list(text?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() })
  }
}

/** What a build brings over another, by [Sort] in its order; [older] when there is more than the list of changes still holds. */
data class WhatsNew(val sorts: Map<Sort, List<String>>, val older: Boolean) {
  /** What a change is to who uses the app, from the type of its commit. The other types (tests, builds, docs) are not told. */
  enum class Sort(internal val type: String, @StringRes val title: Int) {
    ADDED("feat", R.string.updates_news_added),
    FIXED("fix", R.string.updates_news_fixed),
    FASTER("perf", R.string.updates_news_faster),
  }

  val count: Int
    get() = sorts.values.sumOf { it.size }

  /** The first [most] of them, in the order they are told. */
  fun first(most: Int): List<String> = sorts.values.flatten().take(most)

  companion object {
    private val TITLE = Regex("""([a-z]+)(?:\([^)]*\))?!?: (.+)""")

    /**
     * What the build [to] brings over the build [from], both named as the release workflow names
     * them (`edge-999-a06e3c6`, the commit last), by [changes], the newest first. Null when the list does
     * not know [to], or when nothing between the two is told.
     */
    fun between(changes: List<ReleaseChange>, from: String, to: String): WhatsNew? {
      val newest = changes.indexOfFirst { it.commit == commit(to) }
      if (newest < 0) return null
      val oldest = changes.indexOfFirst { it.commit == commit(from) }
      val brought = changes.subList(newest, if (oldest < 0) changes.size else maxOf(oldest, newest)).mapNotNull(::read)
      val sorts = Sort.entries.associateWith { sort -> brought.filter { it.first == sort }.map { it.second } }.filterValues { it.isNotEmpty() }
      return WhatsNew(sorts, older = oldest < 0).takeIf { sorts.isNotEmpty() }
    }

    private fun commit(versionName: String): String = versionName.substringAfterLast('-')

    private fun read(change: ReleaseChange): Pair<Sort, String>? {
      val (type, words) = TITLE.matchEntire(change.title.trim())?.destructured ?: return null
      return Sort.entries.firstOrNull { it.type == type }?.let { it to words.replaceFirstChar(Char::uppercaseChar) }
    }
  }
}
