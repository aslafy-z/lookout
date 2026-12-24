package casa.nerds.lookout.talos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosFleetTest {
  private val links =
    TalosCatalog.parse(Definitions.spec("LinkStatuses.net.talos.dev", "network", listOf("link", "links"), listOf("Oper State" to "{.operationalState}", "Kind" to "{.kind}")))!!
  private val tokens = TalosCatalog.parse(Definitions.spec("UniqueMachineTokens.runtime.talos.dev", "runtime", listOf("uniquemachinetoken"), listOf("Token" to "{.token}")))!!

  private val eth0 =
    CosiResource(id = "eth0", yamlSpec = "operationalState: down\nkind: veth\nhardwareAddr: ca:28:d1:10:59:68\n", namespace = "network", type = "LinkStatuses.net.talos.dev", owner = "network.LinkStatusController")
  private val token =
    CosiResource(id = "unique-machine-token", yamlSpec = "token: s3cr3t-join-token\n", namespace = "runtime", type = "UniqueMachineTokens.runtime.talos.dev", owner = "runtime.UniqueMachineTokenController")

  private fun matches(type: TalosType, resource: CosiResource, filter: String) = TalosFleet.matches(TalosFleet.searchText(type, resource), filter)

  @Test
  fun anEmptyFilterMatchesEverything() {
    assertTrue(matches(links, eth0, ""))
    assertTrue(matches(links, eth0, "  "))
    assertTrue(matches(tokens, token, ""))
  }

  @Test
  fun matchesTheId() {
    assertTrue(matches(links, eth0, "eth"))
    assertFalse(matches(links, eth0, "bond"))
  }

  @Test
  fun matchesThePrintColumnsAsTheRowShowsThem() {
    assertTrue(matches(links, eth0, "Oper State: down"))
    assertTrue(matches(links, eth0, "veth"))
  }

  @Test
  fun matchesTheYamlBeyondThePrintColumns() {
    assertTrue(matches(links, eth0, "ca:28:d1:10:59:68"))
    assertTrue(matches(links, eth0, "hardwareAddr"))
    assertTrue(matches(links, eth0, "LinkStatusController"))
  }

  @Test
  fun ignoresCaseAndSurroundingSpaces() {
    assertTrue(matches(links, eth0, " DOWN "))
    assertTrue(matches(links, eth0, "CA:28:D1"))
  }

  @Test
  fun countsWhatEveryMachineLists() {
    val lo = eth0.copy(id = "lo", yamlSpec = "operationalState: unknown\n")
    assertEquals(3, TalosFleet.count(links, listOf(listOf(eth0, lo), listOf(eth0)), ""))
    assertEquals(2, TalosFleet.count(links, listOf(listOf(eth0, lo), listOf(eth0)), "eth0"))
    assertEquals(0, TalosFleet.count(links, listOf(emptyList(), emptyList()), ""))
  }

  @Test
  fun countsNothingWhileAMachineHasNotAnswered() {
    assertNull(TalosFleet.count(links, listOf(listOf(eth0), null), ""))
    assertNull(TalosFleet.count(links, emptyList(), ""))
  }

  @Test
  fun aMaskedTypeMatchesOnItsIdOnly() {
    assertTrue(matches(tokens, token, "unique-machine"))
    assertFalse(matches(tokens, token, "s3cr3t"))
    assertFalse(matches(tokens, token, "runtime"))
    assertFalse(matches(tokens, token, "UniqueMachineTokenController"))
  }
}
