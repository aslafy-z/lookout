package casa.nerds.lookout.ui.resources

import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubeClient
import org.junit.Test
import org.junit.Assert.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class ManagedRowsTest {
  private fun app(text: String) = KubeClient.json.decodeFromString(ArgoApp.serializer(), text)

  private val busy =
    app(
      """
      {"metadata":{"name":"shop","namespace":"argocd"},"spec":{"destination":{"namespace":"shop"}},
       "status":{"sync":{"status":"OutOfSync"},"health":{"status":"Degraded"},
        "conditions":[{"type":"OrphanedResourceWarning","message":"Application has 13 orphaned resources"}],
        "resources":[
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"Synced","health":{"status":"Healthy"}},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"api","status":"OutOfSync","health":{"status":"Degraded","message":"exceeded its progress deadline"}},
          {"kind":"ConfigMap","namespace":"shop","name":"old","status":"OutOfSync","requiresPruning":true}],
        "operationState":{"phase":"Failed","syncResult":{"resources":[
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"Synced","message":"unchanged"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"api","status":"SyncFailed","message":"is invalid"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"migrate","hookType":"PreSync","hookPhase":"Failed","message":"backoff limit"}]}}}}
      """
    )

  @Test
  fun `an Argo CD app's resources and its last sync are one list, worst first`() {
    val m = ManagedRows.argo(busy, Argo.view(busy))
    assertEquals(listOf("api", "migrate", "old", "web"), m.rows.map { it.name })
    val api = m.rows.first()
    assertEquals(RowHealth.FAIL, api.health)
    assertEquals(setOf(ManagedFilter.LOOK, ManagedFilter.OUT_OF_SYNC, ManagedFilter.SYNC_FAILED), api.tags)
    // The sync's own words say why, over the health message.
    assertEquals("is invalid", api.message?.let { (it as casa.nerds.lookout.text.Txt.Raw).value })
    assertEquals(4, m.counts[ManagedFilter.ALL])
    assertEquals(3, m.counts[ManagedFilter.LOOK])
    assertEquals(2, m.counts[ManagedFilter.SYNC_FAILED])
    assertEquals(13, m.reportedOrphans)
  }

  @Test
  fun `orphans are the top-level objects of the app's namespace no app manages`() {
    val index =
      listOf(
        IndexedObject("Deployment", "shop", "web", uid = "1"),
        IndexedObject("Deployment", "shop", "legacy", uid = "2"),
        IndexedObject("ReplicaSet", "shop", "legacy-7d9", uid = "3", owners = listOf("2")),
        IndexedObject("ConfigMap", "shop", "kube-root-ca.crt", uid = "4"),
        IndexedObject("Secret", "other", "token", uid = "5"),
      )
    val orphans = ManagedRows.orphans(setOf("shop"), listOf(busy), index)
    assertEquals(listOf("legacy"), orphans.map { it.name })
    val m = ManagedRows.argo(busy, Argo.view(busy), orphans)
    // Orphans are not the app's: All leaves them out, their own filter keeps them.
    assertEquals(4, m.counts[ManagedFilter.ALL])
    assertEquals(listOf("legacy"), m.shown(ManagedFilter.ORPHANED).map { it.name })
    assertEquals("legacy", m.rows.last().name)
  }

  @Test
  fun `what an object owns is found at any depth`() {
    val index =
      listOf(
        IndexedObject("Deployment", "shop", "web", uid = "d"),
        IndexedObject("ReplicaSet", "shop", "web-1", uid = "r1", owners = listOf("d")),
        IndexedObject("Pod", "shop", "web-1-a", uid = "p1", owners = listOf("r1"), problem = "CrashLoopBackOff"),
        IndexedObject("Pod", "shop", "web-1-b", uid = "p2", owners = listOf("r1")),
        IndexedObject("Pod", "shop", "other", uid = "p3"),
      )
    val m = ManagedRows.owned("d", index)!!
    assertEquals(listOf("web-1-a", "web-1-b", "web-1"), m.rows.map { it.name })
    assertEquals(RowHealth.FAIL, m.rows.first().health)
  }

  @Test
  fun `a Flux inventory names its entries by namespace, name, group and kind`() {
    val k =
      KubeClient.json
        .parseToJsonElement("""{"status":{"inventory":{"entries":[{"id":"shop_web_apps_Deployment","v":"v1"},{"id":"_shop__Namespace","v":"v1"},{"id":"shop_my_cm__ConfigMap","v":"v1"}]}}}""")
        .jsonObject
    val m = ManagedRows.flux(k as JsonObject, index = listOf(IndexedObject("Deployment", "shop", "web", uid = "1")))!!
    assertEquals(setOf("Deployment/shop/web", "Namespace/null/shop", "ConfigMap/shop/my_cm"), m.rows.map { "${it.kind}/${it.namespace}/${it.name}" }.toSet())
    // The index holds ConfigMaps: one the inventory names and the cluster lacks is missing.
    assertEquals(RowHealth.FAIL, m.rows.first { it.kind == "ConfigMap" }.health)
  }
}
