package casa.nerds.lookout.ui.integrations

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which objects fill their Resources tab from what they name, and through which module. */
class ModuleResourcesTest {

  private fun of(group: String, kind: String, obj: String) = ModuleResources.of(group, kind, Json.parseToJsonElement(obj).jsonObject)?.module

  @Test
  fun aKustomizationFillsItWithItsInventoryAlone() {
    val module = of("kustomize.toolkit.fluxcd.io", "Kustomization", """{"spec":{}}""")
    assertEquals(FluxResources, module)
    assertEquals(false, module?.withOwned)
  }

  @Test
  fun aCompositeOfAnyKindFillsItWithItsPartsAndWhatItOwns() {
    val module = of("platform.example.com", "Website", """{"spec":{"crossplane":{"resourceRefs":[]}}}""")
    assertEquals(CrossplaneResources, module)
    assertEquals(true, module?.withOwned)
  }

  @Test
  fun anObjectThatNamesNothingHasNoModule() {
    assertNull(of("helm.toolkit.fluxcd.io", "HelmRelease", """{"spec":{}}"""))
    assertNull(of("example.com", "Kustomization", """{"spec":{}}"""))
    assertNull(of("example.com", "Widget", """{"spec":{"size":1}}"""))
  }
}
