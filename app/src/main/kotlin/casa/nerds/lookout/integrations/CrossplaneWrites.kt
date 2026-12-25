package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The change Lookout asks of Crossplane. */
object CrossplaneWrites {

  /** Tells Crossplane to leave the composite or managed resource at [path] alone, or to act on it again, which goes on with its delete at once when it is [leaving]. [namespace] is empty for one of the whole cluster. */
  data class Pause(val path: String, override val namespace: String, override val name: String, val pause: Boolean, val leaving: Boolean = false) : ModuleWrite {
    override val module
      get() = IntegrationKind.CROSSPLANE

    override val label
      get() = if (pause) R.string.write_crossplane_pause else R.string.write_crossplane_resume

    override val title
      get() = if (pause) R.string.write_pause_title else R.string.write_resume_title

    override val done
      get() = if (pause) R.string.write_pause_done else R.string.write_resume_done

    override val effect
      get() =
        when {
          pause -> R.string.write_crossplane_pause_effect
          leaving -> R.string.write_crossplane_resume_leaving_effect
          else -> R.string.write_crossplane_resume_effect
        }

    override val destructive
      get() = leaving

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent {
      val goes = if (pause) null else CrossplaneDeletes.onResume(api.get(path))
      return api.patch(path, CrossplaneWrites.pause(pause)).copy(caution = goes)
    }
  }

  /** What a person can do to [obj], served at [path]: composites and managed resources are told by their shape, whatever their group. */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    if (!Crossplane.isComposite(obj) && !Crossplane.isManaged(obj)) return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val paused = Crossplane.paused(obj)
    return listOf(Pause(path, obj.text("metadata", "namespace").orEmpty(), name, pause = !paused, leaving = paused && obj.text("metadata", "deletionTimestamp") != null))
  }

  /** The annotation Crossplane reads before it acts on an object; a merge patch removes it with a null. */
  fun pause(pause: Boolean): String =
    buildJsonObject { putJsonObject("metadata") { putJsonObject("annotations") { put(Crossplane.PAUSED, if (pause) JsonPrimitive("true") else JsonNull) } } }.toString()
}
