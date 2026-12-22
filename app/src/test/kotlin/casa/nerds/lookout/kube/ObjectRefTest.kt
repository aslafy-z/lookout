package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectRefTest {

  @Test
  fun buildsApiPaths() {
    assertEquals("/api/v1/namespaces/media/pods/p", ResourceTypes.forKind("Pod")!!.path("media", "p"))
    assertEquals("/apis/apps/v1/namespaces/media/deployments/d", ResourceTypes.forKind("Deployment")!!.path("media", "d"))
    assertEquals("/api/v1/nodes/jupiter", ResourceTypes.forKind("Node")!!.path(null, "jupiter"))
  }

  @Test
  fun aNameStaysOneSegmentOfAPath() {
    val service = ResourceTypes.forKind("Service")!!
    assertEquals("/api/v1/namespaces/tools/services/web:80%2Fproxy%2Fadmin", service.path("tools", "web:80/proxy/admin"))
    assertEquals("/api/v1/namespaces/tools/services/web:80%252Fproxy", service.path("tools", "web:80%2Fproxy"))
    assertEquals("/api/v1/namespaces/a%2Fb/services/web%3Fwatch%3Dtrue", service.path("a/b", "web?watch=true"))
    val role = ResourceType("ClusterRole", "rbac.authorization.k8s.io", "v1", "clusterroles", namespaced = false)
    assertEquals("/apis/rbac.authorization.k8s.io/v1/clusterroles/system:node", role.path(null, "system:node"))
  }

  @Test
  fun aNameOfDotsNeverReadsTheParentPath() {
    for (name in listOf(".", "..")) {
      val url = ("https://10.0.0.1:6443" + ResourceTypes.forKind("Pod")!!.path("tools", name)).toHttpUrl()
      assertEquals(listOf("api", "v1", "namespaces", "tools", "pods"), url.pathSegments.dropLast(1))
    }
  }

  private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

  @Test
  fun rendersNestedObjectsAndLists() {
    val yaml =
      YamlView.render(
        json(
          """{"kind":"Pod","metadata":{"name":"p","labels":{"app":"x"},"managedFields":[{"a":1}]},""" +
            """"spec":{"containers":[{"name":"main","args":["-v","2"]}],"volumes":[]},"status":{"ready":true,"note":"a: b"}}"""
        )
      )
    val expected =
      """
      kind: Pod
      metadata:
        name: p
        labels:
          app: x
      spec:
        containers:
        - name: main
          args:
          - -v
          - "2"
        volumes: []
      status:
        ready: true
        note: "a: b"
      """
        .trimIndent() + "\n"
    assertEquals(expected, yaml)
  }

  @Test
  fun neverShowsSecretValues() {
    val yaml = YamlView.render(json("""{"kind":"Secret","metadata":{"name":"s"},"data":{"password":"aHVudGVyMg=="}}"""))
    assertTrue("password: \"<hidden>\"" in yaml)
    assertFalse("aHVudGVyMg" in yaml)
  }
}
