package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/**
 * An object of an integration whose Overview Lookout designed, read for the object page: what
 * the page draws above the sections every object has. Each is made from the object read at a
 * version [KnownVersions] knows.
 */
sealed interface DesignedObject {
  /** The headline of its page, for one the page's own reading cannot word. */
  val headline: Txt?
    get() = null

  /** The state that goes with [headline]. */
  val health: PageHealth?
    get() = null

  /** Whether its Overview tells its conditions and what is wrong itself, each cause in a row: the page has no card for them. */
  val tellsCauses: Boolean
    get() = false

  /** An Argo CD Application: its two states, its sources, what its last sync did, its resources and history. */
  data class Application(val app: ArgoApp, val view: ArgoAppView) : DesignedObject {
    override val headline
      get() = DesignedObjects.argoHeadline(app)

    override val health
      get() = Argo.pageHealth(app)

    override val tellsCauses
      get() = true
  }

  /** An AppProject of Argo CD: the apps in it and its roles. The rows above them are of its module's page. */
  data class Project(val view: ArgoProjectView) : DesignedObject

  /** A CephCluster: its health checks, capacity, placement groups, OSDs and pools. */
  data class CephClusterObject(val cluster: CephCluster) : DesignedObject

  /** A block pool, filesystem or object store: what its Ceph pools hold, and the StorageClasses that provision from it. */
  data class CephPool(val kind: CephPoolKind, val obj: JsonObject, val row: CephPoolRow) : DesignedObject
}

object DesignedObjects {

  /** The designed Overview of [obj], an object of [kind] in [group], or null when Lookout has none for it or cannot read it. */
  fun of(group: String, kind: String, obj: JsonObject): DesignedObject? =
    try {
      when {
        group == Argo.GROUP && kind == "Application" -> KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), obj).let { DesignedObject.Application(it, Argo.view(it)) }
        group == ArgoProjects.GROUP && kind == ArgoProjects.KIND -> ArgoProjects.view(obj)?.let { DesignedObject.Project(it) }
        group == Ceph.GROUP && kind == "CephCluster" -> DesignedObject.CephClusterObject(KubeClient.json.decodeFromJsonElement(CephCluster.serializer(), obj))
        group == Ceph.GROUP -> CephPoolKind.of(kind)?.let { DesignedObject.CephPool(it, obj, CephPools.row(it, obj)) }
        else -> null
      }
    } catch (_: SerializationException) {
      null
    }

  /** The page of [obj], an object of [type], from the object alone; null for a kind without one, or served at a version its page does not know. */
  fun page(type: ResourceType, obj: JsonObject, now: Instant): KindPage? =
    when {
      KnownVersions.of(type.group, type.kind)?.versions?.contains(type.version) == false -> null
      type.group == GatewayPages.GROUP -> GatewayPages.of(type.kind, obj)
      else -> IntegrationModules.page(type.group, type.kind, obj, now)
    }

  /**
   * The headline of an Argo CD app's page: its sync state and its health, each as Argo CD words
   * it, with "Sync Unknown" and "Health Unknown" for the state it cannot tell.
   */
  fun argoHeadline(app: ArgoApp): Txt {
    val sync = if (app.sync == UNKNOWN) txt(R.string.argo_sync_unknown) else raw(app.sync)
    val health = if (app.health == UNKNOWN) txt(R.string.argo_health_unknown) else raw(app.health)
    return listOf(sync, health).joined(" · ")
  }

  /** The state Argo CD gives to a sync or a health it cannot tell. */
  private const val UNKNOWN = "Unknown"
}
