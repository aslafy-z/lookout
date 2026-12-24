package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.kube.Kept
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** An app as its own watch told it last; [endedAt] once the watch ended (the phone's clock), else null. */
private class Watched(val app: ArgoApp, val endedAt: Long?)

/** An app as the list and a watch name it. */
private data class AppKey(val namespace: String, val name: String)

private fun ArgoApp.key() = AppKey(metadata.namespace, metadata.name)

/**
 * The apps as [listed] reads them, each of those [followed] keeps (an operation under way, an
 * app Progressing) kept current between two reads by a watch of its own ([watch]), at most
 * [most] at once, the busy ones first. A watch ends once its app is followed no more, or is
 * gone; then the list is read again ([stale]), and the app as its watch last told it stands
 * until a read made after that end lands. The other apps change only with a read, so a large
 * list costs one watch per app under way, not a read every few seconds.
 */
fun argoLive(listed: Flow<Loaded<List<ArgoApp>>>, watch: (ArgoApp) -> Flow<ArgoApp?>, followed: (ArgoApp) -> Boolean, stale: () -> Unit, clock: () -> Long, most: Int = ARGO_WATCHES): Flow<Loaded<List<ArgoApp>>> = channelFlow {
  val told = MutableStateFlow<Map<AppKey, Watched>>(emptyMap())
  // Touched by the collector of [listed] alone.
  val watching = mutableMapOf<AppKey, Job>()
  launch {
    combine(listed, told) { l, t ->
        val apps = l.value
        if (apps == null || t.isEmpty()) l else l.copy(value = Kept.of(apps.map { app -> t[app.key()]?.app ?: app }, listOf(apps)))
      }
      .collect { send(it) }
  }
  listed.collect { l ->
    val apps = l.value ?: return@collect
    // A read made after a watch ended tells the app as well as the watch did.
    told.update { t -> t.filterValues { it.endedAt == null || it.endedAt >= l.fetchedAt } }
    watching.values.removeAll { !it.isActive }
    val wanted = apps.filter(followed).sortedBy { if (it.busy) 0 else 1 }
    for (app in wanted) {
      val key = app.key()
      // An app whose watch ended after this read was made is at rest: the read is older than the watch.
      if (key in watching || watching.size >= most || told.value[key]?.endedAt != null) continue
      watching[key] =
        launch {
          var gone = false
          watch(app).collect { a ->
            if (a == null) gone = true else told.update { it + (key to Watched(a, null)) }
          }
          told.update { t -> if (gone) t - key else t[key]?.let { t + (key to Watched(it.app, clock())) } ?: t }
          stale()
        }
    }
  }
}

/** The apps watched at once, at most: a sync of many apps (an app of apps) is followed for the first ones, the others with each read. */
const val ARGO_WATCHES = 8
