package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant

/** What the critical alerts of one name say on Now. */
internal object AlertWords {
  /** How many fire and for how long, by the oldest, whose summary follows. */
  fun firing(item: AttentionItem.Alert, now: Instant): Txt {
    val n = item.instances.size
    val first = item.instances.first()
    val lasted = first.since?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { ObjectFacts.age(Duration.between(it, now).coerceAtLeast(Duration.ZERO)) }
    val firing = if (lasted == null) plural(R.plurals.now_alert_detail, n, n) else plural(R.plurals.now_alert_firing_for, n, n, lasted)
    return listOfNotNull(firing, first.summary?.let(::raw)).joined(" · ")
  }
}
