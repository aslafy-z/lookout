package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.annotationsPatch
import casa.nerds.lookout.kube.text
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The changes Lookout asks of Flux, each as the flux command line makes it. */
object FluxWrites {

  /** Asks Flux to reconcile the object at [path] now; [force] makes a HelmRelease ([helm]) upgrade even when nothing changed. */
  data class Reconcile(val path: String, override val namespace: String, override val name: String, val helm: Boolean, val force: Boolean = false) : ModuleWrite {
    override val module
      get() = IntegrationKind.FLUX

    override val label
      get() = R.string.write_flux_reconcile

    override val title
      get() = R.string.write_flux_reconcile_title

    override val effect
      get() = R.string.write_flux_reconcile_effect

    override val parts
      get() = if (helm) listOf(WritePart.Options(listOf(WritePart.Option(R.string.write_option_force, force, copy(force = !force))))) else emptyList()

    override val leads
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, reconcile(force, Instant.now()))
  }

  /** Suspends the Flux object at [path], or resumes it. */
  data class Suspend(val path: String, override val namespace: String, override val name: String, val suspend: Boolean) : ModuleWrite {
    override val module
      get() = IntegrationKind.FLUX

    override val label
      get() = if (suspend) R.string.write_flux_suspend else R.string.write_flux_resume

    override val title
      get() = if (suspend) R.string.write_flux_suspend_title else R.string.write_flux_resume_title

    override val effect
      get() = if (suspend) R.string.write_flux_suspend_effect else R.string.write_flux_resume_effect

    override val heldInGit
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override val specField
      get() = "suspend"

    override suspend fun send(api: WriteApi): Sent = api.patch(path, FluxWrites.suspend(suspend))
  }

  /** What a person can do to the Kustomization or the HelmRelease ([helm]) [obj] served at [path], given its state. */
  fun actions(obj: JsonObject, path: String, helm: Boolean): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val suspended = obj.text("spec", "suspend") == "true"
    // A suspended object ignores a reconcile request: resuming it is what reconciles it.
    return listOfNotNull(if (suspended) null else Reconcile(path, namespace, name, helm), Suspend(path, namespace, name, suspend = !suspended))
  }

  /** What `flux reconcile` sends; [force] adds the HelmRelease force request, which must carry the same time. */
  fun reconcile(force: Boolean, now: Instant): String =
    annotationsPatch(*listOfNotNull("reconcile.fluxcd.io/requestedAt" to now.toString(), if (force) "reconcile.fluxcd.io/forceAt" to now.toString() else null).toTypedArray())

  /** What `flux suspend` and `flux resume` change. */
  fun suspend(suspend: Boolean): String = buildJsonObject { putJsonObject("spec") { put("suspend", suspend) } }.toString()
}
