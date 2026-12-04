package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
