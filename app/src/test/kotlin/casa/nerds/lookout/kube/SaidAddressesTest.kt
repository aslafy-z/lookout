package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The message about an object that may hold a credential does not tell what a request was asked. */
class SaidAddressesTest {
  private val failed = "Get \"https://shop:example@ci.example.com/check?of=example\": EOF"
  private val short = "Get \"https://ci.example.com/…\": EOF"

  @Test
  fun anAddressInAnEventStopsAtItsHost() {
    fun said(kind: String?) = KubeEvent(ObjectMeta(name = "e"), ObjectReference(kind = kind, name = "web", namespace = "shop"), message = " $failed\n").said
    for (kind in listOf("Rollout", "AnalysisRun", "ScaledObject")) assertEquals(kind, short, said(kind))
    for (kind in listOf("Certificate", "Pod", null)) assertEquals("$kind", failed, said(kind))
  }

  @Test
  fun anAddressInAConditionStopsAtItsHost() {
    fun told(kind: String, message: String) =
      ObjectFacts.conditions(Json.parseToJsonElement("""{"kind":"$kind","status":{"conditions":[{"type":"Progressing","status":"False","message":${JsonPrimitive(message)}}]}}""").jsonObject).single().message
    assertEquals(listOf(short, failed, "3 of 3 pods, http://metrics"), listOf(told("Rollout", failed), told("Certificate", failed), told("Rollout", "3 of 3 pods, http://metrics")))
  }
}
