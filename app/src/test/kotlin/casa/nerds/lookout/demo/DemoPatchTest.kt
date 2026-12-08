package casa.nerds.lookout.demo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The patches the demo answers a dry run of, each as the API server applies it. */
class DemoPatchTest {

  private fun obj(text: String) = Json.parseToJsonElement(text) as JsonObject

  private val workload = obj("""{"metadata":{"name":"web","labels":{"a":"1","b":"2"}},"spec":{"replicas":1,"template":{"spec":{"containers":[{"name":"web","image":"web:1","env":[{"name":"A","value":"1"}]},{"name":"proxy","image":"proxy:1"}]}}}}""")

  @Test
  fun aMergePatchSetsAndRemovesFieldsAndReplacesLists() {
    val patched = DemoPatch.apply(DemoPatch.MERGE, workload, """{"metadata":{"labels":{"a":null,"c":"3"}},"spec":{"replicas":3,"template":{"spec":{"containers":[{"name":"web","image":"web:2"}]}}}}""")
    assertEquals(obj("""{"metadata":{"name":"web","labels":{"b":"2","c":"3"}},"spec":{"replicas":3,"template":{"spec":{"containers":[{"name":"web","image":"web:2"}]}}}}"""), patched)
  }

  @Test
  fun aStrategicMergePatchMergesNamedItemsByName() {
    val patched = DemoPatch.apply(DemoPatch.STRATEGIC, workload, """{"spec":{"template":{"spec":{"containers":[{"name":"web","image":"web:2","env":[{"name":"B","value":"2"}]}]}}}}""")
    assertEquals(
      obj("""{"metadata":{"name":"web","labels":{"a":"1","b":"2"}},"spec":{"replicas":1,"template":{"spec":{"containers":[{"name":"web","image":"web:2","env":[{"name":"A","value":"1"},{"name":"B","value":"2"}]},{"name":"proxy","image":"proxy:1"}]}}}}"""),
      patched,
    )
  }

  @Test
  fun aJsonPatchTestsAddsReplacesAndRemoves() {
    val patch = """[{"op":"test","path":"/spec/replicas","value":1},{"op":"replace","path":"/spec/template/spec/containers/0/image","value":"web:2"},{"op":"add","path":"/metadata/annotations","value":{"a/b":"1"}},{"op":"remove","path":"/metadata/labels/a"}]"""
    val patched = DemoPatch.apply(DemoPatch.JSON_PATCH, workload, patch)!!
    assertEquals(""""web:2"""", ((patched["spec"] as JsonObject)["template"] as JsonObject).let { ((it["spec"] as JsonObject)["containers"] as kotlinx.serialization.json.JsonArray)[0] }.let { (it as JsonObject)["image"].toString() })
    assertEquals(obj("""{"name":"web","labels":{"b":"2"},"annotations":{"a/b":"1"}}"""), patched["metadata"])
    // A test that fails, or a path that is not there, applies nothing.
    assertNull(DemoPatch.apply(DemoPatch.JSON_PATCH, workload, """[{"op":"test","path":"/spec/replicas","value":2}]"""))
    assertNull(DemoPatch.apply(DemoPatch.JSON_PATCH, workload, """[{"op":"remove","path":"/metadata/labels/z"}]"""))
    assertNull(DemoPatch.apply(DemoPatch.MERGE, workload, "not json"))
  }
}
