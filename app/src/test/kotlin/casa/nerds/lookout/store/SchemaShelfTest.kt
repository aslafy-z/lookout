package casa.nerds.lookout.store

import casa.nerds.lookout.kube.KindSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SchemaShelfTest {
  private val schema = KindSchema(JsonObject(emptyMap()))

  @Test
  fun theSchemasReadLastAreKept() {
    var shelf = SchemaShelf()
    (1..SchemaShelf.KEPT + 3).forEach { shelf = shelf.put(SchemaShelf.key("example.com", "v1", "Kind$it"), HeldSchema(schema, it.toLong())) }
    assertEquals(SchemaShelf.KEPT, shelf.schemas.size)
    assertEquals(null, shelf.schemas[SchemaShelf.key("example.com", "v1", "Kind1")])
    // Read again, an old schema is among the newest.
    shelf = shelf.put(SchemaShelf.key("example.com", "v1", "Kind4"), HeldSchema(schema, 100))
    shelf = shelf.put(SchemaShelf.key("example.com", "v1", "Kind99"), HeldSchema(schema, 101))
    assertEquals(100L, shelf.schemas.getValue(SchemaShelf.key("example.com", "v1", "Kind4")).readAt)
  }

  @Test
  fun theVersionsKeptOfAKindComeReadLastFirst() {
    val shelf =
      SchemaShelf()
        .put("apps/v1/Deployment", HeldSchema(schema, 1))
        .put("example.com/v1alpha1/Widget", HeldSchema(schema, 2))
        .put("example.com/v1/Widget", HeldSchema(schema, 3))
        .put("other.io/v1/Widget", HeldSchema(schema, 4))
        .put("/v1/Pod", HeldSchema(schema, 5))
    assertEquals(listOf("example.com" to "v1", "example.com" to "v1alpha1"), shelf.versions("example.com", "Widget"))
    assertEquals(listOf("other.io" to "v1", "example.com" to "v1", "example.com" to "v1alpha1"), shelf.versions(null, "Widget"))
    assertEquals(listOf("" to "v1"), shelf.versions("", "Pod"))
  }

  @Test
  fun aShelfReadsBackAsWritten() {
    val shelf = SchemaShelf().put("apps/v1/Deployment", HeldSchema(KindSchema(Json.parseToJsonElement("""{"type":"object"}""") as JsonObject, mapOf("a" to JsonObject(emptyMap()))), 7))
    assertEquals(shelf, Json.decodeFromString(SchemaShelf.serializer(), Json.encodeToString(SchemaShelf.serializer(), shelf)))
  }
}
