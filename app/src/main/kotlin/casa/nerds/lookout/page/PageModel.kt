package casa.nerds.lookout.page

import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.text.Txt

/**
 * A key and its value as a cluster or a machine wrote them: a label, an annotation, a key of a
 * ConfigMap or a Secret, a field of a Talos spec. Both are data.
 */
data class KeyValue(
  val key: String,
  /** What the row shows and a copy takes; null for a value that is not text (a binary key), which [detail] describes. */
  val value: String?,
  /** What the row shows in place of [value] when the two differ: a count of bytes as a size, the count kept. */
  val shown: Txt? = null,
  /** What a value says of itself while folded: its size and lines, how many fields it holds. */
  val detail: Txt? = null,
  /** Hidden until a person asks to see it: a Secret value, a field of a type TalosGate masks. */
  val hidden: Boolean = false,
  /** The value is YAML, colored when shown. */
  val yaml: Boolean = false,
  /** The value is compressed: the row says how in place of drawing it. */
  val packing: Packing? = null,
) {
  /** The value as the row draws it: the line end that ends most files, `\n` or `\r\n`, is no line of its own. */
  val text: String?
    get() = value?.removeSuffix("\n")?.removeSuffix("\r")

  /**
   * What the row draws of [text]: its start when it is too long to lay out at once (a Helm
   * release kept in a Secret runs to hundreds of kilobytes). A copy still takes [value] whole.
   */
  val drawn: String?
    get() = text?.let { if (it.length > SHOW_CHARS) it.take(SHOW_CHARS) else it }

  /** The row draws only the start of [text] ([drawn]). */
  val clipped: Boolean
    get() = (text?.length ?: 0) > SHOW_CHARS

  /** Too long to stand under its key: the row shows [detail] until it is tapped. */
  val folds: Boolean
    get() = text?.let { it.length > FOLD_CHARS || it.count { c -> c == '\n' } >= FOLD_LINES } ?: false

  companion object {
    /** The most lines a value shows under its key without being folded. */
    const val FOLD_LINES = 3

    /** The most characters a value shows under its key without being folded. */
    const val FOLD_CHARS = 200

    /** The most characters of a value a row lays out: past that, the main thread stalls. */
    const val SHOW_CHARS = 8_000

    /**
     * [text] with each line longer than [SHOW_CHARS] cut there and ended with " …": what stalls
     * a layout is one long line, not many lines. Null when no line is that long.
     */
    fun clippedLines(text: String): String? =
      if (text.lineSequence().none { it.length > SHOW_CHARS }) null else text.lineSequence().joinToString("\n") { if (it.length > SHOW_CHARS) it.take(SHOW_CHARS) + " …" else it }
  }
}

/** One section of a page's Overview, under its title. */
sealed interface PageSection {
  val title: Txt

  /**
   * Labels of Lookout's over values read: what an object is, when it was made, who owns it. A
   * value that is a published host has in [urls] the address a browser opens; a row whose label
   * is in [copies] has a copy button that takes that text (a time as written, not as shown).
   */
  /** [opens] are the labels of rows a tap opens something from (a sheet); [failing] those whose value is in the failing color. */
  data class Facts(override val title: Txt, val rows: List<Pair<Txt, Txt>>, val urls: Map<Txt, String> = emptyMap(), val copies: Map<Txt, String> = emptyMap(), val opens: Set<Txt> = emptySet(), val failing: Set<Txt> = emptySet()) : PageSection

  /**
   * Keys and their values, all data; [empty] is said when there is none. A [masked] section says
   * that note in place of its values, keys included, until a person asks to see them, and its
   * values then copy as sensitive content.
   */
  data class Values(override val title: Txt, val values: List<KeyValue>, val empty: Txt? = null, val masked: Txt? = null) : PageSection

  /** What the object reports of its state, condition by condition. */
  data class Conditions(override val title: Txt, val conditions: List<Condition>) : PageSection
}

/** One copy of a thing, named by [what] it copies ("name", "image with digest"): its menu says "Copy name", its confirmation "Copied name". */
data class PageCopy(val what: Txt, val text: String)

/**
 * What the page of one object shows, whether the object is a Kubernetes object or a resource of
 * a Talos machine: the header, the state in a few words, the sections of its Overview, its
 * events and its YAML. Each source builds it from what it reads; the page draws it the same way.
 */
data class PageModel(
  val title: String,
  val subtitle: String,
  val copies: List<PageCopy>,
  val headline: Txt? = null,
  /** What is wrong, in the source's own words, under the headline: a short sentence that stands alone. */
  val problem: Txt? = null,
  /** The state of the headline when it is not as expected; null when it is. */
  val health: PageHealth? = null,
  /** A failure in the source's own words, too long for a line: a notice under the headline, in place of [problem]. */
  val failure: Notice? = null,
  val sections: List<PageSection> = emptyList(),
  val yaml: String,
  /** The YAML with what is hidden masked, shown until a person asks for [yaml]; null when nothing is. */
  val maskedYaml: String? = null,
  /** The events about the object; null where the source has none, and the page then has no Events tab. */
  val events: List<EventRow>? = null,
  /** Why [events] could not be read; they are then empty, and the Events tab says so rather than count them. */
  val eventsFailure: ReadFailure? = null,
) {
  /** The glyph before the headline: its [health], unless the [failure] under it already tells it. */
  val glyph: PageHealth?
    get() = health.takeIf { failure == null }
}

/** What stands for a value that is hidden until shown. */
const val MASK = "••••••••"
