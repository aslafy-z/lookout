package casa.nerds.lookout.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

/** Whether every one of [reads] answered its last read, or was refused: one never read has not answered. */
fun answering(vararg reads: Loaded<*>): Boolean = reads.all { it.refused || (it.error == null && it.fetchedAt > 0 && !it.held) }

/**
 * One unit each time [this], whether the reads of a cluster fail, turns from failing to not: the
 * cluster answers again, and what failed with it is worth reading again now.
 */
fun Flow<Boolean>.recoveries(): Flow<Unit> = flow {
  var failing = false
  distinctUntilChanged().collect { now ->
    if (failing && !now) emit(Unit)
    failing = now
  }
}
