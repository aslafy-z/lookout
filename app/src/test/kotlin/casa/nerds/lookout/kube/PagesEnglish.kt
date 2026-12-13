package casa.nerds.lookout.kube

import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw

/** What a page says in English, so a test reads as the screen does. */
data class KindPageEn(
  val stats: List<StatEn>,
  val rows: List<Pair<String, String>>,
  val listTitle: String?,
  val entries: List<EntryEn>,
  val values: List<KeyValueEn>,
  val headline: String?,
  val problem: String?,
  val links: List<Pair<String, Ref>>,
  val urls: Map<String, String> = emptyMap(),
  val search: String? = null,
  val lists: List<Pair<String, List<EntryEn>>> = emptyList(),
  val sections: List<SectionEn> = emptyList(),
  val empty: String? = null,
)

data class SectionEn(val title: String, val entries: List<EntryEn>, val search: String? = null, val empty: String? = null)

data class StatEn(val value: String, val label: String, val warn: Boolean = false)

data class EntryEn(
  val title: String,
  val detail: String? = null,
  val ok: Boolean? = null,
  val target: Ref? = null,
  val lines: String? = null,
  val facts: List<Pair<String, String>> = emptyList(),
  val more: List<Pair<String, String>> = emptyList(),
  val url: String? = null,
  val search: String? = null,
  val look: Boolean = false,
  val image: String? = null,
  val resources: String? = null,
)

/** A key and its value as a test expects them, in English. */
data class KeyValueEn(val key: String, val value: String?, val detail: String? = null, val hidden: Boolean = false)

data class TroubleEn(val message: String, val failing: Boolean)

/** The tile a test expects, in English. */
fun Stat(value: String, label: String, warn: Boolean = false) = StatEn(value, label, warn)

/** The line a test expects, in English. */
fun Entry(title: String, detail: String, ok: Boolean? = null, target: Ref? = null, lines: String? = null, url: String? = null) = EntryEn(title, detail, ok, target, lines, url = url)

/** The trouble a test expects, in English. */
fun Trouble(message: String, failing: Boolean) = TroubleEn(message, failing)

fun KindPage.en() =
  KindPageEn(
    stats.map { it.en() }, rows.en(), listTitle?.en(), entries.map { it.en() }, values.map { it.en() }, headline?.en(), problem?.en(), links.map { it.first.en() to it.second }, urls.mapKeys { it.key.en() },
    search = search,
    lists = lists.map { l -> l.title.en() to l.entries.map { it.en() } },
    sections = lists.map { it.en() },
    empty = empty?.en(),
  )

fun EntryList.en() = SectionEn(title.en(), entries.map { it.en() }, search, empty?.en())

fun Stat.en() = StatEn(value.en(), label.en(), warn)

fun Entry.en() = EntryEn(title, detail?.en(), ok, target, lines?.en(), facts.en(), more.en(), url, search, look, image, resources?.en())

fun KeyValue.en() = KeyValueEn(key, shown?.en() ?: value, detail?.en(), hidden)

fun Trouble.en() = TroubleEn(message.en(), failing)

@JvmName("rowsEn")
fun List<Pair<Txt, Txt>>.en(): List<Pair<String, String>> = map { it.first.en() to it.second.en() }

/** The item with what it says put in English, to compare with one a test wrote with [raw]. */
fun AttentionItem.en(): AttentionItem =
  when (this) {
    is AttentionItem.Certificate -> copy(message = raw(message.en()))
    is AttentionItem.Database -> copy(message = raw(message.en()))
    is AttentionItem.Flux -> copy(message = raw(message.en()))
    is AttentionItem.NodePool -> copy(blocked = blocked?.let { raw(it.en()) })
    else -> this
  }
