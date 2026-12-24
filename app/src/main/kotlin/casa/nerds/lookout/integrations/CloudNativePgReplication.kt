package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Duration
import kotlinx.serialization.json.JsonObject

/**
 * How far the replicas of a CloudNativePG Cluster are behind its primary, as the primary's own
 * instance manager tells it on its status port, which `kubectl cnpg status` reads too. One
 * request through the API server, with no metrics store.
 */
internal object CloudNativePgReplication {
  private const val PORT = 8000

  /** Less than this on a replica is the traffic of the moment: a segment of the write-ahead log, a few seconds. */
  private const val BYTES = 16L * 1024 * 1024
  private val TIME: Duration = Duration.ofSeconds(10)

  /** What a replica has not replayed: [bytes] of the write-ahead log, written [time] ago (null when not told). */
  data class Lag(val bytes: Long, val time: Duration?) {
    /** Whether it is more than the traffic of the moment. */
    val behind: Boolean
      get() = bytes >= BYTES || (time != null && time >= TIME)

    val said: Txt
      get() = txt(R.string.intg_replica_behind, listOfNotNull(KindPages.bytes("$bytes"), time?.takeIf { !it.isZero }?.let(ObjectFacts::age)).joinToString(", "))
  }

  /** The [Lag] of each replica that streams from [primary], by its name; null when that cannot be read. */
  suspend fun read(namespace: String, primary: String, get: suspend (String) -> JsonObject): Map<String, Lag>? {
    // An instance manager that serves its status without TLS refuses the first one.
    for (scheme in listOf("https", "http")) {
      try {
        return of(get("/api/v1/namespaces/$namespace/pods/$scheme:$primary:$PORT/proxy/pg/status"))
      } catch (e: KubeApiException) {
        if (e.code == 403 || e.code == 404) return null
      } catch (_: IOException) {
        return null
      }
    }
    return null
  }

  /** The same from [status], what an instance says of itself; null when it is no primary, or does not say how far it is. */
  fun of(status: JsonObject): Map<String, Lag>? {
    if (status.text("isPrimary") != "true") return null
    val at = position(status.text("currentLsn")) ?: return null
    return status
      .list("replicationInfo")
      .mapNotNull { r ->
        val name = r.text("applicationName") ?: return@mapNotNull null
        val replayed = position(r.text("replayLsn")) ?: return@mapNotNull null
        name to Lag((at - replayed).coerceAtLeast(0), time(r.text("replayLag")))
      }
      .toMap()
  }

  /** What the page says of the replica [name] given [lags], and whether it needs a look. */
  fun line(name: String, lags: Map<String, Lag>): Pair<Txt, Boolean> {
    val lag = lags[name] ?: return txt(R.string.intg_replica_not_streaming) to true
    return if (lag.behind) lag.said to true else txt(R.string.intg_replica_up_to_date) to false
  }

  /** What to say before [name] is promoted, given [lags], null when they could not be read; null when it is up to date. */
  fun caution(name: String, lags: Map<String, Lag>?): Txt? {
    if (lags == null) return txt(R.string.write_promote_lag_unknown, name)
    val lag = lags[name] ?: return txt(R.string.write_promote_not_streaming, name)
    return if (lag.behind) txt(R.string.write_promote_lag, raw(name), lag.said) else null
  }

  /** A position in the write-ahead log (`42/94000000`) in bytes. */
  internal fun position(lsn: String?): Long? {
    val (high, low) = lsn?.split('/')?.takeIf { it.size == 2 } ?: return null
    return (high.toLongOrNull(16) ?: return null).shl(32) + (low.toLongOrNull(16) ?: return null)
  }

  /** An interval as PostgreSQL writes it (`00:00:12.345678`, `1 day 02:03:04`); null for one that does not read. */
  internal fun time(interval: String?): Duration? {
    val (days, h, m, s) = INTERVAL.matchEntire(interval.orEmpty().trim())?.destructured ?: return null
    return Duration.ofDays(days.toLongOrNull() ?: 0).plusHours(h.toLong()).plusMinutes(m.toLong()).plusSeconds(s.toLong())
  }

  private val INTERVAL = Regex("""(?:(\d+) days? )?(\d+):(\d\d):(\d\d)(?:\.\d+)?""")
}
