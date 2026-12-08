package casa.nerds.lookout.integrations

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FluxDriftTest {

  private fun drift(kind: String, spec: String) = FluxDrift.of(kind, Json.parseToJsonElement("""{"spec":$spec}""") as JsonObject)

  @Test
  fun aKustomizationRevertsAtEachReconcile() {
    assertEquals(FluxDrift.Reverted("10m"), drift("Kustomization", """{"interval":"10m","prune":true,"force":false}"""))
    assertEquals(FluxDrift.Reverted("1h0m0s"), drift("Kustomization", """{"interval":"1h0m0s","force":true}"""))
  }

  @Test
  fun aHelmReleaseRevertsOnlyWithDriftDetectionEnabled() {
    assertEquals(FluxDrift.Reverted("5m"), drift("HelmRelease", """{"interval":"5m","driftDetection":{"mode":"enabled"}}"""))
    assertEquals(FluxDrift.Warned, drift("HelmRelease", """{"interval":"5m","driftDetection":{"mode":"warn"}}"""))
    assertEquals(FluxDrift.NextUpgrade, drift("HelmRelease", """{"interval":"5m","driftDetection":{"mode":"disabled"}}"""))
    assertEquals(FluxDrift.NextUpgrade, drift("HelmRelease", """{"interval":"5m"}"""))
  }

  @Test
  fun aSuspendedOwnerAppliesNothing() {
    assertEquals(FluxDrift.Suspended, drift("Kustomization", """{"interval":"10m","suspend":true}"""))
    assertEquals(FluxDrift.Suspended, drift("HelmRelease", """{"interval":"5m","suspend":true,"driftDetection":{"mode":"enabled"}}"""))
  }

  @Test
  fun aSpecThatSaysTooLittleTellsNothing() {
    assertNull(drift("Kustomization", """{}"""))
    assertNull(drift("HelmRelease", """{"driftDetection":{"mode":"enabled"}}"""))
    assertNull(FluxDrift.of("Kustomization", JsonObject(emptyMap())))
  }
}
