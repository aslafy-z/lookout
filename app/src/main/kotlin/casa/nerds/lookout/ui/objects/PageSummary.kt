package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The state of an object as a few lines of text, to hand it to someone in a chat. */
object PageSummary {
  /**
   * What the page of [key], [model], says of its state in [cluster]: what is wrong and since when, in the [zone] of the
   * phone, then the command that shows the object on a computer and its `lookout://` link. Null when the page has no
   * state to tell.
   */
  fun of(key: ObjectKey, model: PageModel, cluster: String?, zone: ZoneId = ZoneId.systemDefault()): Txt? {
    val card = model.failure
    val state = card?.title ?: model.headline
    val why = listOfNotNull(if (card != null) card.body ?: card.detail else model.problem, model.part?.said)
    if (state == null && why.isEmpty()) return null
    val since = card?.since?.let { txt(R.string.summary_since, clock(it, zone)) }
    val lines =
      listOf(raw(listOfNotNull("${key.kind} ${listOfNotNull(key.namespace, key.name).joinToString("/")}", cluster).joinToString(" · "))) +
        listOfNotNull(listOfNotNull(state, since).takeIf { it.isNotEmpty() }?.joined(" · ")) +
        why +
        listOf(raw(command(key)), raw(Links.text(key, cluster)))
    return lines.joined("\n")
  }

  /** What shows [key] on a computer, in whatever context holds its cluster there. */
  internal fun command(key: ObjectKey): String {
    val group = key.group?.takeIf { it.isNotEmpty() && it != ResourceTypes.forKind(key.kind)?.group }
    val kind = listOfNotNull(key.kind, group).joinToString(".").lowercase()
    return listOfNotNull("kubectl", key.namespace?.let { "-n ${quoted(it)}" }, "describe", quoted(kind), quoted(key.name)).joinToString(" ")
  }

  /** [word] as a shell takes it whole: the name of a role may hold a space or a `;`. */
  private fun quoted(word: String): String = if (PLAIN.matches(word)) word else "'" + word.replace("'", "'\\''") + "'"

  private val PLAIN = Regex("[A-Za-z0-9._:@][A-Za-z0-9._:@-]*")

  /** [at] in [zone], with the offset, as who reads it may be in another time zone. */
  internal fun clock(at: Instant, zone: ZoneId): String = CLOCK.format(at.atZone(zone))

  private val CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm xxx")
}
