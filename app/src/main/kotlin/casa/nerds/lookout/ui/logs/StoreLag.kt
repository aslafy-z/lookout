package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.integrations.StoredLine
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * Where a log store stops for a pod whose own log goes on. A collector that is stopped, or that
 * lost a machine, otherwise makes its pods look quiet.
 */
internal object StoreLag {
  /** How long a line may take to reach a store. */
  val LATE: Duration = Duration.ofMinutes(5)

  /** How many containers are asked at most. */
  const val SOURCES = 6

  /** What is read of a log: its first line past a time is enough. */
  const val BYTES = 4096

  /**
   * A marker for each of [sources] whose log has a line past its newest one in [stored] (newest
   * first), at the time of that line. [from] is how far back [stored] goes. Only one the store has
   * nothing recent of is [read], its log from a time on; one that cannot be read says nothing.
   */
  suspend fun marks(sources: List<LogStream>, stored: List<StoredLine>, tagged: Boolean, from: Instant, store: String, now: Instant, read: suspend (LogStream, Instant) -> String): List<LogLine> =
    sources.take(SOURCES).mapNotNull { source ->
      val kept = stored.firstOrNull { (!tagged || it.pod == source.pod) && (it.container == null || source.container == null || it.container == source.container) }?.time ?: from
      if (kept > now.minus(LATE)) return@mapNotNull null
      val text =
        try {
          // The API takes a time to the second: two seconds on, a pod that writes much does not fill the answer with lines the store has.
          read(source, kept.plusSeconds(2))
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          return@mapNotNull null
        }
      val lacks = LogLine.split(text).firstNotNullOfOrNull { LogLine.parse(it).instant }
      val several = sources.count { it.pod == source.pod } > 1
      lacks?.takeIf { it < now.minus(LATE) }?.let { LogMarker.line(source.pod, LogMarker.StoreEnds(store), it, source.container.takeIf { several }) }
    }
}
