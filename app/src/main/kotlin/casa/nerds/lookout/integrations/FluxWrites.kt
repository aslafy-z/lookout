package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.annotationsPatch
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.kube.version
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The changes Lookout asks of Flux, each as the flux command line makes it. */
object FluxWrites {

  /** What is reconciled: it decides what a change of it says and offers. */
  enum class Of {
    KUSTOMIZATION,
    RELEASE,
    SOURCE,
    IMAGE_REPOSITORY,
    IMAGE_AUTOMATION,
  }

  /**
   * Asks Flux to reconcile the object at [path] now, [at] being the mark it answers to. With
   * [fetchFirst] it first fetches [source], what the object is made from: else it applies again what
   * it fetched last. A HelmRelease that [gaveUp] has its failures cleared, without which Flux
   * leaves it as it is; [force] makes one upgrade even when nothing changed.
   */
  data class Reconcile(
    val path: String,
    override val namespace: String,
    override val name: String,
    val of: Of,
    val source: Ref? = null,
    val fetchFirst: Boolean = source != null,
    val gaveUp: Boolean = false,
    val force: Boolean = false,
    val at: Instant? = null,
  ) : ModuleWrite {
    override val module
      get() = IntegrationKind.FLUX

    override val label
      get() = if (gaveUp) R.string.write_flux_retry else R.string.write_flux_reconcile

    override val title
      get() = if (gaveUp) R.string.write_flux_retry_title else R.string.write_flux_reconcile_title

    override val done
      get() = if (gaveUp) R.string.write_flux_retry_done else R.string.write_flux_reconcile_done

    override val effect
      get() =
        when {
          gaveUp -> R.string.write_flux_retry_effect
          of == Of.RELEASE -> R.string.write_flux_reconcile_effect_release
          of == Of.SOURCE -> R.string.write_flux_reconcile_effect_source
          of == Of.IMAGE_REPOSITORY -> R.string.write_flux_reconcile_effect_tags
          of == Of.IMAGE_AUTOMATION -> R.string.write_flux_reconcile_effect_images
          else -> R.string.write_flux_reconcile_effect
        }

    override val parts
      get() =
        listOfNotNull(
            if (source != null) WritePart.Option(R.string.write_option_fetch, fetchFirst, copy(fetchFirst = !fetchFirst)) else null,
            if (of == Of.RELEASE) WritePart.Option(R.string.write_option_force, force, copy(force = !force)) else null,
          )
          .let { if (it.isEmpty()) emptyList() else listOf(WritePart.Options(it)) }

    override val leads
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override val follow: WriteFollow?
      get() = at?.let(::Follow)

    override fun askedAt(now: Instant) = copy(at = now)

    override suspend fun send(api: WriteApi): Sent {
      val at = at ?: Instant.now()
      val ahead = if (fetchFirst && source != null) fetched(api, source, at) else emptyList()
      return api.patch(path, reconcile(at, reset = gaveUp, force = force)).copy(ahead = ahead)
    }
  }

  /** Suspends the Flux object at [path], or resumes it: Flux then reconciles it, [at] being the mark it answers to. */
  data class Suspend(val path: String, override val namespace: String, override val name: String, val of: Of, val suspend: Boolean, val at: Instant? = null) : ModuleWrite {
    override val module
      get() = IntegrationKind.FLUX

    override val label
      get() = if (suspend) R.string.write_flux_suspend else R.string.write_flux_resume

    override val title
      get() = if (suspend) R.string.write_suspend_title else R.string.write_resume_title

    override val done
      get() = if (suspend) R.string.write_suspend_done else R.string.write_resume_done

    override val effect
      get() =
        when {
          !suspend ->
            when (of) {
              Of.KUSTOMIZATION -> R.string.write_flux_resume_effect
              Of.RELEASE -> R.string.write_flux_resume_effect_release
              Of.SOURCE -> R.string.write_flux_resume_effect_source
              Of.IMAGE_REPOSITORY -> R.string.write_flux_resume_effect_tags
              Of.IMAGE_AUTOMATION -> R.string.write_flux_resume_effect_images
            }
          of == Of.SOURCE -> R.string.write_flux_suspend_effect_source
          of == Of.IMAGE_REPOSITORY -> R.string.write_flux_suspend_effect_tags
          of == Of.IMAGE_AUTOMATION -> R.string.write_flux_suspend_effect_images
          else -> R.string.write_flux_suspend_effect
        }

    override val heldInGit
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override val specField
      get() = "suspend"

    override val follow: WriteFollow?
      get() = at?.takeIf { !suspend }?.let(::Follow)

    override fun askedAt(now: Instant) = copy(at = now)

