package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.WorkloadLive
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.WriteAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * What the Overview of an object page shows for an object of an integration Lookout designed:
 * its [items], drawn above the sections every object has, and the [sheets] they open.
 */
class DesignedOverview(val items: LazyListScope.() -> Unit, val sheets: @Composable () -> Unit = {})

/**
 * What a designed Overview needs of the page it is on: the lists [unfolded] in place, by key, and
 * [onUnfold] that folds or unfolds one; [browse] opens an address outside the app. A change it
 * offers goes to [onWrite], which confirms it as every write of the page.
 */
class PageAround(
  val readOnly: Boolean,
  val gone: Boolean,
  val unfolded: List<String>,
  val onUnfold: (String) -> Unit,
  val navigate: (NavKey) -> Unit,
  val browse: (String) -> Unit,
  val openResources: (ManagedFilter) -> Unit,
  val onWrite: (WriteAction) -> Unit,
)

/** The line above the action bar: what is under way on the object ([inFlight]), or how it ended. */
class ProgressLine(val notice: Notice, val inFlight: Boolean)

/**
 * What the integration of an object gives its page: the [overview], null where the integration is
 * turned off, and the [resources] of its Resources tab. For one whose changes take time, also
 * what is under way: the [line] that tells it, [moving] while a block of the Overview does,
 * the [actions] its state allows now, null for those of the last read, and which of them is [busy].
 * [owns] is false where the page need not read what the object owns through ownerReferences.
 * [shell] is where its own commands run.
 */
class DesignedPart(
  val overview: DesignedOverview? = null,
  val resources: Managed? = null,
  val actions: List<WriteAction>? = null,
  val line: ProgressLine? = null,
  val moving: Boolean = false,
  val owns: Boolean = true,
  val busy: (WriteAction) -> Boolean = { false },
  val shell: PartShell? = null,
)

/** The [pods] an integration keeps to run its commands in, and the [label] of the button that opens a shell in one. */
class PartShell(val label: String, val pods: List<KubePod>)

/** What the integrations give the page of an object they designed ([DesignedObject]), and follow of it between two reads: the page asks this and names none. */
class DesignedPage(scope: CoroutineScope, watch: () -> Flow<WorkloadLive>?, reread: suspend (soon: Boolean) -> Unit, gap: Long) {
  private val argo = ArgoFollower(scope, watch, reread, gap)

  /** The page read [designed]. */
  fun saw(designed: DesignedObject?) {
    if (designed is DesignedObject.Application) argo.saw(designed.app)
  }

  /** The object left the cluster: nothing of it is followed any more. */
  fun ended() = argo.ended()

  /** [action] was sent from the page. True when it is followed from here: its line then takes the place of the notice. */
  fun sent(action: WriteAction): Boolean = argo.sent(action)

  @Composable
  fun part(designed: DesignedObject?, page: PageAround): DesignedPart =
    when (designed) {
      null -> DesignedPart()
      is DesignedObject.Application -> argoAppPart(designed, argo, page)
      is DesignedObject.Project -> argoProjectPart(designed, page)
      is DesignedObject.CephClusterObject -> if (integrationOn(IntegrationKind.ROOK_CEPH)) cephClusterPart(designed.cluster, page.navigate) else DesignedPart()
      is DesignedObject.CephPool -> DesignedPart(if (integrationOn(IntegrationKind.ROOK_CEPH)) cephPoolOverview(designed, page.navigate) else null)
    }
}
