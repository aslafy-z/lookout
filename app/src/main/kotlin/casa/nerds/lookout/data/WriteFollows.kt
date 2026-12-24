package casa.nerds.lookout.data

import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.text.Txt
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * How a change that was accepted went, as [follow] reads it on the object [watch] tells, which
 * [seen] is told of each time it moves, with how far it is: green, amber for one that waits for something else or that
 * nobody took, red for one that failed. Null when nothing tells: the object is gone, or the
 * cluster does not let it be watched.
 */
suspend fun howItWent(follow: WriteFollow, watch: () -> Flow<WorkloadLive>, clock: () -> Instant = Instant::now, tick: Long = FOLLOW_TICK, seen: (Txt?) -> Unit = {}): Notice? {
  class Read(val end: WriteEnd?, val on: Txt?)
  val sent = clock()
  var taken = false
  var lost = false
  var end: WriteEnd? = null
  followObject(
      watch,
      read = { obj ->
        taken = taken || follow.taken(obj)
        Read(follow.ended(obj), follow.on(obj))
      },
      going = { it.end == null && (taken || Duration.between(sent, clock()) < WriteFollow.WITHIN) },
      tick = tick,
    )
    .collect { told ->
      if (told == null) lost = true
      else {
        end = told.end
        seen(told.on)
      }
    }
  val known = end
  return when {
    known == null -> if (lost) null else ActionNotices.unsettled(follow.late)
    known.trouble -> ActionNotices.trouble(known.text)
    known.waits -> ActionNotices.unsettled(known.text)
    else -> ActionNotices.done(known.text)
  }
}
