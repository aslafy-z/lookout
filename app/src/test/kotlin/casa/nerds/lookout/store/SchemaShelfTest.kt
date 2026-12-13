package casa.nerds.lookout.store

import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.SchemaVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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

  @Test
  fun theServedVersionsOfADefinitionAreKeptTheOneShownFirstAhead() {
    val v1 = KindSchema(Json.parseToJsonElement("""{"type":"object","description":"v1"}""") as JsonObject)
    val beta = KindSchema(Json.parseToJsonElement("""{"type":"object","description":"beta"}""") as JsonObject)
    val versions =
      listOf(
        SchemaVersion("v1alpha1", served = true, storage = false, deprecated = true, schema = KindSchema(JsonObject(emptyMap()))),
        SchemaVersion("v1beta1", served = false, storage = false, deprecated = false, schema = beta),
        SchemaVersion("v2", served = true, storage = false, deprecated = false, schema = null),
        SchemaVersion("v1", served = true, storage = true, deprecated = false, schema = v1),
      )
    val shelf = SchemaShelf().put("apps/v1/Deployment", HeldSchema(schema, 1)).putVersions("example.com", "Widget", versions, 5)
    // Neither a version the cluster does not serve nor one without a schema; the stored one first.
    assertEquals(listOf("example.com" to "v1", "example.com" to "v1alpha1"), shelf.versions("example.com", "Widget"))
    assertEquals(HeldSchema(v1, 5), shelf.schemas[SchemaShelf.key("example.com", "v1", "Widget")])
    // Kept on disk as written.
    assertEquals(shelf, Json.decodeFromString(SchemaShelf.serializer(), Json.encodeToString(SchemaShelf.serializer(), shelf)))
  }

  @Test
  fun aDefinitionReadEarlierLeavesAVersionReadLater() {
    val later = KindSchema(Json.parseToJsonElement("""{"description":"later"}""") as JsonObject)
    val shelf =
      SchemaShelf()
        .put(SchemaShelf.key("example.com", "v1", "Widget"), HeldSchema(later, 9))
        .putVersions("example.com", "Widget", listOf(SchemaVersion("v1", served = true, storage = true, deprecated = false, schema = schema)), 5)
    assertEquals(HeldSchema(later, 9), shelf.schemas[SchemaShelf.key("example.com", "v1", "Widget")])
  }

  @Test
  fun aDefinitionKeepsTheBound() {
    var shelf = SchemaShelf()
    (1..SchemaShelf.KEPT).forEach { shelf = shelf.put(SchemaShelf.key("example.com", "v1", "Kind$it"), HeldSchema(schema, it.toLong())) }
    shelf = shelf.putVersions("example.com", "Widget", listOf("v1", "v2").map { SchemaVersion(it, served = true, storage = it == "v1", deprecated = false, schema = schema) }, 100)
    assertEquals(SchemaShelf.KEPT, shelf.schemas.size)
    assertEquals(listOf("example.com" to "v1", "example.com" to "v2"), shelf.versions("example.com", "Widget"))
    assertEquals(null, shelf.schemas[SchemaShelf.key("example.com", "v1", "Kind1")])
  }

  @Test
  fun aDefinitionReadAgainUnchangedLeavesTheShelfAsItIs() {
    val versions = listOf("v1", "v2").map { SchemaVersion(it, served = true, storage = it == "v1", deprecated = false, schema = schema) }
    val shelf = SchemaShelf().putVersions("example.com", "Widget", versions, 5)
    assertSame(shelf, shelf.putVersions("example.com", "Widget", versions, 50))
    // One version changed: all are read again, the stored one still first.
    val changed = versions.map { if (it.name == "v2") it.copy(schema = KindSchema(Json.parseToJsonElement("""{"type":"object"}""") as JsonObject)) else it }
    val next = shelf.putVersions("example.com", "Widget", changed, 50)
    assertEquals(listOf(50L, 50L), listOf("v1", "v2").map { next.schemas.getValue(SchemaShelf.key("example.com", it, "Widget")).readAt })
    assertEquals(listOf("example.com" to "v1", "example.com" to "v2"), next.versions("example.com", "Widget"))
  }

  /** A shelf on disk as [Snapshots] keeps it: a write whose epoch is not the current one is dropped. */
  private class Disk {
    var shelf: SchemaShelf? = null
    var epoch = 0
    var writes = 0

    suspend fun hold(versions: List<SchemaVersion>, readAt: Long, epoch: Int) =
      holdVersions({ shelf }, { next, at -> writes++; if (at == this.epoch) shelf = next }, "example.com", "Widget", versions, readAt, epoch)
  }

  @Test
  fun versionsReadBeforeTheShelfWasForgottenAreDropped() = runTest {
    val disk = Disk()
    val versions = listOf(SchemaVersion("v1", served = true, storage = true, deprecated = false, schema = schema))
    // Read as one identity, then the cache was cleared (or Act as changed) before the tab showed.
    val readAt = disk.epoch
    disk.epoch++
    disk.hold(versions, 5, readAt)
    assertEquals(null, disk.shelf)
    disk.hold(versions, 6, disk.epoch)
    assertEquals(listOf("example.com" to "v1"), disk.shelf!!.versions("example.com", "Widget"))
    // Shown again with nothing new: nothing is written.
    disk.hold(versions, 7, disk.epoch)
    assertEquals(2, disk.writes)
  }
}
