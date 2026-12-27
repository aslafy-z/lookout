package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.store.StoredCluster

/** Which clusters a widget reports on. */
sealed interface WidgetClusters {
  /** The cluster in use in the app, whichever it is. */
  data object InUse : WidgetClusters

  /** Every stored cluster, the one in use first. */
  data object All : WidgetClusters

  /** These clusters, by key, in the order the phone stores them; none once every one of them was removed from the phone. */
  data class Chosen(val keys: Set<String>) : WidgetClusters

  /** The clusters this choice names now, given what is [stored] and [selected]. */
  fun resolve(stored: List<StoredCluster>, selected: StoredCluster?): List<StoredCluster> =
    when (this) {
      InUse -> listOfNotNull(selected)
      All -> listOfNotNull(selected) + stored.filter { it.key != selected?.key }
      is Chosen -> stored.filter { it.key in keys }
    }

  /** This choice once the clusters [gone] were removed from the phone: one left with none stays a choice of none, not of the cluster in use. */
  fun without(gone: Set<String>): WidgetClusters = if (this is Chosen) Chosen(keys - gone) else this

  /**
   * The clusters [ticked] in the setup of a widget that had this choice: with none, the one in use
   * until one is ticked, but a widget whose clusters were all removed stays without any.
   */
  fun ticked(ticked: Set<String>): WidgetClusters = if (ticked.isEmpty() && this != Chosen(emptySet())) InUse else Chosen(ticked)

  /** As kept in the widget's settings. */
  val stored: String
    get() =
      when (this) {
        InUse -> IN_USE
        All -> ALL
        is Chosen -> if (keys.isEmpty()) NONE_LEFT else keys.sorted().joinToString(SEPARATOR)
      }

  companion object {
    private const val IN_USE = "in-use"
    private const val ALL = "all"
    private const val NONE_LEFT = "none-left"

    /** Cluster keys are `<file id>/<context>`; a context may hold any character but a newline. */
    private const val SEPARATOR = "\n"

    fun of(stored: String?): WidgetClusters =
      when (stored) {
        null,
        IN_USE -> InUse
        ALL -> All
        NONE_LEFT -> Chosen(emptySet())
        else -> stored.split(SEPARATOR).filter { it.isNotEmpty() }.toSet().let { if (it.isEmpty()) InUse else Chosen(it) }
      }
  }
}

/** How often the widgets are read in the background; [OFF] only when the app saves Now. */
enum class RefreshInterval(val minutes: Int) {
  OFF(0),
  MIN_15(15),
  MIN_30(30),
  HOUR_1(60),
  HOURS_2(120);

  val millis: Long
    get() = minutes * 60_000L

  companion object {
    val DEFAULT = MIN_30

    fun of(minutes: Int?): RefreshInterval = entries.firstOrNull { it.minutes == minutes } ?: DEFAULT
  }
}

/** The background job the widgets ask for: how often, and whether only on an unmetered network. */
data class RefreshJob(val intervalMs: Long, val unmeteredOnly: Boolean)

/** Whether only the person can end a failure of this kind, in the app (a sign-in, credentials to import): it is tried at the longest wait. */
val FailureKind.waitsOnPerson: Boolean
  get() = this == FailureKind.SIGN_IN || this == FailureKind.CREDENTIALS || this == FailureKind.CERTIFICATE_ENDED || this == FailureKind.CLIENT_REFUSED || this == FailureKind.TALOS_CREDENTIALS || this == FailureKind.IMPERSONATION || this == FailureKind.ACT_AS_INVALID

/** How the background reads of one cluster went: when it was last tried, and how many tries in a row failed and why. */
data class ReadStatus(val triedAt: Long = 0, val failures: Int = 0, val trouble: FailureKind? = null)

object RefreshSchedule {
  /** A cluster that keeps failing is read no less often than this. */
  const val MAX_BACKOFF = 4 * 60 * 60_000L

