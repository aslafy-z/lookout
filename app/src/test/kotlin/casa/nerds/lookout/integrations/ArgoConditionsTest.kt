package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArgoConditionsTest {
  private fun app(vararg conditions: ArgoCondition) = ArgoApp(status = ArgoStatus(conditions = conditions.toList()))

  @Test
  fun anErrorComesBeforeAWarning() {
    val read =
      ArgoConditions.problems(
        app(
          ArgoCondition("OrphanedResourceWarning", "Application has 2 orphaned resources", "2026-12-10T11:55:00Z"),
          ArgoCondition("ComparisonError", "Failed to load target state: app path does not exist", "2026-12-10T11:50:00Z"),
        )
      )
    assertEquals(listOf(true, false), read.map { it.error })
    assertEquals("Cannot compare with the source", read[0].title?.en())
    assertEquals("app path does not exist", read[0].line?.en())
    assertEquals("Failed to load target state: app path does not exist", read[0].message)
    assertEquals(Instant.parse("2026-12-10T11:50:00Z"), read[0].since)
  }

  @Test
  fun orphansAreCountedInTheTitleAndNotSaidAgain() {
    val orphans = ArgoConditions.problems(app(ArgoCondition("OrphanedResourceWarning", "Application has 8 orphaned resources"))).single()
    assertEquals("8 orphaned resources", orphans.title?.en())
    assertNull(orphans.message)
    val uncounted = ArgoConditions.problems(app(ArgoCondition("OrphanedResourceWarning", "too many to say"))).single()
    assertEquals("Orphaned resources", uncounted.title?.en())
    assertEquals("too many to say", uncounted.message)
  }

  @Test
  fun aTypeLookoutDoesNotKnowKeepsItsNameAndItsMessage() {
    val other = ArgoConditions.problems(app(ArgoCondition("SomeNewError", "it broke"))).single()
    assertEquals(true, other.error)
    assertNull(other.title)
    assertEquals("it broke", other.line?.en())
    val silent = ArgoConditions.problems(app(ArgoCondition("SomeNewError", " "))).single()
    assertNull(silent.line)
    assertNull(silent.message)
  }

  @Test
  fun theCauseOfAHelmErrorComesWithoutTheCommand() {
    val steps = "Failed to load target state: failed to generate manifest for source 1 of 2: rpc error: code = Unknown desc = Manifest generation error (cached): "
    assertEquals(
      "shop/templates/web.yaml:14:22: at <.Values.web.port>: nil pointer evaluating interface {}.port",
      ArgoConditions.cause(
        "$steps`helm template . --name-template shop --include-crds` failed exit status 1: Error: template: shop/templates/web.yaml:14:22: executing \"shop/templates/web.yaml\" at <.Values.web.port>: nil pointer evaluating interface {}.port\n\nUse --debug flag to render out invalid YAML"
      ),
    )
    assertEquals(
      "shop/templates/_names.tpl:4:9: at <.Values.name>: nil pointer evaluating interface {}.name",
      ArgoConditions.cause(
        "$steps`helm template .` failed exit status 1: Error: template: shop/templates/web.yaml:3:5: executing \"shop/templates/web.yaml\" at <include \"names\" .>: error calling include: template: shop/templates/_names.tpl:4:9: executing \"names\" at <.Values.name>: nil pointer evaluating interface {}.name"
      ),
    )
    assertEquals("failed to list refs: authentication required", ArgoConditions.cause("${steps}failed to list refs: authentication required"))
  }

  @Test
  fun theCauseOfAFailedSyncComesWithoutTheAttempt() {
    assertEquals("Service \"web\" is invalid (retried 5 times).", ArgoConditions.cause("Failed last sync attempt to 4be1a7f: one or more objects failed to apply, reason: Service \"web\" is invalid (retried 5 times)."))
    assertEquals("Service \"web\" is invalid", ArgoConditions.cause("Failed last sync attempt to [0.63.2 4be1a7f]: one or more synchronization tasks completed unsuccessfully, reason: Service \"web\" is invalid"))
  }

  @Test
  fun aMessageNothingWrapsStaysWhole() {
    assertEquals("application destination is not permitted: exit", ArgoConditions.cause("application destination is not permitted: exit"))
    // Nothing is left after the last step: better the whole message than none.
    assertEquals("command failed: exit status 1", ArgoConditions.cause("command failed: exit status 1"))
  }
}
