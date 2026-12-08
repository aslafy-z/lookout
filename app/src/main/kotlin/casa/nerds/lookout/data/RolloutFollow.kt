package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Rollouts
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile

/**
 * The rollout of a workload of [kind] for as long as it runs, from [watch] (a
 * [ClusterData.workloadWatch], started again when the API server closes it or it fails). When
 * the rollout is over its last state, complete, stays for [shown] ms and the flow ends. It ends
 * at once, on a null, when the workload is gone or the cluster does not let it be watched.
 */
fun followRollout(kind: String, watch: () -> Flow<WorkloadLive>, shown: Long = ROLLOUT_DONE_SHOWN, retry: Long = ROLLOUT_RETRY): Flow<Rollout?> = flow {
  var wait = retry
  while (true) {
    var last: Rollout? = null
    var told = false
    try {
      watch()
        .map { live -> live.obj?.let { Rollouts.of(kind, it, live.replicaSets.values.toList()) } }
        .transformWhile { rollout ->
          emit(rollout)
          rollout.rolls()
        }
        .collect { rollout ->
          last = rollout
          told = true
          emit(rollout)
        }
      wait = retry
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      if (e is KubeApiException && e.code in NOT_WATCHABLE) {
        emit(null)
        return@flow
      }
      delay(wait)
      wait = (wait * 2).coerceAtMost(ROLLOUT_RETRY_MAX)
      continue
    }
    if (told && !last.rolls()) {
      if (last != null) delay(shown)
      return@flow
    }
  }
}

/** Something still moves: a rollout under way, held or failed, or one whose last pods are not available yet. */
private fun Rollout?.rolls(): Boolean = this != null && (running || settling)

/** How long a page says that a rollout is complete before it folds the block away. */
const val ROLLOUT_DONE_SHOWN = 4_000L

private const val ROLLOUT_RETRY = 1_000L

private const val ROLLOUT_RETRY_MAX = 30_000L

/** Forbidden, not found, method not allowed: a watch that asking again will not open. */
internal val NOT_WATCHABLE = setOf(403, 404, 405)