    override suspend fun send(api: WriteApi): Sent = api.patch(path, if (suspend) suspended() else resumed(at ?: Instant.now()))
  }

  /** How the reconcile asked [at] went: Flux writes that mark in the status once its attempt is over. */
  private class Follow(private val at: Instant) : WriteFollow {
    override val going
      get() = txt(R.string.write_flux_going)

    override val late
      get() = txt(R.string.write_flux_late)

    override fun taken(obj: JsonObject) = handled(obj, at) || FluxPages.fluxReconciling(obj)

    override fun ended(obj: JsonObject): WriteEnd? = if (!handled(obj, at) || FluxPages.fluxReconciling(obj)) null else FluxPages.reconciled(obj)
  }

  /** What a person can do to [obj], of the kind [of] says, served at [path], given its state. */
  fun actions(obj: JsonObject, path: String, of: Of): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    // Nothing is fetched of an OCI HelmRepository: it is an address.
    if (of == Of.SOURCE && address(obj)) return emptyList()
    val suspended = FluxPages.fluxSuspended(obj)
    // An image automation clones its Git repository itself: what Flux fetched of it is not what it reads.
    val source = if (of == Of.IMAGE_AUTOMATION) null else FluxPages.fluxFetches(obj)
    // A suspended object ignores a reconcile request: resuming it is what reconciles it.
    return listOfNotNull(
      if (suspended) null else Reconcile(path, namespace, name, of, source, gaveUp = of == Of.RELEASE && FluxPages.gaveUp(obj)),
      Suspend(path, namespace, name, of, suspend = !suspended),
    )
  }

  /**
   * Has Flux fetch [source], after what it is itself made from (a chart comes from a repository),
   * and waits [FETCH] at most for each. One that is suspended, fails or is later than that is an
   * error: what would be applied is what Flux had before. One that was already handled [at] (a send
   * that failed after it) takes a new mark, without which it would fetch nothing.
   */
  private suspend fun fetched(api: WriteApi, source: Ref, at: Instant): List<Sent> {
    val kind = source.kind
    val path = "/apis/${FluxPages.SOURCE}/${api.version(FluxPages.SOURCE, kind)}/namespaces/${ApiPath.segment(source.namespace.orEmpty())}/${FluxModule.SOURCES.getValue(kind)}/${ApiPath.segment(source.name)}"
    val obj = api.get(path)
    if (address(obj)) return emptyList()
    val ahead = FluxPages.fluxFetches(obj)?.let { fetched(api, it, at) }.orEmpty()
    checkTxt(!FluxPages.fluxSuspended(obj)) { txt(R.string.write_flux_source_suspended, kind, source.name) }
    val mark = if (handled(obj, at)) Instant.now() else at
    val sent = api.patch(path, reconcile(mark))
    api.until(path, FETCH, txt(R.string.write_flux_source_late, kind, source.name)) { handled(it, mark) }?.let(FluxPages::reconciled)?.let { end -> checkTxt(!end.trouble) { txt(R.string.write_flux_source_failed, kind, source.name, end.text) } }
    return ahead + sent
  }

  private val FETCH: Duration = Duration.ofSeconds(30)

  /** Whether [source] is a HelmRepository of type `oci`, which its controller has nothing to fetch from. */
  private fun address(source: JsonObject) = source.text("spec", "type") == "oci"

  /** Whether Flux is done with the reconcile asked of [obj] [at], or with one asked since. */
  internal fun handled(obj: JsonObject, at: Instant): Boolean {
    val last = obj.text("status", "lastHandledReconcileAt") ?: return false
    return last == "$at" || runCatching { Instant.parse(last) }.getOrNull()?.isAfter(at) == true
  }

  /** What `flux reconcile` sends; [force] and [reset], a HelmRelease's, must carry the same time. */
  internal fun reconcile(at: Instant, reset: Boolean = false, force: Boolean = false): String =
    annotationsPatch(*listOfNotNull(REQUESTED to "$at", if (reset) "reconcile.fluxcd.io/resetAt" to "$at" else null, if (force) "reconcile.fluxcd.io/forceAt" to "$at" else null).toTypedArray())

  /** What `flux suspend` changes. */
  internal fun suspended(): String = buildJsonObject { putJsonObject("spec") { put("suspend", true) } }.toString()

  /** What `flux resume` changes, with the mark that tells when Flux is done with it. */
  internal fun resumed(at: Instant): String =
    buildJsonObject {
        putJsonObject("metadata") { putJsonObject("annotations") { put(REQUESTED, "$at") } }
        putJsonObject("spec") { put("suspend", false) }
      }
      .toString()

  private const val REQUESTED = "reconcile.fluxcd.io/requestedAt"
}
