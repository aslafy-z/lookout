package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.OwnerKind
import casa.nerds.lookout.navigation.Owners
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossplaneTest {

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private val route =
    json("""{"kind":"HTTPRoute","metadata":{"name":"shop","namespace":"web","managedFields":[{"manager":"gateway","operation":"Update"},{"manager":"provider-kubernetes/shop-route","operation":"Apply"}]}}""")

  private fun wrapper(policies: String = """["*"]""", labels: String = """{"crossplane.io/composite":"shop"}""", name: String = "shop") =
    json(
      """{"kind":"Object","metadata":{"name":"shop-route","namespace":"web","labels":$labels,"ownerReferences":[{"apiVersion":"platform.example.com/v1","kind":"Website","name":"shop","controller":true}]},
        "spec":{"managementPolicies":$policies,"forProvider":{"manifest":{"kind":"HTTPRoute","metadata":{"name":"$name","namespace":"web"}}}}}"""
    )

  @Test
  fun theWriterOfTheFieldsNamesTheObject() {
    assertEquals("shop-route", Crossplane.objectOf(route))
    assertNull(Crossplane.objectOf(json("""{"metadata":{"managedFields":[{"manager":"kubectl"},{"manager":"provider-kubernetes/"}]}}""")))
    assertNull(Crossplane.objectOf(json("""{"metadata":{}}""")))
  }

  @Test
  fun theCompositeIsTheControllerWhateverItsKind() {
    assertEquals(ObjectFacts.Owner("Website", "platform.example.com", "shop"), Crossplane.composite(wrapper()))
    assertNull("a controller that is no composition", Crossplane.composite(wrapper(labels = """{"app":"shop"}""")))
    assertNull(Crossplane.composite(route))
  }

  @Test
  fun anObjectThatHoldsSomethingElseIsNotTheOne() {
    assertTrue(Crossplane.holds(wrapper(), "HTTPRoute", "shop"))
    assertFalse(Crossplane.holds(wrapper(name = "blog"), "HTTPRoute", "shop"))
    assertFalse(Crossplane.holds(wrapper(), "Secret", "shop"))
  }

  @Test
  fun onlyPoliciesThatUpdatePutAnEditBack() {
    assertTrue(Crossplane.reverts(wrapper()))
    assertTrue(Crossplane.reverts(json("""{"spec":{}}""")))
    assertTrue(Crossplane.reverts(wrapper("""["Observe","Create","Update"]""")))
    assertFalse(Crossplane.reverts(wrapper("""["Observe","Create"]""")))
  }

  @Test
  fun theBannerNamesTheCompositeAfterArgoAndFluxAndBeforeHelm() {
    val made = Owner(OwnerKind.CROSSPLANE, "shop", ObjectKey("Website", "web", "shop", "platform.example.com"), "Website")
    assertEquals("Website shop", made.label.en())
    assertTrue(made.gitOps)
    assertEquals(made, Owners.of(null, false, null, null, false, null, made))
    assertEquals(OwnerKind.ARGO_APP, Owners.of("web", false, null, null, false, null, made)?.kind)
  }
}
