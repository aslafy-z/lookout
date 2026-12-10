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
    // A HelmRelease without drift correction keeps an edit after resuming too, until an upgrade.
    assertEquals(FluxDrift.NextUpgrade, drift("HelmRelease", """{"interval":"5m","suspend":true}"""))
    assertEquals(FluxDrift.Warned, drift("HelmRelease", """{"interval":"5m","suspend":true,"driftDetection":{"mode":"warn"}}"""))
  }

  private fun driftOf(kind: String, spec: String, labels: Map<String, String> = emptyMap(), annotations: Map<String, String> = emptyMap()) =
    FluxDrift.of(kind, Json.parseToJsonElement("""{"spec":$spec}""") as JsonObject, labels, annotations)

  @Test
  fun anObjectAKustomizationLeavesAloneKeepsItsEdits() {
    val spec = """{"interval":"10m"}"""
    assertEquals(FluxDrift.Left, driftOf("Kustomization", spec, annotations = mapOf("kustomize.toolkit.fluxcd.io/reconcile" to "disabled")))
    // IfNotPresent counts only in Git: on the live object it changes nothing.
    assertEquals(FluxDrift.Reverted("10m"), driftOf("Kustomization", spec, annotations = mapOf("kustomize.toolkit.fluxcd.io/ssa" to "IfNotPresent")))
    assertEquals(FluxDrift.Left, driftOf("Kustomization", spec, labels = mapOf("kustomize.toolkit.fluxcd.io/ssa" to "ignore")))
    // A suspended Kustomization would not put it back on resuming either.
    assertEquals(FluxDrift.Left, driftOf("Kustomization", """{"interval":"10m","suspend":true}""", annotations = mapOf("kustomize.toolkit.fluxcd.io/ssa" to "Ignore")))
    // Merge keeps what others added, but still applies what Git holds.
    assertEquals(FluxDrift.Reverted("10m"), driftOf("Kustomization", spec, annotations = mapOf("kustomize.toolkit.fluxcd.io/ssa" to "Merge")))
    // The marks of the other controller say nothing here.
    assertEquals(FluxDrift.Reverted("10m"), driftOf("Kustomization", spec, annotations = mapOf("helm.toolkit.fluxcd.io/driftDetection" to "disabled")))
  }

  @Test
  fun anObjectOutOfDriftDetectionKeepsItsEditsUntilAnUpgrade() {
    val spec = """{"interval":"5m","driftDetection":{"mode":"enabled"}}"""
    assertEquals(FluxDrift.NextUpgrade, driftOf("HelmRelease", spec, annotations = mapOf("helm.toolkit.fluxcd.io/driftDetection" to "disabled")))
    assertEquals(FluxDrift.NextUpgrade, driftOf("HelmRelease", """{"interval":"5m","driftDetection":{"mode":"warn"}}""", labels = mapOf("helm.toolkit.fluxcd.io/driftDetection" to "disabled")))
    assertEquals(FluxDrift.Reverted("5m"), driftOf("HelmRelease", spec, annotations = mapOf("kustomize.toolkit.fluxcd.io/reconcile" to "disabled")))
    // Resuming would not put it back either.
    assertEquals(FluxDrift.NextUpgrade, driftOf("HelmRelease", """{"interval":"5m","suspend":true,"driftDetection":{"mode":"enabled"}}""", annotations = mapOf("helm.toolkit.fluxcd.io/driftDetection" to "disabled")))
  }

  @Test
  fun aSpecThatSaysTooLittleTellsNothing() {
    assertNull(drift("Kustomization", """{}"""))
    assertNull(drift("HelmRelease", """{"driftDetection":{"mode":"enabled"}}"""))
    assertNull(FluxDrift.of("Kustomization", JsonObject(emptyMap())))
  }
}
