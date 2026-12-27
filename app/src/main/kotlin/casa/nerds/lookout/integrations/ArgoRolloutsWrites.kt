package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoRollouts.Phase
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.lock
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The changes Lookout asks of Argo Rollouts, written as its plugin of kubectl writes them: in the status of a Rollout, or as the `paused` or the `restartAt` of its spec. */
object ArgoRolloutsWrites {

  /** Where the update of a Rollout waits: its version, its step and its pauses. */
  data class Place(val version: String?, val step: Int, val pauses: List<String>)

  /** What a promotion leads to. */
  enum class Goes {
    /** To the step after the one that waits. */
    NEXT,
    /** To its end: no step is left. */
    LAST,
    /** To the switch of a blue-green update. */
    SWITCH,
    /** On from a pause that is no step of its own. */
    ON,
  }

  /** Lets an update go on from where it waits, [from], to the step [next] when there is one, or [full]: past all that is left of it. [skips] when there are steps to pass. */
  data class Promote(
    val path: String,
    override val namespace: String,
    override val name: String,
    val from: Place,
    val goes: Goes,
    val next: String? = null,
    val skips: Boolean = false,
    val full: Boolean = false,
  ) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_ROLLOUTS

    override val label
      get() = R.string.write_rollouts_promote

    override val title
      get() = R.string.write_rollouts_promote_title

    override val done
      get() = R.string.write_rollouts_promote_done

    override val effect
      get() =
        when {
          full -> R.string.write_rollouts_promote_full_effect
          goes == Goes.LAST -> R.string.write_rollouts_promote_last_effect
          goes == Goes.SWITCH -> R.string.write_rollouts_promote_switch_effect
          else -> R.string.write_rollouts_promote_effect
        }

    override val parts
      get() =
        listOfNotNull(
          next?.takeIf { !full }?.let { WritePart.Names(txt(R.string.write_rollouts_next, it)) },
          if (skips) WritePart.Options(listOf(WritePart.Option(R.string.write_rollouts_full, full, copy(full = !full)))) else null,
        )

    override val leads
      get() = true

    override val movesPods
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE", "status")

