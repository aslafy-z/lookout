package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.lock
import casa.nerds.lookout.kube.text
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The change Lookout asks of cert-manager, as the cmctl command line makes it. */
object CertManagerWrites {

  /** Has cert-manager issue the Certificate at [path] again. */
  data class Renew(val path: String, override val namespace: String, override val name: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.CERT_MANAGER

    override val label
      get() = R.string.write_renew

    override val title
      get() = R.string.write_renew_title

    override val effect
      get() = R.string.write_renew_effect

    // Written to the object's status, which its operator keeps behind the status subresource.
    override val admission
      get() = AdmissionOp("UPDATE", "status")

    override suspend fun send(api: WriteApi): Sent = api.patch("$path/status", renew(api.get(path), Instant.now()))
  }

  /** What a person can do to the Certificate [obj] served at [path]. */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    return listOf(Renew(path, namespace, name))
  }

  /**
   * What `cmctl renew` writes to the status of [current], the Certificate as it is now: an
   * Issuing condition, which cert-manager answers by issuing again. A JSON merge patch replaces
   * the whole list, so the other conditions are sent back as they are.
   */
  fun renew(current: JsonObject, now: Instant): String {
    val conditions = (current.at("status", "conditions") as? JsonArray).orEmpty()
    val issuing = conditions.firstOrNull { (it as? JsonObject)?.text("type") == "Issuing" } as? JsonObject
    val condition = buildJsonObject {
      put("type", "Issuing")
      put("status", "True")
      put("reason", "ManuallyTriggered")
      put("message", "Certificate re-issuance manually triggered")
      // The time the status last changed: kept when the condition was True already.
      put("lastTransitionTime", issuing?.takeIf { it.text("status") == "True" }?.text("lastTransitionTime") ?: now.truncatedTo(ChronoUnit.SECONDS).toString())
      current.at("metadata", "generation")?.let { put("observedGeneration", it) }
    }
    return buildJsonObject {
      lock(current)
      putJsonObject("status") { put("conditions", JsonArray(conditions.filter { it !== issuing } + condition)) }
    }.toString()
  }
}
