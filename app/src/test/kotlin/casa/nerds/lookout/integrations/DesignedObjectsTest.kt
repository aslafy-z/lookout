package casa.nerds.lookout.integrations

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignedObjectsTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val app =
    json(
      """{"metadata":{"namespace":"argocd","name":"shop"},"spec":{"project":"default","source":{"repoURL":"https://git.example/shop","path":"deploy","targetRevision":"main"}},
      "status":{"sync":{"status":"OutOfSync","revision":"abc"},"health":{"status":"Degraded","message":"Deployment shop is failing"},
      "conditions":[{"type":"ComparisonError","message":"repository not found"}],
      "resources":[{"kind":"Deployment","namespace":"shop","name":"shop","status":"OutOfSync","health":{"status":"Degraded"}}]}}"""
    )

  @Test
  fun anArgoAppIsReadWithItsViewAndHeadline() {
    val designed = DesignedObjects.of("argoproj.io", "Application", app) as DesignedObject.Application
    assertEquals("shop", designed.app.metadata.name)
    assertEquals(listOf("ComparisonError"), designed.app.status.conditions.map { it.type })
    assertEquals(1, ArgoManaged.of(designed.app, designed.view).rows.size)
    assertEquals("OutOfSync · Degraded", designed.headline.en())
    assertEquals(PageHealth.FAIL, designed.health)
    assertTrue("its Overview has a row per cause", designed.tellsCauses)
  }

  @Test
  fun anArgoStateItCannotTellSaysWhose() {
    val unknown = DesignedObjects.of("argoproj.io", "Application", json("""{"metadata":{"namespace":"argocd","name":"new"}}""")) as DesignedObject.Application
    assertEquals("Sync Unknown · Health Unknown", DesignedObjects.argoHeadline(unknown.app).en())
  }

  @Test
  fun cephObjectsAreReadByKind() {
    val cluster = DesignedObjects.of("ceph.rook.io", "CephCluster", json("""{"metadata":{"namespace":"rook-ceph","name":"rook-ceph"},"status":{"ceph":{"health":"HEALTH_WARN"}}}"""))
    assertEquals("HEALTH_WARN", (cluster as DesignedObject.CephClusterObject).cluster.status.ceph.health)
    val pool = DesignedObjects.of("ceph.rook.io", "CephFilesystem", json("""{"metadata":{"namespace":"rook-ceph","name":"fs"},"spec":{},"status":{"phase":"Ready"}}"""))
    assertTrue(pool is DesignedObject.CephPool)
    assertEquals(CephPoolKind.FILESYSTEM, (pool as DesignedObject.CephPool).kind)
    assertEquals("rook-ceph", pool.row.namespace)
    // The page words the state of these itself.
    for (other in listOfNotNull(cluster, pool)) assertTrue(other.headline == null && other.health == null && !other.tellsCauses)
  }

  @Test
  fun anAppProjectIsReadWithWhatTellsItsApps() {
    val project = DesignedObjects.of("argoproj.io", "AppProject", json("""{"apiVersion":"argoproj.io/v1alpha1","metadata":{"namespace":"argocd","name":"media"},"spec":{"roles":[{"name":"ci"}]}}""")) as DesignedObject.Project
    assertEquals(ArgoProjectScope("media", "argocd", emptyList()), project.view.scope)
    assertEquals(listOf("ci"), project.view.roles.map { it.title })
    assertNull("at a version the page does not know", DesignedObjects.of("argoproj.io", "AppProject", json("""{"apiVersion":"argoproj.io/v9","metadata":{"namespace":"argocd","name":"media"}}""")))
  }

  @Test
  fun otherKindsAndGroupsHaveNone() {
    assertNull(DesignedObjects.of("app.k8s.io", "Application", app))
    assertNull(DesignedObjects.of("argoproj.io", "ApplicationSet", app))
    assertNull(DesignedObjects.of("ceph.rook.io", "CephNFS", app))
  }

  @Test
  fun anObjectThatCannotBeReadHasNone() {
    assertNull(DesignedObjects.of("argoproj.io", "Application", json("""{"metadata":{"name":["not","a","name"]}}""")))
  }
}
