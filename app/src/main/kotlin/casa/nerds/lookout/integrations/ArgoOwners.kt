package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.LiveEdit
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** The Argo CD app that manages an object. */
internal object ArgoOwners {
  /** The app that marks an object with its tracking annotation or the instance label. It opens the list of apps until [settled], nothing while Argo CD is not [on]. */
  fun of(labels: Map<String, String>, annotations: Map<String, String>, on: Boolean): Owner? {
    val name = annotations["argocd.argoproj.io/tracking-id"]?.substringBefore(':')?.takeIf { it.isNotEmpty() } ?: labels["argocd.argoproj.io/instance"] ?: return null
    return Owner(IntegrationKind.ARGO_CD, name, label(name), ArgoAppsKey.takeIf { on }, LiveEdit.unknown(label(name)))
  }

  /** [owner] with the page of its app and what its sync policy does with a change, when [apps] holds it. */
  fun settled(owner: Owner, apps: List<ArgoApp>?): Owner = owning(apps, owner.name)?.let { owner.copy(target = key(it), edit = edit(it.drift, owner.label)) } ?: owner

  /**
   * The app of [apps] that [name] names: an app outside Argo CD's own namespace goes by
   * `<namespace>_<name>` in the tracking annotation and the instance label.
   */
  fun owning(apps: List<ArgoApp>?, name: String): ArgoApp? = apps?.firstOrNull { it.metadata.name == name } ?: apps?.firstOrNull { "${it.metadata.namespace}_${it.metadata.name}" == name }

  /** Argo CD reverts a change only with self-heal. */
  private fun edit(drift: ArgoDrift, owner: Txt): LiveEdit =
    when (drift) {
      ArgoDrift.REVERTED -> LiveEdit(txt(R.string.object_gitops_owner, owner), txt(R.string.managed_reverted, owner), txt(R.string.managed_reverted_body))
      ArgoDrift.NEXT_SYNC -> LiveEdit(txt(R.string.object_gitops_owner_next_sync, owner), txt(R.string.managed_next_sync, owner), txt(R.string.managed_in_git))
      ArgoDrift.MANUAL -> LiveEdit(txt(R.string.object_gitops_owner_manual, owner), txt(R.string.managed_drift, owner), txt(R.string.managed_manual_body))
    }

  /** The app at [key] as an owner, null for an object of another kind. */
  fun at(key: ObjectKey): Owner? = if (key.kind == "Application" && key.group == IntegrationPages.ARGO) Owner(IntegrationKind.ARGO_CD, key.name, label(key.name), key) else null

  private fun label(name: String): Txt = txt(R.string.gitops_argo, name)

  private fun key(app: ArgoApp): ObjectKey = ObjectKey("Application", app.metadata.namespace, app.metadata.name, IntegrationPages.ARGO)

  /** The kinds a pod's workload can be ([casa.nerds.lookout.kube.KubePod.workload]), by their group. */
  private val WORKLOADS = mapOf("apps" to setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet"), "batch" to setOf("Job"), "" to setOf("Pod"))

  /**
   * The workloads each app of [apps] manages, from the resources the app lists, with that app
   * as their owner: what an item of Now names its app by without reading the workload. The first
   * app that lists a workload owns it.
   */
  fun workloads(apps: List<ArgoApp>): Map<WorkloadRef, Owner> =
    buildMap {
      apps.forEach { app ->
        val owner = at(key(app)) ?: return@forEach
        app.status.resources.forEach { r ->
          val namespace = r.namespace?.takeIf { it.isNotEmpty() }
          if (!r.hook && namespace != null && r.kind in WORKLOADS[r.group].orEmpty()) putIfAbsent(WorkloadRef(r.kind, namespace, r.name), owner)
        }
      }
    }
}
