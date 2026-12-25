package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossplaneDeletesTest {

  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  /** What is said of the delete of [obj], through the modules as the sheet asks them. */
  private fun of(obj: JsonObject): ModuleDelete = checkNotNull(IntegrationModules.deletes(obj))

  /** A database of a provider, with more fields of its [spec] and the [annotations] it has. */
  private fun database(spec: String = "", annotations: String = """"crossplane.io/external-name":"shop-7f2c"""") =
    json("""{"apiVersion":"rds.example.com/v1beta1","kind":"Instance","metadata":{"name":"shop","annotations":{$annotations}},"spec":{"forProvider":{},"providerConfigRef":{"name":"default"}$spec}}""")

  @Test
  fun aManagedResourceTakesWhatItStandsForOutsideTheCluster() {
    for (spec in listOf("", ""","managementPolicies":["*"]""", ""","managementPolicies":["*"],"deletionPolicy":"Delete"""", ""","managementPolicies":["Observe","Delete"],"deletionPolicy":"Orphan"""")) {
      val module = of(database(spec))
      assertEquals(spec, "Its provider also deletes shop-7f2c, outside the cluster.", module.warning?.en())
      assertTrue(spec, module.typed)
      assertNull(spec, module.note)
    }
    assertEquals("by its own name without another", "Its provider also deletes shop, outside the cluster.", of(database(annotations = "")).warning?.en())
  }

  @Test
  fun aManagedResourceWhosePoliciesSaySoLeavesIt() {
    for ((spec, why) in
      listOf(
        ""","managementPolicies":["Observe"]""" to "What it manages stays: its managementPolicies leave out Delete.",
        ""","managementPolicies":["Observe","Create","Update"],"deletionPolicy":"Delete"""" to "What it manages stays: its managementPolicies leave out Delete.",
        ""","managementPolicies":["*"],"deletionPolicy":"Orphan"""" to "What it manages stays: its deletionPolicy is Orphan.",
      )) {
      val module = of(database(spec))
      assertNull(spec, module.warning)
      assertFalse(spec, module.typed)
      assertEquals(why, module.note?.en())
    }
  }

  @Test
  fun whatAResumeLetsGoIsToldOnlyOfAnObjectBeingDeleted() {
    fun leaving(spec: String = "") =
      json("""{"kind":"Instance","metadata":{"name":"shop","deletionTimestamp":"2026-12-25T01:00:00Z","annotations":{"crossplane.io/paused":"true"}},"spec":{"forProvider":{},"providerConfigRef":{"name":"default"}$spec}}""")
    assertEquals("Its provider also deletes shop, outside the cluster.", CrossplaneDeletes.onResume(leaving())?.en())
    assertNull("its policies keep it", CrossplaneDeletes.onResume(leaving(""","managementPolicies":["Observe"]""")))
    assertNull("no policy at all pauses it still", CrossplaneDeletes.onResume(leaving(""","managementPolicies":[]""")))
    assertNull("nobody deleted it", CrossplaneDeletes.onResume(database(annotations = """"crossplane.io/paused":"true"""")))
  }

  @Test
  fun aPausedOneGoesOnceItIsResumed() {
    val paused = "It is paused: nothing goes until it is resumed."
    val module = of(database(annotations = """"crossplane.io/paused":"true""""))
    assertEquals("Its provider also deletes shop, outside the cluster.", module.warning?.en())
    assertEquals(paused, module.note?.en())
    assertEquals("no policy at all pauses it too", paused, of(database(""","managementPolicies":[]""")).note?.en())
  }

  @Test
  fun whatTheProvidersOfAClusterAppliedIsNamed() {
    val route = json("""{"kind":"Object","metadata":{"name":"shop-route"},"spec":{"providerConfigRef":{"name":"in-cluster"},"forProvider":{"manifest":{"kind":"HTTPRoute","metadata":{"name":"shop","namespace":"web"}}}}}""")
    assertEquals("Its provider also deletes route/shop, which it applied.", of(route).warning?.en())
    val release = json("""{"kind":"Release","metadata":{"name":"cache"},"spec":{"providerConfigRef":{"name":"in-cluster"},"forProvider":{"chart":{"name":"cache"}}}}""")
    assertEquals("Its provider also uninstalls the Helm release, with what it installed.", of(release).warning?.en())
  }

  @Test
  fun aCompositeTakesWhatItIsMadeOf() {
    fun composite(vararg refs: String) = json("""{"kind":"Shop","metadata":{"name":"shop","namespace":"web"},"spec":{"crossplane":{"resourceRefs":[${refs.joinToString()}]}}}""")
    val bucket = """{"apiVersion":"s3.example.com/v1beta1","kind":"Bucket","name":"a"}"""
    val made = of(composite(bucket, bucket, """{"apiVersion":"rds.example.com/v1beta1","kind":"Instance","name":"shop"}""", """{"apiVersion":"apps/v1","kind":"Deployment","name":"web"}"""))
    assertEquals("the Deployment is counted among what it owns", listOf(KindCount("Bucket", 2), KindCount("Instance", 1)), made.goes)
    assertEquals("Crossplane also deletes all it is made of, with what that made outside the cluster.", made.warning?.en())
    assertEquals("What a managed resource made stays when its policies leave out Delete.", made.note?.en())
    assertTrue(made.typed)
    assertEquals("one of objects of Kubernetes alone goes as any owner does", ModuleDelete(), of(composite("""{"apiVersion":"apps/v1","kind":"Deployment","name":"web"}""")))
  }

  @Test
  fun aClaimTakesItsComposite() {
    val claim = of(json("""{"kind":"Shop","metadata":{"name":"shop","namespace":"web"},"spec":{"compositionRef":{"name":"shop"},"resourceRef":{"apiVersion":"example.com/v1","kind":"XShop","name":"shop-x7k2p"}}}"""))
    assertEquals(listOf(KindCount("XShop", 1)), claim.goes)
    assertEquals("Crossplane also deletes the composite it asked for, with all that one made, outside the cluster too.", claim.warning?.en())
    assertTrue(claim.typed)
  }

  @Test
  fun anyOtherObjectIsNotCrossplanes() {
    assertNull(IntegrationModules.deletes(json("""{"apiVersion":"example.com/v1","kind":"Widget","metadata":{"name":"a"},"spec":{"size":1}}""")))
  }
}
