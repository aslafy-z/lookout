package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionFluxTest {

  private val now = Instant.parse("2026-12-04T14:06:00Z")

  private fun flux(name: String, ready: String? = "True", created: String = "2026-11-01T00:00:00Z", suspendedAt: String? = null, suspended: Boolean = suspendedAt != null, reason: String = "ReconciliationFailed", message: String = "kustomize build failed") =
    Json.parseToJsonElement(
      """{"metadata":{"namespace":"flux-system","name":"$name","creationTimestamp":"$created","managedFields":[
        {"manager":"kustomize-controller","time":"2026-12-04T14:00:00Z","fieldsV1":{"f:status":{"f:conditions":{}}}}
        ${suspendedAt?.let { """,{"manager":"flux","time":"$it","fieldsV1":{"f:spec":{"f:suspend":{}}}}""" }.orEmpty()}]},
        "spec":{"suspend":$suspended},
        "status":{"conditions":[${ready?.let { """{"type":"Ready","status":"$it","reason":"$reason","message":"$message"}""" }.orEmpty()}]}}"""
    ) as JsonObject

  @Test
  fun aFailedReconciliationIsListedWithItsReason() {
    val items = Attention.flux("Kustomization", listOf(flux("apps", ready = "False"), flux("infra"), flux("busy", ready = "Unknown"), flux("fresh", ready = null)), now)
    assertEquals(listOf(AttentionItem.Flux("Kustomization", "flux-system", "apps", raw("ReconciliationFailed: kustomize build failed"), failing = true)), items.map { it.en() })
    assertEquals(Severity.FAIL, items.single().severity)
    assertEquals("Kustomization|flux-system|apps|flux", items.single().id.key)
  }

  @Test
  fun anObjectJustCreatedIsStillSettingUp() {
    assertEquals(emptyList<AttentionItem>(), Attention.flux("HelmRelease", listOf(flux("new", ready = "False", created = "2026-12-04T14:03:00Z")), now))
  }

  @Test
  fun suspendedIsListedOnlyAfterADay() {
    val items =
      Attention.flux(
        "HelmRelease",
        listOf(
          flux("today", suspendedAt = "2026-12-04T09:00:00Z"),
          flux("forgotten", ready = "False", suspendedAt = "2026-12-01T09:00:00Z"),
          flux("undated", suspended = true),
          flux("resumed", suspendedAt = "2026-12-01T09:00:00Z", suspended = false),
        ),
        now,
      )
    assertEquals(listOf(AttentionItem.Flux("HelmRelease", "flux-system", "forgotten", raw("Suspended for 3 d"), failing = false)), items.map { it.en() })
    assertEquals(Severity.WARN, items.single().severity)
  }

  @Test
  fun failingComesBeforeSuspendedAndTheyAreDifferentTroubles() {
    val items = Attention.flux("Kustomization", listOf(flux("b-paused", suspendedAt = "2026-12-01T09:00:00Z"), flux("a-broken", ready = "False")), now)
    assertEquals(listOf("a-broken", "b-paused"), items.map { it.id.name })
    assertEquals(listOf(Reason.FAILING, Reason.SUSPENDED), items.map { it.trouble })
  }
}
