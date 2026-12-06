package casa.nerds.lookout.talos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosValuesTest {
  private fun type(name: String, namespace: String, columns: List<Pair<String, String>> = emptyList()) = TalosCatalog.parse(Definitions.spec(name, namespace, listOf(name.substringBefore('.').lowercase()), columns))!!

  private val peers =
    type(
      "KubeSpanPeerStatuses.kubespan.talos.dev",
      "kubespan",
      listOf("Label" to "{.label}", "Endpoint" to "{.endpoint}", "State" to "{.state}", "Rx" to "{.receiveBytes}", "Tx" to "{.transmitBytes}"),
    )
  private val key = "mB6WlFOR66Jx5rtPMIpxJ3s4XHyer9NCzqWPP7idGRo="
  private val peer = CosiResource(key, "label: wasabi\nendpoint: 192.168.0.12:51820\nstate: up\nreceiveBytes: 1288490188\ntransmitBytes: 734003\nlastHandshakeTime: 2026-12-06T10:00:00Z\n")

  @Test
  fun aKubeSpanPeerGoesByItsLabelThenItsEndpoint() {
    assertEquals("wasabi", TalosValues.title(peers, peer))
    assertEquals("192.168.0.12:51820", TalosValues.title(peers, peer.copy(yamlSpec = "label: \"\"\nendpoint: 192.168.0.12:51820\n")))
    // A spec that names nothing leaves the id.
    assertNull(TalosValues.title(peers, peer.copy(yamlSpec = "state: unknown\n")))
    assertNull(TalosValues.title(peers, peer.copy(yamlSpec = "")))
  }

  @Test
  fun typesKnownToGoByAKeyOrARankAreNamedBySpec() {
    val affiliates = type("Affiliates.cluster.talos.dev", "cluster")
    assertEquals("polaris", TalosValues.title(affiliates, CosiResource("coLuAXiKB4TFNbeYz7lgTvw6wTPnchxhNT59KLCyvdD", "nodeId: coLuAXiKB4TFNbeYz7lgTvw6wTPnchxhNT59KLCyvdD\nhostname: polaris\nnodename: polaris-node\n")))
    val extensions = type("ExtensionStatuses.runtime.talos.dev", "runtime")
    assertEquals("iscsi-tools", TalosValues.title(extensions, CosiResource("0", "image: ghcr.io/siderolabs/iscsi-tools:v0.1.4\nmetadata:\n    name: iscsi-tools\n    version: v0.1.4\n")))
    // An extension whose id is already its name keeps one line.
    assertNull(TalosValues.title(extensions, CosiResource("modules.dep", "metadata:\n    name: modules.dep\n")))
    val endpoints = type("KubeSpanEndpoints.kubespan.talos.dev", "kubespan")
    assertEquals("192.168.0.12:51820", TalosValues.title(endpoints, CosiResource(key, "affiliateID: coLuAXiKB4TFNbeYz7lgTvw6wTPnchxhNT59KLCyvdD\nendpoint: 192.168.0.12:51820\n")))
  }

  @Test
  fun anyOtherTypeIsNamedBySpecOnlyWhenItsIdTellsNothing() {
    val links = type("LinkStatuses.net.talos.dev", "network")
    // eth0 is a name: the alias in its spec does not replace it.
    assertNull(TalosValues.title(links, CosiResource("eth0", "name: enp3s0\nkind: veth\n")))
    val unknown = type("Things.example.talos.dev", "runtime")
    assertEquals("first", TalosValues.title(unknown, CosiResource("7", "name: first\n")))
    assertEquals("node-a", TalosValues.title(unknown, CosiResource("ab".repeat(32), "size: 3\nhostname: node-a\n")))
    assertNull(TalosValues.title(unknown, CosiResource("7", "count: 3\n")))
  }

  @Test
  fun aKeyOrANumberIsOpaqueAndANameIsNot() {
    assertTrue(TalosValues.opaque(key))
    assertTrue(TalosValues.opaque("coLuAXiKB4TFNbeYz7lgTvw6wTPnchxhNT59KLCyvdD"))
    assertTrue(TalosValues.opaque("ef".repeat(32)))
    assertTrue(TalosValues.opaque("12"))
    assertFalse(TalosValues.opaque("eth0"))
    assertFalse(TalosValues.opaque("kube-system/kube-apiserver-lookout-dev-controlplane-1"))
    assertFalse(TalosValues.opaque("inet4/10.5.0.1//1024"))
    assertFalse(TalosValues.opaque("lookoutdevcontrolplaneonewithaverylongname"))
    assertFalse(TalosValues.opaque(""))
  }

  @Test
  fun byteCountersReadAsSizes() {
    assertEquals("1.2 GiB", TalosValues.size("receiveBytes", "1288490188"))
    assertEquals("717 KiB", TalosValues.size("transmitBytes", "734003"))
    assertEquals("512 B", TalosValues.size("rx_bytes", "512"))
    assertEquals("465.8 GiB", TalosValues.size("size", "500107862016"))
    assertEquals("3.6 TiB", TalosValues.size("size", "4000787030016"))
    assertEquals("5.5 MiB", TalosValues.size("receiveBytes", "5767168"))
    // Not a count of bytes, or not a number: left as written.
    assertNull(TalosValues.size("mtu", "1500"))
    assertNull(TalosValues.size("pretty_size", "500 GB"))
    assertNull(TalosValues.size("size", "large"))
    assertNull(TalosValues.size("sizeMiB", "16384"))
  }

  @Test
  fun aRowTellsItsCountersAsSizesAndLeavesOutWhatItIsCalledBy() {
    assertEquals("Label: wasabi · Endpoint: 192.168.0.12:51820 · State: up · Rx: 1.2 GiB · Tx: 717 KiB", peers.summary(peer))
    assertEquals("Endpoint: 192.168.0.12:51820 · State: up · Rx: 1.2 GiB · Tx: 717 KiB", peers.summary(peer, TalosValues.title(peers, peer)))
  }
}
