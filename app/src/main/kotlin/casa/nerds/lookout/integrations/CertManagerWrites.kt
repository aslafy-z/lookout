package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.lock
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.Causes
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The change Lookout asks of cert-manager, as the cmctl command line makes it. */
object CertManagerWrites {

  /** Has cert-manager issue the Certificate at [path] again, which is at [revision]; its last issuance failed at [failedAt], null when it did not. */
  data class Renew(val path: String, override val namespace: String, override val name: String, val revision: String? = null, val failedAt: String? = null) : ModuleWrite {
    override val module
      get() = IntegrationKind.CERT_MANAGER

    override val label
      get() = R.string.write_renew

    override val title
      get() = R.string.write_renew_title

    override val done
      get() = R.string.write_renew_done

    override val effect
      get() = R.string.write_renew_effect

    override val parts
      get() = if (failedAt == null) emptyList() else listOf(WritePart.Risk(R.string.write_renew_failed))

    override val follow: WriteFollow
      get() = Follow(revision, failedAt)

    // Written to the object's status, which its operator keeps behind the status subresource.
    override val admission
      get() = AdmissionOp("UPDATE", "status")

    override suspend fun send(api: WriteApi): Sent = api.patch("$path/status", renew(api.get(path), Instant.now()))
  }

  /** How a renewal went: cert-manager counts a revision more once it is issued, and writes when it failed. */
  private class Follow(private val revision: String?, private val failedAt: String?) : WriteFollow {
    override val going
      get() = txt(R.string.write_renew_going)

    override val late
      get() = txt(R.string.write_renew_late)

    // The request is on the object from the start: cert-manager answers it with a new key.
    override fun taken(obj: JsonObject) = obj.text("status", "nextPrivateKeySecretName") != null

    override fun ended(obj: JsonObject): WriteEnd? =
      if (obj.text("status", "revision") != revision) WriteEnd(txt(R.string.write_renew_issued))
      else if (obj.text("status", "lastFailureTime").let { it == null || it == failedAt }) null
      else WriteEnd(txt(R.string.write_renew_not_issued) + CertManagerPages.failedOn(obj)?.let { ": " + Causes.of(it) }.orEmpty(), trouble = true)
  }

  /** What a person can do to the Certificate [obj] served at [path]. */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    return listOf(Renew(path, namespace, name, obj.text("status", "revision"), obj.text("status", "lastFailureTime")))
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
