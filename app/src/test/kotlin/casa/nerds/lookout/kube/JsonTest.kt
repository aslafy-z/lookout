package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JsonTest {
  private val obj = Json.parseToJsonElement("""{"spec":{"replicas":3,"paused":true,"node":null,"ports":[{"name":"web"},{"name":"admin"}]}}""")

  @Test
  fun whatIsMissingOnTheWayIsNull() {
    assertNull(obj.at("spec", "template", "spec"))
    assertNull(obj.at("spec", "replicas", "more"))
    assertNull(obj.at("missing").at("spec"))
    assertEquals(obj, obj.at())
  }

  @Test
  fun aValueIsReadAsItIsWritten() {
    assertEquals("3", obj.text("spec", "replicas"))
    assertEquals("true", obj.at("spec", "paused").text())
    assertNull(obj.text("spec", "node"))
    assertNull(JsonNull.text())
    assertNull(obj.text("spec", "ports"))
  }

  @Test
  fun noListIsAnEmptyOne() {
    assertEquals(listOf("web", "admin"), obj.list("spec", "ports").map { it.text("name") })
    assertEquals(emptyList<Any>(), obj.list("spec", "replicas"))
    assertEquals(2, obj.at("spec", "ports").list().size)
  }
}
