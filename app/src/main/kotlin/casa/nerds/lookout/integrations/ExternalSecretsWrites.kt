package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.annotationsPatch
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The change Lookout asks of External Secrets. */
object ExternalSecretsWrites {
  /** The mark the documentation of External Secrets sets with kubectl: any change of the annotations has the object read again. */
  private const val MARK = "force-sync"

  /** Has the values of the ExternalSecret at [path] read again now; they were at [refreshed], and its Ready condition is [ready] since [since]. */
  data class Refresh(val path: String, override val namespace: String, override val name: String, val refreshed: String? = null, val ready: Boolean = true, val since: String? = null) : ModuleWrite {
    override val module
      get() = IntegrationKind.EXTERNAL_SECRETS

    override val label
      get() = R.string.write_es_refresh

    override val title
      get() = R.string.write_refresh_title

    override val done
      get() = R.string.write_refresh_done

    override val effect
      get() = R.string.write_es_refresh_effect

    override val detail
      get() = R.string.write_es_refresh_detail

    override val leads
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override val follow: WriteFollow
      get() = Follow(refreshed, ready, since)

    override suspend fun send(api: WriteApi): Sent = api.patch(path, annotationsPatch(MARK to Instant.now().epochSecond.toString()))
  }

  /** How a refresh went: External Secrets dates one that succeeds. One that fails as the last did changes nothing of the object: its events alone tell. */
  private class Follow(private val refreshed: String?, private val ready: Boolean, private val since: String?) : WriteFollow {
    override val going
      get() = txt(R.string.write_es_refresh_going)

    override val late
      get() = txt(if (ready) R.string.write_es_refresh_late else R.string.write_es_refresh_still)

    override fun taken(obj: JsonObject) = ended(obj) != null

    override fun ended(obj: JsonObject): WriteEnd? {
      val condition = obj.condition("Ready")
      return when {
        condition.isTrue() -> if (obj.text("status", "refreshTime").let { it == null || it == refreshed }) null else WriteEnd(txt(R.string.write_es_refreshed))
        condition != null && condition.text("lastTransitionTime") != since -> WriteEnd(txt(R.string.es_not_refreshed), trouble = true)
        else -> null
      }
    }
  }

  /** What a person can do to the ExternalSecret [obj] served at [path]: nothing for one that keeps the values it read first. */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    if (!ExternalSecretsPages.refreshes(obj)) return emptyList()
    val ready = obj.condition("Ready")
    return listOf(Refresh(path, namespace, name, obj.text("status", "refreshTime"), ready.isTrue(), ready.text("lastTransitionTime")))
  }
}
