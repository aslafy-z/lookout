package casa.nerds.lookout.talos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Specs below are shaped like what `talosctl get -o yaml` showed on a Talos 1.14 cluster. */
class CosiTest {

  @Test
  fun readsDiskSpecsAndTellsRealDrives() {
    val loop = CosiResource("loop0", "dev_path: /dev/loop0\nsize: 4096\npretty_size: 4.1 kB\nreadonly: true\ncdrom: false\nbus_path: /virtual\n").spec(DiskSpec.serializer())
    val nvme =
      CosiResource("nvme0n1", "dev_path: /dev/nvme0n1\nsize: 1000204886016\npretty_size: 1.0 TB\nmodel: Samsung SSD 980\ntransport: nvme\nrotational: false\nreadonly: false\n")
        .spec(DiskSpec.serializer())
    assertFalse(loop.physical)
    assertTrue(nvme.physical)
    assertEquals("Samsung SSD 980", nvme.model)
  }

  @Test
  fun readsKubeSpanPeers() {
    val peer =
      CosiResource(
          "key",
          "endpoint: 89.84.131.221:51820\nlabel: valinor\nstate: up\nreceiveBytes: 243962461680\ntransmitBytes: 62261112176\nlastHandshakeTime: 2026-12-04T17:22:40.040979626Z\nlastUsedEndpoint: '[2001:db8::1]:51820'\n",
        )
        .spec(KubeSpanPeerSpec.serializer())
    assertEquals("valinor", peer.label)
    assertEquals("up", peer.state)
    assertEquals(243962461680, peer.receiveBytes)
  }

  @Test
  fun readsMembers() {
    val m =
      CosiResource("edge-fr-par-1", "nodeId: abc\naddresses:\n    - 100.67.174.9\n    - 192.168.22.6\nhostname: edge-fr-par-1\nmachineType: worker\noperatingSystem: Talos (v1.14.7)\n")
        .spec(MemberSpec.serializer())
    assertEquals(listOf("100.67.174.9", "192.168.22.6"), m.addresses)
    assertEquals("worker", m.machineType)
  }
}
