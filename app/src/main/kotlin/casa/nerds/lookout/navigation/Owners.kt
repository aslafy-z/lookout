package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** What applied an object and keeps it as its source says: an Argo CD app, a Flux object, a Helm release, or what made it through Crossplane. */
enum class OwnerKind {
  ARGO_APP,
  FLUX_KUSTOMIZATION,
  FLUX_HELM_RELEASE,
  HELM_RELEASE,
  CROSSPLANE,
}

/**
 * The owner of an object, by [name]. [target] is the page that opens it, null when this cluster
 * has no screen for it (its integration is off, or its labels do not say its namespace). [type] is
 * the kind of a Crossplane composite, which each cluster names its own way.
 */
data class Owner(val kind: OwnerKind, val name: String, val target: NavKey?, val type: String = "") {
  /** "Argo CD app media", "Flux Kustomization apps", "Helm release podinfo", "PostgresInstance shop-db". */
  val label: Txt
    get() =
      when (kind) {
        OwnerKind.ARGO_APP -> txt(R.string.gitops_argo, name)
        OwnerKind.FLUX_KUSTOMIZATION -> txt(R.string.gitops_flux, "Kustomization", name)
        OwnerKind.FLUX_HELM_RELEASE -> txt(R.string.gitops_flux, "HelmRelease", name)
        OwnerKind.HELM_RELEASE -> txt(R.string.gitops_helm, name)
        OwnerKind.CROSSPLANE -> txt(R.string.owner_object, type, name)
      }

  /** Whether the owner puts the object back as its source has it, which a change made from the phone has to reckon with. */
  val gitOps: Boolean
    get() = kind != OwnerKind.HELM_RELEASE
}

/** The Flux object whose labels mark what it applied: [namespace] is null when the labels leave it out. */
data class FluxOwner(val kind: String, val namespace: String?, val name: String)

object Owners {
  /** Argo CD marks what it manages with a tracking annotation or the instance label. */
  fun argoApp(labels: Map<String, String>, annotations: Map<String, String>): String? =
    annotations["argocd.argoproj.io/tracking-id"]?.substringBefore(':')?.takeIf { it.isNotEmpty() }
      ?: labels["argocd.argoproj.io/instance"]

  /** Flux labels what a Kustomization applies and what a HelmRelease installs with the name and namespace of that object. */
  fun flux(labels: Map<String, String>): FluxOwner? =
    labels["kustomize.toolkit.fluxcd.io/name"]?.takeIf { it.isNotEmpty() }?.let { FluxOwner("Kustomization", labels["kustomize.toolkit.fluxcd.io/namespace"]?.takeIf { n -> n.isNotEmpty() }, it) }
      ?: labels["helm.toolkit.fluxcd.io/name"]?.takeIf { it.isNotEmpty() }?.let { FluxOwner("HelmRelease", labels["helm.toolkit.fluxcd.io/namespace"]?.takeIf { n -> n.isNotEmpty() }, it) }

  /**
   * The app of [apps] that [name] names: an app outside Argo CD's own namespace goes by
   * `<namespace>_<name>` in the tracking annotation and the instance label.
   */
  fun owningApp(apps: List<ArgoApp>?, name: String): ArgoApp? =
    apps?.firstOrNull { it.metadata.name == name } ?: apps?.firstOrNull { "${it.metadata.namespace}_${it.metadata.name}" == name }

  /** The page of an Argo CD app. */
  fun appKey(app: ArgoApp): ObjectKey = ObjectKey("Application", app.metadata.namespace, app.metadata.name, KnownVersions.ARGO)

  /**
   * Who owns an object, the first that marks it of: the Argo CD app [argo] (its page when [apps]
   * holds it, else the list of apps), the Flux object [flux], what made it through Crossplane
   * ([crossplane]), the Helm release [helm] (given only when Helm stores it). An owner whose integration is off ([argoOn], [fluxOn]) is still named, with
   * no page to open.
   */
  fun of(argo: String?, argoOn: Boolean, apps: List<ArgoApp>?, flux: FluxOwner?, fluxOn: Boolean, helm: HelmReleaseKey?, crossplane: Owner? = null): Owner? =
    when {
      argo != null -> Owner(OwnerKind.ARGO_APP, argo, if (argoOn) owningApp(apps, argo)?.let(::appKey) ?: ArgoAppsKey else null)
      flux != null -> {
        val kustomization = flux.kind == "Kustomization"
        val target = flux.namespace?.takeIf { fluxOn }?.let { ObjectKey(flux.kind, it, flux.name, if (kustomization) IntegrationPages.FLUX_KUSTOMIZE else IntegrationPages.FLUX_HELM) }
        Owner(if (kustomization) OwnerKind.FLUX_KUSTOMIZATION else OwnerKind.FLUX_HELM_RELEASE, flux.name, target)
      }
      crossplane != null -> crossplane
      helm != null -> Owner(OwnerKind.HELM_RELEASE, helm.name, helm)
      else -> null
    }

  /** The kinds a pod's workload can be ([casa.nerds.lookout.kube.KubePod.workload]), by their group. */
  private val WORKLOADS = mapOf("apps" to setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet"), "batch" to setOf("Job"), "" to setOf("Pod"))

  /**
   * The workloads each app of [apps] manages, from the resources the app lists, with that app
   * as their owner: what an item of Now names its app by without reading the workload. The first
   * app that lists a workload owns it.
   */
  fun argoWorkloads(apps: List<ArgoApp>): Map<WorkloadRef, Owner> =
    buildMap {
      apps.forEach { app ->
        val owner = Owner(OwnerKind.ARGO_APP, app.metadata.name, appKey(app))
        app.status.resources.forEach { r ->
          val namespace = r.namespace?.takeIf { it.isNotEmpty() }
          if (!r.hook && namespace != null && r.kind in WORKLOADS[r.group].orEmpty()) putIfAbsent(WorkloadRef(r.kind, namespace, r.name), owner)
        }
      }
    }
}
