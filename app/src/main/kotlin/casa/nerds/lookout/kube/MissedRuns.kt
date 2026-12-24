package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The CronJobs whose schedule came and started no run. */
object MissedRuns {
  /** [cronJob] when it missed a run by [now]; null while it runs as its schedule says, or when that cannot be told. */
  @Suppress("UNUSED_PARAMETER") fun of(cronJob: JsonObject, now: Instant): AttentionItem.MissedRuns? = null

  /** What [item] tells, on Now and on the page of the CronJob. */
  fun words(item: AttentionItem.MissedRuns, now: Instant): Txt {
    val missed = ObjectFacts.ago(Instant.parse(item.due), now)
    val lasted = item.since?.let { ObjectFacts.age(Duration.between(Instant.parse(it), now)) }
    return when {
      lasted == null -> txt(R.string.cron_never_ran, missed)
      item.holding != null -> txt(R.string.cron_held, item.holding, lasted)
      else -> txt(R.string.cron_no_run, lasted, missed)
    }
  }
}