    override suspend fun send(api: WriteApi): Sent {
      val now = api.get(path)
      checkTxt(place(now) == from) { txt(R.string.write_rollouts_moved_on) }
      return api.patch("$path/status", if (full) promoteFully(now) else promote(now))
    }
  }

  /** Stops the update to [version], or starts it again once it was stopped ([retry]). */
  data class Abort(val path: String, override val namespace: String, override val name: String, val version: String?, val retry: Boolean = false) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_ROLLOUTS

    override val label
      get() = if (retry) R.string.write_rollouts_retry else R.string.write_rollouts_abort

    override val title
      get() = if (retry) R.string.write_flux_retry_title else R.string.write_rollouts_abort_title

    override val done
      get() = if (retry) R.string.write_flux_retry_done else R.string.write_rollouts_abort_done

    override val effect
      get() = if (retry) R.string.write_rollouts_retry_effect else R.string.write_rollouts_abort_effect

    override val leads
      get() = retry

    override val movesPods
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE", "status")

    override suspend fun send(api: WriteApi): Sent {
      val now = api.get(path)
      checkTxt(asked(now) == version && ArgoRollouts.updating(now) && aborted(now) == retry) { txt(R.string.write_rollouts_moved_on) }
      return api.patch("$path/status", abort(!retry))
    }
  }

  /** Holds a Rollout where it is, or lets it go on. [green] when it switches from one version to the other at once. */
  data class Pause(val path: String, override val namespace: String, override val name: String, val pause: Boolean, val green: Boolean = false) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_ROLLOUTS

    override val label
      get() = if (pause) R.string.write_rollout_pause else R.string.write_rollout_resume

    override val title
      get() = if (pause) R.string.write_rollout_pause_title else R.string.write_rollout_resume_title

    override val done
      get() = if (pause) R.string.write_rollout_pause_done else R.string.write_rollout_resume_done

    override val effect
      get() =
        when {
          !pause -> R.string.write_rollout_resume_effect
          green -> R.string.write_rollouts_pause_green_effect
          else -> R.string.write_rollouts_pause_effect
        }

    override val leads
      get() = !pause

    override val seldom
      get() = pause

    override val movesPods
      get() = !pause

    override val heldInGit
      get() = true

    override val specField
      get() = "paused"

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, ArgoRolloutsWrites.pause(pause))
  }

  /** What a restart does to the pods of a Rollout. */
  enum class Reach {
    /** It stops them in turns. */
    TURNS,
    /** It may stop them all at once. */
    ALL,
    /** None of them, before more are ready. */
    NONE,
  }

  /** Has the pods of a Rollout made again, at most [atOnce] at a time. [seldom] during an update, which brings new ones itself. */
  data class Restart(
    val path: String,
    override val namespace: String,
    override val name: String,
    val reach: Reach,
    val atOnce: Int,
    override val seldom: Boolean = false,
  ) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_ROLLOUTS

    override val label
      get() = R.string.write_restart

    override val title
      get() = R.string.write_restart_title

    override val done
      get() = R.string.write_restart_done

    override val effect
      get() =
        when (reach) {
          Reach.TURNS -> R.string.write_rollouts_restart_effect
          Reach.ALL -> R.string.write_rollouts_restart_all_effect
          Reach.NONE -> R.string.write_rollouts_restart_none_effect
        }

    override val detail
      get() = R.string.write_rollouts_restart_detail.takeIf { reach != Reach.NONE }

    override val parts
      get() = listOfNotNull(if (reach == Reach.TURNS) WritePart.Names(plural(R.plurals.write_rollouts_restart_at_once, atOnce, atOnce)) else null)

    override val movesPods
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, restart(api.clusterNow()))
  }

  /**
   * What a person can do to the Rollout [obj] served at [path], given where its update is. One paused
   * in its spec is not aborted: the update of a canary stands still until it is resumed.
   */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    if (obj.text("metadata", "deletionTimestamp") != null) return emptyList()
    val phase = ArgoRollouts.standing(obj).phase
    val abort = Abort(path, namespace, name, asked(obj), retry = phase == Phase.ABORTED).takeIf { ArgoRollouts.updating(obj) && aborted(obj) == it.retry }
    val pause = Pause(path, namespace, name, pause = phase != Phase.STOPPED, green = obj.at("spec", "strategy", "blueGreen") != null)
    val again = restart(obj, path, namespace, name)
    return when (phase) {
      Phase.REFUSED -> emptyList()
      Phase.ABORTED,
      Phase.FAILED -> listOfNotNull(abort, again)
      Phase.STOPPED -> listOf(pause)
      Phase.WAITS -> listOfNotNull(promotion(obj, path, namespace, name), abort, again)
      Phase.PAUSED -> listOfNotNull(promotion(obj, path, namespace, name), abort, pause, again)
      Phase.MOVING,
      Phase.DONE -> listOfNotNull(abort, pause, again)
    }
  }

  /** None without pods, nor while the one before is not over: its controller would start again with the pods it has just replaced. */
  private fun restart(obj: JsonObject, path: String, namespace: String, name: String): Restart? {
    val wanted = ArgoRollouts.wanted(obj)
    if (wanted == 0 || ArgoRollouts.restart(obj) != null) return null
    val atOnce = ArgoRollouts.atOnce(obj)
    val reach = if (ArgoRollouts.short(obj)) Reach.NONE else if (atOnce >= wanted) Reach.ALL else Reach.TURNS
    return Restart(path, namespace, name, reach, atOnce, seldom = ArgoRollouts.updating(obj))
  }

  private fun promotion(obj: JsonObject, path: String, namespace: String, name: String): Promote? {
    val from = place(obj)
    val pauses = obj.list("status", "pauseConditions").mapNotNull { it.text("reason") }
    if (pauses.isEmpty()) return null
    val left = ArgoRollouts.steps(obj).drop(from.step + 1)
    val goes =
      when {
        "BlueGreenPause" in pauses -> Goes.SWITCH
        "CanaryPauseStep" !in pauses && !unsure(obj) -> Goes.ON
        left.isEmpty() -> Goes.LAST
        else -> Goes.NEXT
      }
    val next = left.firstOrNull()?.takeIf { goes == Goes.NEXT }?.let { ArgoRollouts.named(it, ArgoRollouts.whole(obj)) }
    // A switch that comes by itself after a delay: ending its pause starts the delay again, only a full promotion switches now.
    val timed = goes == Goes.SWITCH && obj.text("spec", "strategy", "blueGreen", "autoPromotionEnabled") != "false"
    return Promote(path, namespace, name, from, goes, next, skips = left.isNotEmpty(), full = timed)
  }

  /** The version [obj] is on its way to. */
  private fun asked(obj: JsonObject): String? = obj.text("status", "currentPodHash")

  private fun aborted(obj: JsonObject): Boolean = obj.text("status", "abort") == "true"

  private fun place(obj: JsonObject): Place = Place(asked(obj), ArgoRollouts.reached(obj), obj.list("status", "pauseConditions").map { "${it.text("reason")} ${it.text("startTime")}" })

  /** Whether the analysis of the step [obj] is at could not say: that step has to be passed too, or the next pause would hold the update for good. */
  private fun unsure(obj: JsonObject): Boolean = obj.text("status", "canary", "currentStepAnalysisRunStatus", "status") == "Inconclusive" && obj.text("status", "controllerPause") == "true"

  /** Ends the pauses [now] is at. */
  fun promote(now: JsonObject): String =
    buildJsonObject {
        lock(now)
        putJsonObject("status") {
          put("pauseConditions", JsonNull)
          if (unsure(now)) {
            put("controllerPause", false)
            put("currentStepIndex", (ArgoRollouts.reached(now) + 1).coerceAtMost(ArgoRollouts.steps(now).size))
          }
        }
      }
      .toString()

  /** Has [now] go to its new version past its steps, its pauses and its analyses. */
  fun promoteFully(now: JsonObject): String =
    buildJsonObject {
        lock(now)
        putJsonObject("status") { put("promoteFull", true) }
      }
      .toString()

  fun abort(abort: Boolean): String = buildJsonObject { putJsonObject("status") { put("abort", abort) } }.toString()

  /** Asks for the pods made before [now] to be replaced. */
  fun restart(now: Instant): String = buildJsonObject { putJsonObject("spec") { put("restartAt", now.truncatedTo(ChronoUnit.SECONDS).toString()) } }.toString()

  fun pause(pause: Boolean): String = buildJsonObject { putJsonObject("spec") { put("paused", pause) } }.toString()
}
