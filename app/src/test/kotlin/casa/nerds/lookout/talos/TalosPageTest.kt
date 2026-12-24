package casa.nerds.lookout.talos

import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.MASK
import casa.nerds.lookout.page.PageSection
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosPageTest {
  private fun type(name: String, namespace: String) = TalosCatalog.parse(Definitions.spec(name, namespace, listOf(name.substringBefore('.').lowercase())))!!

  private val now = Instant.parse("2026-12-07T07:48:50Z")
  private val ethernet = type("EthernetStatuses.net.talos.dev", "network")
  private val eth0 =
    CosiResource(
      id = "eth0",
      yamlSpec = "linkState: true\nport: TwistedPair\nduplex: Full\nfeatures:\n    tx-scatter-gather: on\n    rx-gro: off\nourModes:\n    - 10000baseT/Full\n",
      namespace = "network",
      type = "EthernetStatuses.net.talos.dev",
      version = "1",
      owner = "network.EthernetStatusController",
      phase = "running",
      created = Instant.parse("2026-12-07T04:48:50Z"),
      updated = Instant.parse("2026-12-07T07:48:00Z"),
    )

  private fun PageSection.Facts.en() = rows.map { (k, v) -> k.en() to v.en() }

  private fun List<PageSection>.facts() = filterIsInstance<PageSection.Facts>().single()

  private fun List<PageSection>.values(title: String) = filterIsInstance<PageSection.Values>().single { it.title.en() == title }

  @Test
  fun aResourceReadsAsAPageOfFactsAndSpecFields() {
    val page = TalosPage.of(ethernet, eth0, "worker-1", now)
    assertEquals("eth0", page.title)
    assertEquals("worker-1 · EthernetStatuses", page.subtitle)
    assertEquals(listOf("id" to "eth0", "type" to "EthernetStatuses.net.talos.dev"), page.copies.map { it.what.en() to it.text })
    assertEquals(
      listOf(
        "Type" to "EthernetStatuses.net.talos.dev",
        "Namespace" to "network",
        "Version" to "1",
        "Phase" to "running",
        "Owner" to "network.EthernetStatusController",
        "Created" to ObjectFacts.moment(eth0.created!!, now).en(),
        "Updated" to ObjectFacts.moment(eth0.updated!!, now).en(),
      ),
      page.sections.facts().en(),
    )
    // Every fact copies; a time copies as the machine wrote it.
    val copies = page.sections.facts().copies.mapKeys { it.key.en() }
    assertEquals(listOf("Type", "Namespace", "Version", "Phase", "Owner", "Created", "Updated"), copies.keys.toList())
    assertEquals("2026-12-07T04:48:50Z", copies["Created"])
    assertEquals("network.EthernetStatusController", copies["Owner"])
    val spec = page.sections.values("Spec")
    assertEquals(listOf("linkState", "port", "duplex", "features", "ourModes"), spec.values.map { it.key })
    assertEquals(KeyValue("linkState", "true"), spec.values[0])
    assertEquals("10000baseT/Full", spec.values[4].value)
    // A nested field keeps its YAML, says how many fields it holds, and is colored.
    val features = spec.values[3]
    assertEquals("tx-scatter-gather: on\nrx-gro: off", features.value)
    assertEquals("2 fields", features.detail?.en())
    assertTrue(features.yaml)
    assertFalse(features.hidden)
    assertEquals(eth0.metadataYaml() + eth0.specYaml(), page.yaml)
    assertNull(page.maskedYaml)
    // A Talos resource has no events: the page has no Events tab.
    assertNull(page.events)
    assertNull(page.headline)
  }

  @Test
  fun aSectionOrderOfDetailsLabelsThenSpec() {
    val page = TalosPage.of(ethernet, eth0.copy(labels = mapOf("talos.dev/b" to "2", "talos.dev/a" to "1")), "worker-1", now)
    assertEquals(listOf("Details", "Labels", "Spec"), page.sections.map { it.title.en() })
    assertEquals(listOf(KeyValue("talos.dev/a", "1"), KeyValue("talos.dev/b", "2")), page.sections.values("Labels").values)
  }

  @Test
  fun aFieldThatHoldsAnEmptyStringIsLeftOut() {
    val page = TalosPage.of(ethernet, eth0.copy(yamlSpec = "linkState: true\ndriver: \"\"\nport: TwistedPair\n"), "worker-1", now)
    assertEquals(listOf("linkState", "port"), page.sections.values("Spec").values.map { it.key })
  }

  @Test
  fun aCountOfBytesReadsAsASizeAndCopiesExactly() {
    val volumes = type("VolumeStatuses.block.talos.dev", "runtime")
    val page = TalosPage.of(volumes, CosiResource("EPHEMERAL", "phase: ready\nsize: 1288490188\n"), "cp-1", now)
    val size = page.sections.values("Spec").values.single { it.key == "size" }
    assertEquals("1288490188", size.value)
    assertEquals("1.2 GiB (1288490188 bytes)", size.shown?.en())
  }

  @Test
  fun aResourceCalledByItsSpecKeepsItsIdInTheFacts() {
    val peers = type("KubeSpanPeerStatuses.kubespan.talos.dev", "kubespan")
    val key = "mB6WlFOR66Jx5rtPMIpxJ3s4XHyer9NCzqWPP7idGRo="
    val page = TalosPage.of(peers, CosiResource(key, "label: wasabi\nstate: up\n", namespace = "kubespan"), "cp-1", now)
    assertEquals("wasabi", page.title)
    assertEquals("ID" to key, page.sections.facts().en().first { it.first == "ID" })
    assertEquals(listOf("id" to key, "name" to "wasabi", "type" to "KubeSpanPeerStatuses.kubespan.talos.dev"), page.copies.map { it.what.en() to it.text })
  }

  @Test
  fun aMaskedTypeHidesItsSpecItsNameAndItsYaml() {
    val tokens = type("UniqueMachineTokens.cluster.talos.dev", "cluster")
    assertTrue(TalosGate.masked(tokens))
    val secret = "s3cr3t-token-of-the-machine"
    val r = CosiResource("12", "token: $secret\nlabel: named\n", namespace = "cluster")
    val page = TalosPage.of(tokens, r, "cp-1", now)
    // Its id stays its title: a name read from the spec would show a hidden value.
    assertEquals("12", page.title)
    assertTrue(page.copies.none { it.text.contains(secret) || it.text == "named" })
    // The spec says nothing of itself, keys included, until shown.
    val spec = page.sections.values("Spec")
    assertEquals("Hidden until shown: it is a credential.", spec.masked?.en())
    assertTrue(spec.values.none { it.hidden })
    val masked = page.maskedYaml!!
    assertFalse(masked.contains(secret))
    assertTrue(masked.endsWith("spec: $MASK"))
    assertTrue(page.yaml.contains(secret))
  }

  @Test
  fun aSpecWithNoFieldsSaysToReadTheYaml() {
    val page = TalosPage.of(ethernet, eth0.copy(yamlSpec = "just a scalar\n"), "worker-1", now)
    val spec = page.sections.values("Spec")
    assertTrue(spec.values.isEmpty())
    assertEquals("No fields to list. See the YAML.", spec.empty?.en())
  }

  @Test
  fun aRowIsCalledByItsSpecWithoutRepeatingTheName() {
    val peers = TalosCatalog.parse(Definitions.spec("KubeSpanPeerStatuses.kubespan.talos.dev", "kubespan", listOf("kubespanpeerstatus"), listOf("Label" to "{.label}", "State" to "{.state}")))!!
    val r = CosiResource("mB6WlFOR66Jx5rtPMIpxJ3s4XHyer9NCzqWPP7idGRo=", "label: wasabi\nstate: up\nready: true\n")
    assertEquals(TalosRow(r, "wasabi", "State: up", true), TalosPage.row(peers, r))
    // A masked type says nothing of its health.
    val tokens = type("UniqueMachineTokens.cluster.talos.dev", "cluster")
    assertNull(TalosPage.row(tokens, CosiResource("12", "ready: true\n")).ok)
  }

  @Test
  fun aStatusFieldTellsTheHealthOfARow() {
    assertEquals(true, TalosPage.ok(CosiResource("machine", "stage: running\nstatus:\n    ready: true\n    unmetConditions: []\n")))
    assertEquals(false, TalosPage.ok(CosiResource("kubelet", "running: true\nhealthy: false\n")))
    assertEquals(true, TalosPage.ok(CosiResource("node", "nodeReady: true\n")))
    assertEquals(false, TalosPage.ok(CosiResource("time", "synced: false\n")))
    // A link that is down says nothing of health: an unused port is down.
    assertNull(TalosPage.ok(CosiResource("eth1", "linkState: false\noperationalState: down\n")))
    assertNull(TalosPage.ok(CosiResource("x", "ready: maybe\n")))
    assertNull(TalosPage.ok(CosiResource("x", "")))
  }
}
