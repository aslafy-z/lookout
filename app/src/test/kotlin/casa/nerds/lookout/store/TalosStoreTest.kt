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
}
