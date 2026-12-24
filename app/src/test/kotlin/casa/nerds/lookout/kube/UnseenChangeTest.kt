package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** A custom object whose status is of an earlier generation than its spec: its operator is down, or stuck. */
class UnseenChangeTest {
  private val now = Instant.parse("2026-12-24T10:00:00Z")
  private val ready = ObjectState(raw("Ready"), null, null)
  private val broken = ObjectState(raw("Not ready"), raw("NoSecret"), PageHealth.FAIL)

  /**
   * A Grafana changed at [changed], its status of generation [observed] written at [reported],
   * through the subresource when [own], with a condition of generation [condition].
   */
  private fun grafana(observed: String?, changed: String = "2026-12-24T09:30:00Z", reported: String = "2026-12-20T08:00:00Z", condition: Int? = null, spec: String = "{}", own: Boolean = true, more: String = ""): JsonObject {
    val status = if (own) ""","subresource":"status"""" else ""
    val conditions = condition?.let { """"conditions":[{"type":"Ready","status":"False","observedGeneration":$it}]""" }
    return KubeClient.json.decodeFromString(
      JsonObject.serializer(),
      """{"metadata":{"name":"main","generation":4$more,"managedFields":[
      {"manager":"kubectl-edit","operation":"Update","time":"$changed","fieldsV1":{"f:spec":{"f:version":{}}}},
      {"manager":"operator","operation":"Update","time":"$reported","fieldsV1":{"f:status":{"f:observedGeneration":{}}}$status}]},
      "spec":$spec,"status":{${listOfNotNull(observed?.let { """"observedGeneration":$it""" }, conditions).joinToString(",")}}}""",
    )
  }

  private fun told(obj: JsonObject, state: ObjectState = ready) = UnseenChange.told(state, obj, now)

  @Test
  fun aStateFromBeforeTheLastChangeAsksForALook() {
    val told = told(grafana("3"))
    assertEquals("Its controller has not reported on the change made 30 min ago: this state is from before it", told.problem?.en())
    assertEquals(PageHealth.WARN, told.health)
    assertEquals("Ready", told.headline?.en())
  }

  @Test
  fun aBrokenObjectStaysBrokenAndKeepsItsWords() {
    val told = told(grafana("3", condition = 3), broken)
    assertEquals("NoSecret\nIts controller has not reported on the change made 30 min ago: this state is from before it", told.problem?.en())
    assertEquals(PageHealth.FAIL, told.health)
  }

  /** A controller may write the generation of the status only when it succeeds, as Flux does. */
  @Test
  fun aControllerThatFailedOnTheChangeHasReportedOnIt() {
    assertEquals("its condition is of the change", broken, told(grafana("3", condition = 4), broken))
    assertEquals("its status was written since", broken, told(grafana("3", reported = "2026-12-24T09:31:00Z", condition = 3), broken))
    assertEquals("nothing dates its failure", broken, told(grafana("3"), broken))
  }

  @Test
  fun aStatusOfTheSpecAsItIsSaysNothing() {
    assertEquals(ready, told(grafana("4")))
    assertEquals("a kind that tells no generation", ready, told(grafana(null)))
    assertEquals("a hash, as some controllers write", ready, told(grafana(""""6b7f9c"""")))
  }

  @Test
  fun aChangeJustMadeIsLeftToItsController() = assertEquals(ready, told(grafana("3", changed = "2026-12-24T09:57:00Z")))

  @Test
  fun anObjectStoppedOnPurposeOrLeavingSaysNothing() {
    assertEquals(ready, told(grafana("3", spec = """{"suspend":true}""")))
    assertEquals(ready, told(grafana("3", spec = """{"paused":true}""")))
    assertEquals(ready, told(grafana("3", more = ""","deletionTimestamp":"2026-12-24T09:40:00Z"""")))
  }

  /** Without the subresource, the write of the status is itself a new generation. */
  @Test
  fun aKindWithoutAStatusSubresourceSaysNothing() = assertEquals(ready, told(grafana("3", own = false)))
}
