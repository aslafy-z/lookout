package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.talos.DiskFault
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.TalosEtcdMember
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosService
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionTalosTest {

  private fun members(voters: Int, learners: Int = 0) = List(voters) { TalosEtcdMember("cp$it", it.toLong(), false) } + List(learners) { TalosEtcdMember("l$it", 100L + it, true) }

  @Test
  fun aServiceIsUnhealthyWhenItSaysSoOrNeitherRunsNorFinished() {
    val info =
      TalosNodeInfo(
        "cp0", "v1.11.0", "amd64", "metal", runsEtcd = true,
        services =
          listOf(
            TalosService("apid", "Running", healthy = true, lastMessage = ""),
            TalosService("kubelet", "Running", healthy = false, lastMessage = "connection refused"),
            TalosService("etcd", "Preparing", healthy = null, lastMessage = ""),
            TalosService("machined", "Running", healthy = null, lastMessage = ""),
            TalosService("ext-init", "Finished", healthy = null, lastMessage = ""),
          ),
      )
    assertEquals(listOf("kubelet", "etcd"), info.unhealthyServices)
  }

  @Test
  fun oneItemPerMachineWithAnUnhealthyService() {
    val items = TalosItems.services(listOf(Triple("w2", "10.0.0.12", listOf("kubelet", "containerd")), Triple("cp0", "10.0.0.1", emptyList()), Triple("w1", null, listOf("kubelet"))))
    assertEquals(listOf(TalosItem.Services("w1", null, listOf("kubelet")), TalosItem.Services("w2", "10.0.0.12", listOf("containerd", "kubelet"))), items)
    assertEquals(listOf("Machine||w1|talos-service", "Machine||w2|talos-service"), items.map { it.id.key })
    assertEquals(listOf("kubelet", "containerd+kubelet"), items.map { it.trouble })
    assertEquals(Severity.WARN, items.first().severity)
  }

  @Test
  fun threeVotersHaveAMarginAndTwoHaveNone() {
    assertEquals(emptyList<AttentionItem>(), TalosItems.etcd(members(3), emptyList(), 3, "10.0.0.1"))
    assertEquals(emptyList<AttentionItem>(), TalosItems.etcd(members(5, learners = 1), emptyList(), 5, "10.0.0.1"))
    val two = TalosItems.etcd(members(2), emptyList(), 3, "10.0.0.1")
    assertEquals(listOf(TalosItem.Etcd("10.0.0.1", emptyList(), 2, 3)), two)
    assertEquals(Severity.WARN, two.single().severity)
    assertEquals(Reason.NO_MARGIN, two.single().trouble)
    // A learner does not vote: two voters and a learner are still without margin.
    assertEquals(2, (TalosItems.etcd(members(2, learners = 1), emptyList(), 3, null).single() as TalosItem.Etcd).voters)
  }

  @Test
  fun aSingleControlPlaneIsNotListedForItsMissingMargin() {
    assertEquals(emptyList<AttentionItem>(), TalosItems.etcd(members(1), emptyList(), 1, null))
    // One member left where three machines could hold etcd is a loss.
    assertEquals(listOf(TalosItem.Etcd(null, emptyList(), 1, 3)), TalosItems.etcd(members(1), emptyList(), 3, null))
  }

  @Test
  fun anAlarmFailsWhateverTheMembers() {
    val items = TalosItems.etcd(members(3), listOf("NOSPACE"), 3, "10.0.0.1")
    assertEquals(listOf(TalosItem.Etcd("10.0.0.1", listOf("NOSPACE"), 3, 3)), items)
    assertEquals(Severity.FAIL, items.single().severity)
    assertEquals("NOSPACE", items.single().trouble)
    assertEquals("etcd||etcd|etcd", items.single().id.key)
    assertEquals(Severity.FAIL, TalosItems.etcd(null, listOf("CORRUPT"), 1, null).single().severity)
  }

  @Test
  fun membersNotReadYetTellNothing() {
    assertEquals(emptyList<AttentionItem>(), TalosItems.etcd(null, emptyList(), 3, null))
    assertEquals(emptyList<AttentionItem>(), TalosItems.etcd(emptyList(), emptyList(), 3, null))
  }

  private val each =
    listOf(
      TalosItem.Services("w1", "10.0.0.11", listOf("containerd", "kubelet")),
      TalosItem.Time("w1", "10.0.0.11", "2026-12-07T16:30:00Z"),
      TalosItem.Stage("w1", "10.0.0.11", "upgrading", "2026-12-07T16:30:00Z"),
      TalosItem.Disk("w1", "10.0.0.11", listOf(DiskFault("nvme0n1", warning = 12), DiskFault("sda", attributes = listOf("Reallocated_Sector_Ct")))),
      TalosItem.Drift(listOf("v1.14.6", "v1.14.5"), listOf(2, 1)),
      TalosItem.Etcd("10.0.0.1", emptyList(), 2, 3),
    )

  @Test
  fun eachItemSaysWhatIsWrongAndWhatItOpens() {
    assertEquals(
      listOf(
        "Talos services not healthy: containerd, kubelet",
        "Clock not in sync for 5 min: certificates and etcd need the right time",
        "Talos stage upgrading for 5 min",
        "Disk nvme0n1 fails its check: read-only now, reliability degraded; Disk sda fails its check: Reallocated_Sector_Ct at its limit",
        "v1.14.6 on 2 machines, v1.14.5 on 1 machine, and no upgrade under way",
        "2 voting members: one failure stops every write to the cluster",
      ),
      each.map { it.message(raw("5 min")).en() },
    )
    assertEquals("Clock not in sync: certificates and etcd need the right time", TalosItem.Time("w1", null, null).message(null).en())
    assertEquals("Alarm NOSPACE: writes are refused until it is resolved and disarmed", TalosItem.Etcd(null, listOf("NOSPACE"), 3, 3).message(null).en())
    val machine = MachineKey("10.0.0.11", "w1")
    assertEquals(listOf(machine, machine, machine, machine, TalosFleetKey(FleetHealth.VERSION), EtcdKey("10.0.0.1")), each.map { it.target() })
    assertEquals(listOf("Talos versions differ"), each.mapNotNull { it.title?.en() })
  }

  @Test
  fun aDiskThatTakesNoWriteIsAFailureAndOneThatIsWornIsNot() {
    fun severity(vararg faults: DiskFault) = TalosItem.Disk("w1", null, faults.toList()).severity
    assertEquals(Severity.FAIL, severity(DiskFault("sda", attributes = listOf("Reallocated_Sector_Ct")), DiskFault("nvme0n1", warning = 8)))
    assertEquals(Severity.WARN, severity(DiskFault("nvme0n1", warning = 4)))
  }

  /** A snooze is kept by these keys, and a snapshot by the serial form. */
  @Test
  fun eachItemKeepsItsKeyAndIsSaved() {
    assertEquals(listOf("Machine||w1|talos-service", "Machine||w1|talos-time", "Machine||w1|talos-stage", "Machine||w1|talos-disk", "Talos||versions|talos-drift", "etcd||etcd|etcd"), each.map { it.id.key })
    assertEquals(listOf("containerd+kubelet", "talos-time", "upgrading", "nvme0n1:12+sda:0:Reallocated_Sector_Ct", "v1.14.5+v1.14.6", Reason.NO_MARGIN), each.map { it.trouble })
    val items: List<AttentionItem> = each
    assertEquals(items, Json.decodeFromString<List<AttentionItem>>(Json.encodeToString(items)))
  }

  /** Now, the widget and the snapshot ask the item: telling one apart there is how a part of it gets forgotten. */
  @Test
  fun sharedCodeTellsNoTalosItemApart() {
    val root = File("src/main/kotlin/casa/nerds/lookout")
    val shared = listOf("ui/now", "widget", "store", "navigation").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" }.toList() } + listOf("kube/Attention.kt", "kube/AttentionGroups.kt").map { File(root, it) }
    assertTrue("run from the app's folder", shared.size > 20)
    assertEquals(emptyList<String>(), shared.filter { "TalosItem." in it.readText() }.map { it.name })
  }
}
