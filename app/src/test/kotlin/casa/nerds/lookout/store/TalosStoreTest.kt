package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Test

class TalosStoreTest {

  @Test
  fun aClusterWhoseContextIsRemovedUsesNone() {
    val pairs = mapOf("k/prod" to "f1/lab", "k/dev" to "f1/bare", "k/old" to TalosStore.NONE)
    assertEquals(mapOf("k/prod" to TalosStore.NONE, "k/dev" to "f1/bare", "k/old" to TalosStore.NONE), TalosStore.unpaired(pairs, "f1/lab"))
  }

  @Test
  fun removingAContextNoClusterUsesChangesNoPairing() {
    val pairs = mapOf("k/prod" to "f1/lab")
    assertEquals(pairs, TalosStore.unpaired(pairs, "f1/bare"))
    // The same name in another file is another context.
    assertEquals(pairs, TalosStore.unpaired(pairs, "f2/lab"))
  }

  private fun stored(file: String, name: String, vararg endpoints: String) = StoredTalos(file, name, endpoints.toList(), null)

  /** The contexts on the phone once [incoming] is imported over [stored], as file and name. */
  private fun after(stored: List<StoredTalos>, incoming: Map<String, List<String>>): List<String> {
    val plan = TalosImport.plan(stored, incoming)
    val id = plan.fileId ?: "new"
    return stored.filter { it !in plan.replaced && it.fileId != id }.map { it.key } + incoming.keys.map { "$id/$it" }
  }

  @Test
  fun aFileImportedAgainAfterOneOfItsContextsWasRemovedShowsNoContextTwice() {
    // The file held reader and office; office was removed, then the file comes in again.
    val phone = listOf(stored("f0", "lab", "10.0.0.1"), stored("f1", "reader", "10.0.0.2"))
    val incoming = mapOf("reader" to listOf("10.0.0.2"), "office" to emptyList())
    val plan = TalosImport.plan(phone, incoming)
    assertEquals(listOf("f0/lab", "f1/reader", "f1/office"), after(phone, incoming))
    // In place, and a cluster paired with the context keeps it.
    assertEquals("f1", plan.fileId)
    assertEquals(mapOf("k/prod" to "f1/reader", "k/dev" to "f0/lab"), plan.pairs(mapOf("k/prod" to "f1/reader", "k/dev" to "f0/lab"), "f1"))
  }

  @Test
  fun aContextImportedAgainLeavesTheOtherContextsOfItsFile() {
    // A file of two contexts; one of them comes in again alone, with a new certificate.
    val phone = listOf(stored("f1", "reader", "10.0.0.2"), stored("f1", "office"))
    val incoming = mapOf("reader" to listOf("10.0.0.2"))
    val plan = TalosImport.plan(phone, incoming)
    assertEquals(null, plan.fileId)
    assertEquals(listOf(phone[0]), plan.replaced)
    assertEquals(listOf("f1/office", "new/reader"), after(phone, incoming))
    assertEquals(mapOf("k/prod" to "new/reader", "k/dev" to "f1/office"), plan.pairs(mapOf("k/prod" to "f1/reader", "k/dev" to "f1/office"), "new"))
  }

  @Test
  fun aNameTwoFilesShareIsToldApartByItsEndpoints() {
    val phone = listOf(stored("f1", "admin", "10.0.0.1"), stored("f2", "admin", "10.9.0.1"))
    val plan = TalosImport.plan(phone, mapOf("admin" to listOf("10.9.0.1")))
    assertEquals("f2", plan.fileId)
    assertEquals(listOf(phone[1]), plan.replaced)
    // Endpoints neither has: another cluster's context of that name, added beside them.
    assertEquals(TalosImport(null, emptyList()), TalosImport.plan(phone, mapOf("admin" to listOf("10.5.0.1"))))
  }

  @Test
  fun aNewFileIsAddedAndTheSameFileReplacesItself() {
    val phone = listOf(stored("f1", "lab", "10.0.0.1"))
    assertEquals(TalosImport(null, emptyList()), TalosImport.plan(phone, mapOf("other" to listOf("10.0.0.1"))))
    assertEquals(TalosImport("f1", phone), TalosImport.plan(phone, mapOf("lab" to listOf("10.0.0.1"))))
    // Its endpoints changed: still the one context of that name.
    assertEquals(TalosImport("f1", phone), TalosImport.plan(phone, mapOf("lab" to listOf("10.0.0.7"))))
  }
}
