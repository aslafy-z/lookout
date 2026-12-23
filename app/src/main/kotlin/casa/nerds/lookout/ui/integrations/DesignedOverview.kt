package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoFollow
import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.WriteAction

/**
 * What the Overview of an object page shows for an object of an integration Lookout designed:
 * its [items], drawn above the sections every object has, and the [sheets] they open.
 */
class DesignedOverview(val items: LazyListScope.() -> Unit, val sheets: @Composable () -> Unit = {})

/**
 * The designed Overview of [designed], with the reads it needs, or null when there is none or
 * its integration is turned off: the page is then the one of any object. An Argo CD app's
 * Overview leads with what [argo] follows of it and leads to its Resources tab, [managed] once
 * worked out, through [openResources]. A change it offers (an Argo CD rollback) goes
 * to [onWrite], which confirms it as every write of the page.
 */
@Composable
fun designedOverview(designed: DesignedObject?, readOnly: Boolean, navigate: (NavKey) -> Unit, argo: ArgoFollow = ArgoFollow(), managed: Managed? = null, openResources: (ManagedFilter) -> Unit = {}, onWrite: (WriteAction) -> Unit): DesignedOverview? =
  when (designed) {
    null -> null
    is DesignedObject.Application ->
      if (!integrationOn(IntegrationKind.ARGO_CD)) null
      else
        argoAppOverview(designed.app, designed.view, readOnly, argo, navigate, managed, openResources) { entry ->
          onWrite(ArgoWrites.Rollback(designed.app.metadata.namespace, designed.app.metadata.name, entry.id, Argo.sources(entry).mapNotNull { it.revision }.joinToString(" ") { Argo.short(it) }))
        }
    is DesignedObject.CephClusterObject -> if (integrationOn(IntegrationKind.ROOK_CEPH)) cephClusterOverview(designed.cluster, navigate) else null
    is DesignedObject.CephPool -> if (integrationOn(IntegrationKind.ROOK_CEPH)) cephPoolOverview(designed, navigate) else null
  }
