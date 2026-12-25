package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonObject

/** The change Lookout asks of KEDA. */
object KedaWrites {

  /** Has KEDA leave what the object at [path] scales, or starts for a ScaledJob, as it is, or follow its triggers again. [resting] when its workload may have no replica now; [clears] when a resume deletes the Jobs of an earlier version of the ScaledJob, which a pause leaves. */
  data class Pause(val path: String, override val namespace: String, override val name: String, val kind: String, val pause: Boolean, val resting: Boolean = false, val clears: Boolean = false) : ModuleWrite {
    override val module
      get() = IntegrationKind.KEDA

    override val label
      get() = if (pause) R.string.write_keda_pause else R.string.write_keda_resume

    override val title
      get() = if (pause) R.string.write_pause_title else R.string.write_resume_title

    override val done
      get() = if (pause) R.string.write_pause_done else R.string.write_resume_done

    override val effect
      get() =
        when {
          kind == Keda.JOB -> if (pause) R.string.write_keda_pause_job_effect else R.string.write_keda_resume_job_effect
          !pause -> R.string.write_keda_resume_effect
          resting -> R.string.write_keda_pause_rest_effect
          else -> R.string.write_keda_pause_effect
        }

    override val parts
      get() = if (clears) listOf(WritePart.Risk(R.string.write_keda_resume_job_risk)) else emptyList()

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, pause(pause))
  }

  /** What a person can do to [obj], a [kind] of KEDA served at [path]. */
  fun actions(kind: String, obj: JsonObject, path: String): List<ModuleWrite> {
    if (kind != Keda.OBJECT && kind != Keda.JOB) return emptyList()
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val paused = Keda.paused(obj, kind)
    val least = obj.at("spec").let { it.int("idleReplicaCount") ?: it.int("minReplicaCount") ?: 0 }
    return listOf(Pause(path, namespace, name, kind, pause = !paused, resting = kind == Keda.OBJECT && !paused && least == 0 && obj.condition("Active").text("status") == "False", clears = kind == Keda.JOB && paused && !Keda.gradual(obj.at("spec"))))
  }

  /** The annotations KEDA reads before it scales. A resume removes the one that holds a count of replicas too: either is a pause. */
  fun pause(pause: Boolean): String =
    buildJsonObject {
        putJsonObject("metadata") {
          putJsonObject("annotations") {
            put(Keda.PAUSED, if (pause) JsonPrimitive("true") else JsonNull)
            if (!pause) put(Keda.PAUSED_AT, JsonNull)
          }
        }
      }
      .toString()
}
