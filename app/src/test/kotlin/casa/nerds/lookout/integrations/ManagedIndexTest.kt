package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.time.Instant
import org.junit.Test

class ManagedIndexTest {

  private val objects =
    listOf(
      IndexedObject("Deployment", "web", "api", problem = "2 of 3 pods ready"),
      IndexedObject("Service", "web", "api"),
      IndexedObject("Pod", "web", "api-7d9f", problem = "CrashLoopBackOff"),
      IndexedObject("ConfigMap", "web", "kube-root-ca.crt"),
      IndexedObject("Secret", "other", "token"),
    )
  private val complete = ManagedIndex.Index(objects, complete = true, readAt = Instant.parse("2026-12-17T10:00:00Z"))

  private fun key(o: HelmObject) = ObjectKey(o.kind, o.namespace ?: "web", o.name, null)

  @Test
  fun aReleaseObjectTakesWhatTheIndexHoldsOfIt() {
    val manifest = listOf(HelmObject("apps/v1", "Deployment", "web", "api"), HelmObject("v1", "Service", null, "api"), HelmObject("v1", "ConfigMap", "web", "gone"), HelmObject("example.com/v1", "Widget", "web", "w"))
    val m = ManagedIndex.helm(manifest, ::key, complete)
    val byName = m.rows.associateBy { "${it.kind}/${it.name}" }
    // Worst first: the missing ConfigMap, then the Deployment whose pods fail, then the rest.
    assertEquals(listOf("ConfigMap/gone", "Deployment/api", "Service/api", "Widget/w"), m.rows.map { "${it.kind}/${it.name}" })
    assertEquals(RowHealth.FAIL, byName.getValue("ConfigMap/gone").health)
    assertEquals(RowHealth.WARN, byName.getValue("Deployment/api").health)
    assertEquals(RowHealth.OK, byName.getValue("Service/api").health)
    // A custom kind is no kind the index lists: not missing, only not told of.
    assertEquals(RowHealth.OK, byName.getValue("Widget/w").health)
    assertEquals(2, m.counts[ManagedFilter.LOOK])
    assertEquals(ObjectKey("Service", "web", "api", null), byName.getValue("Service/api").target)
  }

  @Test
  fun anObjectAManifestNamesTwiceIsOneRow() {
    val account = HelmObject("v1", "ServiceAccount", "web", "api")
    val m = ManagedIndex.helm(listOf(account, HelmObject("v1", "Service", "web", "api"), account.copy(namespace = null)), ::key, complete)
    assertEquals(listOf("Service/api", "ServiceAccount/api"), m.rows.map { "${it.kind}/${it.name}" }.sorted())
    assertEquals(m.rows.size, m.counts[ManagedFilter.ALL])
  }

  @Test
  fun nothingIsMissingWhereTheIndexMayNotHoldIt() {
    val manifest = listOf(HelmObject("v1", "ConfigMap", "web", "gone"), HelmObject("v1", "ConfigMap", "other", "elsewhere"))
    assertTrue(ManagedIndex.helm(manifest, ::key, ManagedIndex.Index(objects, complete = false)).rows.all { it.health == RowHealth.OK })
    // A namespace the index holds nothing of may be one the credentials cannot read.
    val rows = ManagedIndex.helm(manifest, ::key, complete).rows.associateBy { it.name }
    assertEquals(RowHealth.FAIL, rows.getValue("gone").health)
    assertEquals(RowHealth.OK, rows.getValue("elsewhere").health)
    assertTrue(ManagedIndex.helm(manifest, ::key, null).rows.all { it.health == RowHealth.OK })
  }

  @Test
  fun nothingIsMissingThatTheIndexMayNotHoldYet() {
    val gone = listOf(HelmObject("v1", "ConfigMap", "web", "gone"))
    // The release changed after the index was read: the object may be newer than the read.
    assertEquals(RowHealth.OK, ManagedIndex.helm(gone, ::key, complete, since = Instant.parse("2026-12-17T10:05:00Z")).rows.single().health)
    assertEquals(RowHealth.FAIL, ManagedIndex.helm(gone, ::key, complete, since = Instant.parse("2026-12-17T09:55:00Z")).rows.single().health)
  }

  @Test
  fun nothingIsMissingOfAKindTheNamespaceShowsNoneOfOrTheClusterDeletes() {
    // Secrets are read in "other" only: in "web" the credentials may not read them.
    val manifest = listOf(HelmObject("v1", "Secret", "web", "s"), HelmObject("batch/v1", "Job", "web", "migrate"))
    assertTrue(ManagedIndex.helm(manifest, ::key, complete).rows.all { it.health == RowHealth.OK })
  }

  @Test
  fun aPodHasTheStateItsPageGives() {
    val leaving = KubePod(PodMeta("probe", "web", deletionTimestamp = Instant.now().toString(), deletionGracePeriodSeconds = 30), status = PodStatus(phase = "Running"))
    val index = ManagedIndex.Index(objects + IndexedObject("Pod", "web", "probe"), complete = true, pods = listOf(leaving))
    assertEquals(RowHealth.PENDING, ManagedIndex.helm(listOf(HelmObject("v1", "Pod", "web", "probe")), ::key, index).rows.single().health)
  }

  @Test
  fun aClusterWideObjectIsLookedUpWithoutTheNamespaceItsManifestGives() {
    val namespace = listOf(HelmObject("v1", "Namespace", "web", "web"))
    val row = ManagedIndex.helm(namespace, { o -> ObjectKey(o.kind, null, o.name, null) }, complete).rows.single()
    assertNull(row.namespace)
  }

  @Test
  fun aKustomizationListsItsInventory() {
    val obj =
      Json.parseToJsonElement(
          """{"status":{"inventory":{"entries":[
            {"id":"web_api_apps_Deployment","v":"v1"},
            {"id":"web_my_config_map__ConfigMap","v":"v1"},
            {"id":"_web__Namespace","v":"v1"},
            {"id":"broken"}
          ]}}}"""
        )
        .jsonObject
    val m = ManagedIndex.flux(obj, { group, kind, namespace, name -> ObjectKey(kind, namespace, name, group.ifEmpty { null }) }, complete)!!
    val ids = m.rows.map { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }.toSet()
    assertEquals(setOf(listOf("apps", "Deployment", "web", "api"), listOf("", "ConfigMap", "web", "my_config_map"), listOf("", "Namespace", "", "web")), ids)
    assertNull(ManagedIndex.flux(Json.parseToJsonElement("""{"status":{}}""").jsonObject, { _, _, _, _ -> null }, complete))
  }
}
