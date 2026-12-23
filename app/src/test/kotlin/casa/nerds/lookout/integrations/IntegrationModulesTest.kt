package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ItemId
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.now.NowChecking
import casa.nerds.lookout.ui.now.NowPart
import casa.nerds.lookout.ui.now.NowRefusals
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrationModulesTest {
  private val item = AttentionItem.OfModule(IntegrationKind.CROSSPLANE, "Website", "platform.example.com", "web", "blog", raw("not ready"), failing = true, Reason.FAILING)

  @Test
  fun eachModuleHasItsKindAndItsPartOfNow() {
    assertEquals(IntegrationModules.all.size, IntegrationModules.all.map { it.kind }.toSet().size)
    for (module in IntegrationModules.all) {
      assertEquals(module.kind, NowPart.of(module).module)
      assertEquals(module.lists, NowRefusals.lists(module.kind))
    }
  }

  @Test
  fun anItemOfAModuleOpensItsObjectAndWaitsOnItsOwnRead() {
    assertEquals(ObjectKey("Website", "web", "blog", "platform.example.com"), item.target(null))
    assertEquals(NowPart.CROSSPLANE, NowChecking.sourceOf(item))
    // A snooze is kept by this id across versions of the app.
    assertEquals(ItemId("Website", "web", "blog", "crossplane"), item.id)
  }

  @Test
  fun theSnapshotKeepsWhatAModuleTold() {
    val saved = NowSnapshot(emptyList(), emptyList(), emptyList(), null, NowSummary(), savedAt = 1, modules = mapOf(IntegrationKind.CROSSPLANE to listOf(item)))
    assertEquals(saved, Json.decodeFromString(NowSnapshot.serializer(), Json.encodeToString(NowSnapshot.serializer(), saved)))
  }

  /** Now, the widget and the snapshot ask the list of modules: naming one there is how a part of it gets forgotten. */
  @Test
  fun sharedCodeNamesNoModule() {
    val root = File("src/main/kotlin/casa/nerds/lookout")
    val shared = listOf("ui/now", "widget", "store").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" }.toList() } + listOf("data/ClusterData.kt", "kube/Attention.kt", "kube/AttentionGroups.kt", "navigation/NowTargets.kt", "navigation/PinState.kt").map { File(root, it) }
    assertTrue("run from the app's folder", shared.size > 20)
    // The part's own line, and where the compiler asks for each part.
    val allowed = mapOf("NowSaved.kt" to 2)
    for (module in IntegrationModules.all) {
      val named = shared.associate { f -> f.name to f.readLines().count { module.kind.name in it || module.kind.title in it } }.filterValues { it > 0 }
      assertEquals("${module.kind} is named in shared code", allowed, named)
    }
  }
}
