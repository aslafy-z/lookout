package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.store.StoredCluster

/** Which clusters a widget reports on. */
sealed interface WidgetClusters {
  /** The cluster in use in the app, whichever it is. */
  data object InUse : WidgetClusters

  /** Every stored cluster, the one in use first. */
  data object All : WidgetClusters

  /** These clusters, by key, in the order the phone stores them. */
  data class Chosen(val keys: Set<String>) : WidgetClusters

  /** The clusters this choice names now, given what is [stored] and [selected]. */
  fun resolve(stored: List<StoredCluster>, selected: StoredCluster?): List<StoredCluster> =
    when (this) {
      InUse -> listOfNotNull(selected)
      All -> listOfNotNull(selected) + stored.filter { it.key != selected?.key }
      is Chosen -> stored.filter { it.key in keys }
    }

  /** As kept in the widget's settings. */
  val stored: String
    get() =
      when (this) {
        InUse -> IN_USE
        All -> ALL
        is Chosen -> keys.sorted().joinToString(SEPARATOR)
      }

  companion object {
    private const val IN_USE = "in-use"
    private const val ALL = "all"

    /** Cluster keys are `<file id>/<context>`; a context may hold any character but a newline. */
    private const val SEPARATOR = "\n"

    fun of(stored: String?): WidgetClusters =
      when (stored) {
        null,
        IN_USE -> InUse
        ALL -> All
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

/** What stopped the last background read of a cluster, in the few kinds a widget has room for. */
enum class ReadTrouble {
  /** The API server did not answer, or answered with an error. */
  UNREACHABLE,

  /** Nobody is signed in: a sign-in needs the person, in the app. */
  SIGN_IN,

  /** The phone had no network. */
  OFFLINE,

  /** The server refused the credentials of the kubeconfig or the talosconfig, or their certificate ended. */
  CREDENTIALS,

  /** The server's certificate was not trusted, not for its name, or expired. */
  CERTIFICATE,

  /** The credentials may connect, not read what Now reads. */
  FORBIDDEN;

  /** Whether only the person can end it, in the app: it is tried at the longest wait. */
  val waitsOnPerson: Boolean
    get() = this == SIGN_IN || this == CREDENTIALS

  companion object {
    fun of(kind: FailureKind): ReadTrouble =
      when (kind) {
        FailureKind.OFFLINE -> OFFLINE
        FailureKind.SIGN_IN -> SIGN_IN
        FailureKind.CREDENTIALS,
        FailureKind.CERTIFICATE_ENDED,
        FailureKind.CLIENT_REFUSED,
        FailureKind.TALOS_CREDENTIALS -> CREDENTIALS
        FailureKind.UNTRUSTED,
        FailureKind.WRONG_NAME,
        FailureKind.SERVER_EXPIRED,
        FailureKind.TLS -> CERTIFICATE
        FailureKind.FORBIDDEN -> FORBIDDEN
        FailureKind.NO_NAME,
        FailureKind.REFUSED,
        FailureKind.NO_ANSWER,
        FailureKind.SERVER,
        FailureKind.OTHER -> UNREACHABLE
      }
  }
}

/** How the background reads of one cluster went: when it was last tried, and how many tries in a row failed and why. */
data class ReadStatus(val triedAt: Long = 0, val failures: Int = 0, val trouble: ReadTrouble? = null)

object RefreshSchedule {
  /** A cluster that keeps failing is read no less often than this. */
  const val MAX_BACKOFF = 4 * 60 * 60_000L

  /** The job for [widgets] widgets on the home screen: none without a widget, or with the refresh off. */
  fun job(widgets: Int, interval: RefreshInterval, unmeteredOnly: Boolean): RefreshJob? =
    if (widgets == 0 || interval == RefreshInterval.OFF) null else RefreshJob(interval.millis, unmeteredOnly)

  /**
   * The wait after [failures] failures in a row before the next try: one interval for the first,
   * then twice as long after each failure, up to [MAX_BACKOFF]. A sign-in or refused
   * credentials wait on the person, so they are tried at the longest wait: the app reads again
   * as soon as it opens.
   */
  fun backoff(failures: Int, trouble: ReadTrouble?, intervalMs: Long): Long {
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

  /** The status after a read at [now]: [trouble] null when it worked. */
  fun after(status: ReadStatus?, now: Long, trouble: ReadTrouble?): ReadStatus =
    if (trouble == null) ReadStatus(now) else ReadStatus(now, (status?.failures ?: 0) + 1, trouble)

  /** Every cluster some widget reports on, each once, in the order the widgets name them. */
  fun clusters(widgets: List<WidgetClusters>, stored: List<StoredCluster>, selected: StoredCluster?): List<StoredCluster> =
    widgets.flatMap { it.resolve(stored, selected) }.distinctBy { it.key }
}
