package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoManaged
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoRefreshState
import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Managed
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the page of an Argo CD app shows of it. While it is refreshed or synced the app is the one
 * its watch tells ([follower]); without a watch, the one the page [read]. Its Resources tab is
 * what it manages merged with its last sync, worked out off the main thread.
 */
@Composable
internal fun argoAppPart(read: DesignedObject.Application, follower: ArgoFollower, page: PageAround): DesignedPart {
  val live by follower.live.collectAsStateWithLifecycle()
  val follow by follower.follow.collectAsStateWithLifecycle()
  val following by follower.following.collectAsStateWithLifecycle()
  val shown = live?.designed ?: read
  val told = if (page.gone) null else ArgoProgress.told(shown.app, follow, Instant.now(), following)
  val orphans = rememberArgoOrphans(shown.app)
  val managed by produceState<Managed?>(null, shown, orphans) { value = withContext(Dispatchers.Default) { ArgoManaged.of(shown.app, shown.view, orphans) } }
  val overview =
    if (!integrationOn(IntegrationKind.ARGO_CD)) null
    else
      argoAppOverview(
        shown.app,
        shown.view,
        page.readOnly,
        follow,
        page.navigate,
        managed,
        page.openResources,
        onAutoSyncOff = { page.onWrite(ArgoWrites.AutoSync(shown.app.metadata.namespace, shown.app.metadata.name, on = false).askedAt(Instant.now())) },
      ) { entry ->
        page.onWrite(ArgoWrites.Rollback(shown.app.metadata.namespace, shown.app.metadata.name, entry.id, Argo.sources(entry).mapNotNull { it.revision }.joinToString(" ") { Argo.short(it) }))
      }
  return DesignedPart(
    overview,
    resources = managed.takeIf { overview != null },
    actions = live?.actions,
    line = argoNotice(told),
    moving = told != null,
    owns = false,
    // A refresh asked here turns its button until Argo CD has done it.
    busy = { it is ArgoWrites.Refresh && told?.refresh == ArgoRefreshState.Waiting },
  )
}
