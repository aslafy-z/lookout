package casa.nerds.lookout.integrations

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ArgoDriftTest {

  private val json = Json { ignoreUnknownKeys = true }

  private fun drift(syncPolicy: String?) =
    json.decodeFromString(ArgoApp.serializer(), """{"metadata":{"name":"shop"}${syncPolicy?.let { ""","spec":{"syncPolicy":$it}""" }.orEmpty()}}""").drift

  @Test
  fun onlySelfHealRevertsALiveEdit() {
    assertEquals(ArgoDrift.REVERTED, drift("""{"automated":{"prune":true,"selfHeal":true}}"""))
  }

  @Test
  fun autoSyncWithoutSelfHealLeavesTheEditUntilTheNextSync() {
    assertEquals(ArgoDrift.NEXT_SYNC, drift("""{"automated":{}}"""))
    assertEquals(ArgoDrift.NEXT_SYNC, drift("""{"automated":{"prune":true,"selfHeal":false}}"""))
  }

  @Test
  fun withoutAutoSyncTheEditStaysUntilSomeoneSyncs() {
    assertEquals(ArgoDrift.MANUAL, drift(null))
    assertEquals(ArgoDrift.MANUAL, drift("""{"syncOptions":["CreateNamespace=true"]}"""))
    // Argo CD 3 turns auto-sync off and keeps its settings.
    assertEquals(ArgoDrift.MANUAL, drift("""{"automated":{"enabled":false,"selfHeal":true}}"""))
    assertEquals(ArgoDrift.REVERTED, drift("""{"automated":{"enabled":true,"selfHeal":true}}"""))
  }

  private fun autoSync(syncPolicy: String?) =
    json.decodeFromString(ArgoApp.serializer(), """{"metadata":{"name":"shop"}${syncPolicy?.let { ""","spec":{"syncPolicy":$it}""" }.orEmpty()}}""").autoSync

  @Test
  fun autoSyncAgreesWithTheDrift() {
    assertEquals(true, autoSync("""{"automated":{}}"""))
    assertEquals(true, autoSync("""{"automated":{"enabled":true,"selfHeal":true}}"""))
    assertEquals(false, autoSync(null))
    assertEquals(false, autoSync("""{"automated":{"enabled":false,"prune":true}}"""))
  }
}
