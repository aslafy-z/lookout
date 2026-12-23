package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.navigation.LiveEdit
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** The Flux object whose labels mark what it applied: [namespace] is null when the labels leave it out. */
internal data class FluxMark(val kind: String, val namespace: String?, val name: String)

/** The Kustomization or the HelmRelease that manages an object. */
internal object FluxOwners {
  /** Flux labels what a Kustomization applies and what a HelmRelease installs with the name and namespace of that object. */
  fun mark(labels: Map<String, String>): FluxMark? =
    labels["kustomize.toolkit.fluxcd.io/name"]?.takeIf { it.isNotEmpty() }?.let { FluxMark("Kustomization", labels["kustomize.toolkit.fluxcd.io/namespace"]?.takeIf { n -> n.isNotEmpty() }, it) }
      ?: labels["helm.toolkit.fluxcd.io/name"]?.takeIf { it.isNotEmpty() }?.let { FluxMark("HelmRelease", labels["helm.toolkit.fluxcd.io/namespace"]?.takeIf { n -> n.isNotEmpty() }, it) }

  /** The owner of [obj]. The Flux object says by its spec what becomes of a change, and the marks of [obj] may take it out. */
  suspend fun of(obj: MarkedObject, reads: OwnerReads): Owner? {
    val mark = mark(obj.labels) ?: return null
    return owner(mark, reads.on(IntegrationKind.FLUX), drift(mark, obj, reads))
  }

  /** What [mark] names, which does [drift] with a change (null when it could not be read), with no page to open while Flux is not [on]. */
  fun owner(mark: FluxMark, on: Boolean, drift: FluxDrift?): Owner {
    val label = txt(R.string.gitops_flux, mark.kind, mark.name)
    return Owner(IntegrationKind.FLUX, mark.name, label, mark.namespace?.takeIf { on }?.let { ObjectKey(mark.kind, it, mark.name, group(mark)) }, edit(drift, label))
  }

  private fun group(mark: FluxMark): String = if (mark.kind == "Kustomization") IntegrationPages.FLUX_KUSTOMIZE else IntegrationPages.FLUX_HELM

  private suspend fun drift(mark: FluxMark, obj: MarkedObject, reads: OwnerReads): FluxDrift? {
    val version = reads.versionOf(group(mark), mark.kind) ?: return null
    val plural = FluxDrift.plural(mark.kind) ?: return null
    val namespace = mark.namespace ?: obj.namespace ?: return null
    return runCatching { reads.kube.raw(ResourceType(mark.kind, group(mark), version, plural, true).path(namespace, mark.name)) }.getOrNull()?.let { FluxDrift.of(mark.kind, it, obj.labels, obj.annotations) }
  }

  /**
   * Flux reverts a change at each reconcile of a Kustomization and of a HelmRelease with drift
   * detection on, unless the object is marked out of it; another HelmRelease keeps it until an upgrade.
   */
  private fun edit(drift: FluxDrift?, owner: Txt): LiveEdit =
    when (drift) {
      is FluxDrift.Reverted -> LiveEdit(txt(R.string.object_gitops_owner_flux_reverted, owner, drift.interval), txt(R.string.managed_reconcile, owner), txt(R.string.managed_reconcile_body, drift.interval))
      FluxDrift.Warned -> LiveEdit(txt(R.string.object_gitops_owner_flux_warned, owner), txt(R.string.managed_drift, owner), txt(R.string.managed_upgrade_drift_body))
      FluxDrift.NextUpgrade -> LiveEdit(txt(R.string.object_gitops_owner_flux_upgrade, owner), txt(R.string.managed_upgrade, owner), txt(R.string.managed_upgrade_body))
      FluxDrift.Suspended -> LiveEdit(txt(R.string.object_gitops_owner_flux_suspended, owner), txt(R.string.managed_suspended, owner), txt(R.string.managed_suspended_body))
      FluxDrift.Left -> LiveEdit(txt(R.string.object_gitops_owner_flux_left, owner), txt(R.string.managed_left, owner), txt(R.string.managed_left_body))
      null -> LiveEdit.unknown(owner)
    }
}
