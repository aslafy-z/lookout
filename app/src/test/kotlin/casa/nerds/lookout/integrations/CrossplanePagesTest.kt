package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossplanePagesTest {
  private val now = Instant.parse("2026-12-22T12:00:00Z")
  private val long = "2026-12-22T09:00:00Z"
  private val fine = """{"type":"Synced","status":"True"},{"type":"Ready","status":"True"}"""

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun website(conditions: String, annotations: String = "{}", crossplane: String = """{"compositionRef":{"name":"website"},"compositionRevisionRef":{"name":"website-7f3"},"resourceRefs":[]}""") =
    json("""{"kind":"Website","metadata":{"name":"blog","namespace":"platform","annotations":$annotations},"spec":{"crossplane":$crossplane},"status":{"conditions":[$conditions]}}""")

  private fun page(obj: kotlinx.serialization.json.JsonObject) = CrossplanePages.of("platform.example.com", "Website", obj, now)!!

  @Test
  fun aCompositeOfAnyKindTellsItsStateAndItsComposition() {
    val p = page(website(fine))
    assertEquals("Ready", p.headline!!.en())
    assertNull(p.problem)
    assertEquals(listOf("Revision" to "website-7f3, follows new ones"), p.details.map { it.first.en() to it.second.en() })
    assertEquals(Ref("Composition", null, "website", CrossplanePages.API), p.links.single().second)
    val pinned = page(website(fine, crossplane = """{"compositionRevisionRef":{"name":"website-7f3"},"compositionUpdatePolicy":"Manual"}"""))
    assertEquals("website-7f3, stays on it", pinned.details.single().second.en())
  }

  @Test
  fun aCompositeOfCrossplane1AndItsClaimAreReadToo() {
    val composite = json("""{"kind":"XDatabase","metadata":{"name":"a"},"spec":{"compositionRef":{"name":"db"},"resourceRefs":[{"apiVersion":"rds.aws.upbound.io/v1beta1","kind":"Instance","name":"a-1"},{"kind":"Object"}]},"status":{"conditions":[$fine]}}""")
    assertEquals(listOf(Ref("Instance", null, "a-1", "rds.aws.upbound.io")), Crossplane.parts(composite))
    assertEquals("db", page(composite).links.single().second.name)
    val claim = json("""{"kind":"Database","metadata":{"name":"a","namespace":"shop"},"spec":{"compositionRef":{"name":"db"},"resourceRef":{"apiVersion":"example.com/v1","kind":"XDatabase","name":"a-x"}},"status":{"conditions":[$fine]}}""")
    assertEquals(Ref("XDatabase", null, "a-x", "example.com"), page(claim).links.first().second)
  }

  @Test
  fun theFirstConditionThatDoesNotHoldIsTheProblem() {
    val refused = page(website("""{"type":"Synced","status":"False","reason":"ReconcileError","message":"no key"},{"type":"Ready","status":"False","reason":"Creating"}"""))
    assertEquals("Not synced", refused.headline!!.en())
    assertEquals("ReconcileError: no key", refused.problem!!.en())
    assertEquals(PageHealth.FAIL, refused.health)
    val waits = { since: String -> page(website("""{"type":"Synced","status":"True"},{"type":"Ready","status":"False","reason":"Creating","message":"Unready resources: media","lastTransitionTime":"$since"}""")) }
    assertEquals("Not ready", waits(long).headline!!.en())
    assertEquals(PageHealth.FAIL, waits(long).health)
    assertEquals("a new one is being made", PageHealth.PENDING, waits("2026-12-22T11:58:00Z").health)
  }

  @Test
  fun aPausedCompositeSaysSoWhateverItsConditions() {
    val p = page(website("""{"type":"Synced","status":"False","reason":"ReconcilePaused"}""", annotations = """{"crossplane.io/paused":"true"}"""))
    assertEquals("Paused", p.headline!!.en())
    assertEquals(PageHealth.WARN, p.health)
  }

  private fun wrapper(conditions: String = fine, route: String = "blog") =
    json("""{"kind":"Object","metadata":{"name":"blog-route","namespace":"platform"},"spec":{"managementPolicies":["Observe"],"providerConfigRef":{"name":"default"},"forProvider":{"manifest":{"apiVersion":"gateway.networking.k8s.io/v1","kind":"HTTPRoute","metadata":{"name":"$route","namespace":"web"}}}},"status":{"conditions":[$conditions]}}""")

  @Test
  fun anObjectLinksToWhatItHoldsAndAManagedResourceItsNameOutside() {
    val p = CrossplanePages.of("kubernetes.m.crossplane.io", "Object", wrapper(), now)!!
    assertEquals(listOf("Provider config" to "default", "Crossplane may" to "Observe only"), p.rows.map { it.first.en() to it.second.en() })
    assertEquals(Ref("HTTPRoute", "web", "blog", "gateway.networking.k8s.io"), p.links.single().second)
    val bucket = json("""{"kind":"Bucket","metadata":{"name":"blog-media","annotations":{"crossplane.io/external-name":"media-eu"}},"spec":{"managementPolicies":["*"],"providerConfigRef":{"name":"aws"},"forProvider":{}},"status":{"conditions":[$fine]}}""")
    assertEquals(listOf("media-eu", "aws"), CrossplanePages.of("s3.aws.m.upbound.io", "Bucket", bucket, now)!!.rows.map { it.second.en() })
    assertNull("an object Crossplane did not make", CrossplanePages.of("example.com", "Bucket", json("""{"kind":"Bucket","spec":{"providerConfigRef":{"name":"x"}}}"""), now))
  }

  @Test
  fun thePartsShowWorstFirstAndOpenWhatTellsMost() {
    val objects = "kubernetes.m.crossplane.io"
    val keyOf = { r: Ref -> ObjectKey(r.kind, r.namespace, r.name, r.group) }
    val rows =
      Crossplane.managed(
          listOf(
            Crossplane.Part(Ref("Service", "platform", "blog"), json("""{"kind":"Service"}""")),
            Crossplane.Part(Ref("Object", "platform", "shop-route", objects), wrapper(route = "shop")),
            // Two Objects on one route, one that manages it and one that observes it: one row, the worst.
            Crossplane.Part(Ref("Object", "platform", "blog-route", objects), wrapper()),
            Crossplane.Part(Ref("Object", "platform", "blog-route-2", objects), wrapper("""{"type":"Synced","status":"False","reason":"ReconcileError","message":"denied"}""")),
            Crossplane.Part(Ref("Bucket", "platform", "gone", "s3.aws.m.upbound.io"), null),
          ),
          keyOf,
          now,
        )
        .rows
    assertEquals(listOf("Bucket gone Missing", "HTTPRoute blog Not synced", "HTTPRoute shop ", "Service blog "), rows.map { r -> "${r.kind} ${r.name} ${r.states.joinToString { it.en() }}" })
    assertEquals("ReconcileError: denied", rows[1].message!!.en())
    // One that could not be applied opens the Object, which says why; one in place opens the route itself.
    assertEquals(listOf("Bucket", "Object", "HTTPRoute", "Service"), rows.map { it.target!!.kind })
    assertTrue(rows.take(2).all { ManagedFilter.LOOK in it.tags })
  }

  @Test
  fun aPodACompositionMakesItselfHasTheStateItsPageGives() {
    val pod = json("""{"kind":"Pod","metadata":{"name":"probe","namespace":"platform"},"status":{"phase":"Running","containerStatuses":[{"name":"app","ready":false,"state":{"waiting":{"reason":"CrashLoopBackOff"}}}]}}""")
    val row = Crossplane.managed(listOf(Crossplane.Part(Ref("Pod", "platform", "probe"), pod)), { null }, now).rows.single()
    assertEquals(RowHealth.FAIL to "CrashLoopBackOff", row.health to row.message?.en())
  }

  @Test
  fun aCompositionNamesItsStepsAndAPackageItsVersion() {
    val composition = json("""{"kind":"Composition","spec":{"compositeTypeRef":{"apiVersion":"platform.example.com/v1","kind":"Website"},"mode":"Pipeline","pipeline":[{"step":"render","functionRef":{"name":"function-go-templating"}}]}}""")
    val p = CrossplanePages.of(CrossplanePages.API, "Composition", composition, now)!!
    assertEquals("Makes Website", p.headline!!.en())
    assertEquals(Ref("Function", null, "function-go-templating", CrossplanePages.PACKAGES), p.entries.single().target)
    val provider = json("""{"kind":"Provider","spec":{"package":"xpkg.crossplane.io/crossplane-contrib/provider-aws-s3:v2.3.0@sha256:00"},"status":{"currentRevision":"provider-aws-s3-6","conditions":[{"type":"Installed","status":"True"},{"type":"Healthy","status":"False","reason":"UnhealthyPackageRevision"}]}}""")
    val q = CrossplanePages.of(CrossplanePages.PACKAGES, "Provider", provider, now)!!
    assertEquals("Not healthy", q.headline!!.en())
    assertEquals("UnhealthyPackageRevision", q.problem!!.en())
    assertEquals("v2.3.0", q.stats.single().value.en())
    assertEquals("xpkg.crossplane.io/crossplane-contrib/provider-aws-s3@sha256:00", q.rows.single().second.en())
    assertEquals(Ref("ProviderRevision", null, "provider-aws-s3-6", CrossplanePages.PACKAGES), q.links.single().second)
  }

  @Test
  fun aDefinitionTellsWhetherItsKindIsServed() {
    val xrd = { status: String -> json("""{"kind":"CompositeResourceDefinition","spec":{"group":"platform.example.com","names":{"kind":"Website"},"scope":"Namespaced","versions":[{"name":"v1","served":true},{"name":"v0","served":false}]},"status":{"conditions":[$status]}}""") }
    val p = CrossplanePages.of(CrossplanePages.API, "CompositeResourceDefinition", xrd("""{"type":"Established","status":"True"}"""), now)!!
    assertEquals("Established", p.headline!!.en())
    assertEquals(listOf("platform.example.com", "v1", "Namespaced"), p.rows.map { it.second.en() })
    assertEquals("Not established", CrossplanePages.of(CrossplanePages.API, "CompositeResourceDefinition", xrd("""{"type":"Established","status":"False"}"""), now)!!.headline!!.en())
  }
}