  /** Content saved longer ago than this missed several reads, whatever the interval. */
  const val OLD_AFTER = 6 * 60 * 60_000L

  /**
   * Whether the content saved at [savedAt] missed its reads by [now]. Without a network or with a
   * low battery the job does not run, so no failure tells it. With the refresh off no read is
   * missed.
   */
  fun old(savedAt: Long?, now: Long, interval: RefreshInterval): Boolean = savedAt != null && interval != RefreshInterval.OFF && now - savedAt > OLD_AFTER

  /** The job for [widgets] widgets on the home screen: none without a widget, or with the refresh off. */
  fun job(widgets: Int, interval: RefreshInterval, unmeteredOnly: Boolean): RefreshJob? =
    if (widgets == 0 || interval == RefreshInterval.OFF) null else RefreshJob(interval.millis, unmeteredOnly)

  /**
   * The wait after [failures] failures in a row before the next try: one interval for the first,
   * then twice as long after each failure, up to [MAX_BACKOFF]. A sign-in or refused
   * credentials wait on the person, so they are tried at the longest wait: the app reads again
   * as soon as it opens.
   */
  fun backoff(failures: Int, trouble: FailureKind?, intervalMs: Long): Long {
    if (trouble?.waitsOnPerson == true) return maxOf(MAX_BACKOFF, intervalMs)
    if (failures <= 1) return intervalMs
    val doubled = intervalMs shl (failures - 1).coerceAtMost(16)
    return doubled.coerceAtMost(maxOf(MAX_BACKOFF, intervalMs))
  }

  /**
   * Whether a run of the job at [now] reads the cluster of [status]. The job runs about every
   * [intervalMs] and seldom on the minute, so a read is due a third of an interval early.
   */
  fun due(status: ReadStatus?, now: Long, intervalMs: Long): Boolean {
    if (status == null || status.failures == 0) return true
    return now - status.triedAt >= backoff(status.failures, status.trouble, intervalMs) - intervalMs / 3
  }

  /** Whether the content saved at [savedAt] is too recent at [now] to read the cluster again: the app is open on it, or was a moment ago. */
  fun recent(savedAt: Long?, now: Long, intervalMs: Long): Boolean = savedAt != null && now - savedAt in 0 until intervalMs / 3

  /**
   * [status] unless the app itself read the cluster since and saved it at [savedAt]: what failed
   * in the background before that (a sign-in that lapsed, a server that was down) is over.
   */
  fun standing(status: ReadStatus?, savedAt: Long?): ReadStatus? = status?.takeUnless { it.trouble != null && savedAt != null && savedAt > it.triedAt }

  /** The status after a read at [now]: [trouble] null when it worked. */
  fun after(status: ReadStatus?, now: Long, trouble: FailureKind?): ReadStatus =
    if (trouble == null) ReadStatus(now) else ReadStatus(now, (status?.failures ?: 0) + 1, trouble)

  /**
   * A failure stored by a version that kept six coarser kinds, as the kind that says it without
   * claiming more, until the next read: one that did not answer is a read that failed, a
   * certificate is a secure connection that failed. What waited on the person still does.
   */
  fun stored(name: String): FailureKind? =
    when (name) {
      "UNREACHABLE" -> FailureKind.OTHER
      "SIGN_IN" -> FailureKind.SIGN_IN
      "OFFLINE" -> FailureKind.OFFLINE
      "CREDENTIALS" -> FailureKind.CREDENTIALS
      "CERTIFICATE" -> FailureKind.TLS
      "FORBIDDEN" -> FailureKind.FORBIDDEN
      else -> null
    }

  /** Every cluster some widget reports on, each once, in the order the widgets name them. */
  fun clusters(widgets: List<WidgetClusters>, stored: List<StoredCluster>, selected: StoredCluster?): List<StoredCluster> =
    widgets.flatMap { it.resolve(stored, selected) }.distinctBy { it.key }
}
