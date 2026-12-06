package casa.nerds.lookout.kube

import casa.nerds.lookout.talos.TalosEtcdMember
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosService
import org.junit.Assert.assertEquals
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
    val items = Attention.talosServices(listOf(Triple("w2", "10.0.0.12", listOf("kubelet", "containerd")), Triple("cp0", "10.0.0.1", emptyList()), Triple("w1", null, listOf("kubelet"))))
    assertEquals(listOf(AttentionItem.TalosServices("w1", null, listOf("kubelet")), AttentionItem.TalosServices("w2", "10.0.0.12", listOf("containerd", "kubelet"))), items)
    assertEquals(listOf("Machine||w1|talos-service", "Machine||w2|talos-service"), items.map { it.id.key })
    assertEquals(listOf("kubelet", "containerd+kubelet"), items.map { it.trouble })
    assertEquals(Severity.WARN, items.first().severity)
  }

  @Test
  fun threeVotersHaveAMarginAndTwoHaveNone() {
    assertEquals(emptyList<AttentionItem>(), Attention.etcd(members(3), emptyList(), 3, "10.0.0.1"))
    assertEquals(emptyList<AttentionItem>(), Attention.etcd(members(5, learners = 1), emptyList(), 5, "10.0.0.1"))
    val two = Attention.etcd(members(2), emptyList(), 3, "10.0.0.1")
    assertEquals(listOf(AttentionItem.Etcd("10.0.0.1", emptyList(), 2, 3)), two)
    assertEquals(Severity.WARN, two.single().severity)
    assertEquals(Reason.NO_MARGIN, two.single().trouble)
    // A learner does not vote: two voters and a learner are still without margin.
    assertEquals(2, (Attention.etcd(members(2, learners = 1), emptyList(), 3, null).single() as AttentionItem.Etcd).voters)
  }

  @Test
  fun aSingleControlPlaneIsNotListedForItsMissingMargin() {
    assertEquals(emptyList<AttentionItem>(), Attention.etcd(members(1), emptyList(), 1, null))
    // One member left where three machines could hold etcd is a loss.
    assertEquals(listOf(AttentionItem.Etcd(null, emptyList(), 1, 3)), Attention.etcd(members(1), emptyList(), 3, null))
  }

  @Test
  fun anAlarmFailsWhateverTheMembers() {
    val items = Attention.etcd(members(3), listOf("NOSPACE"), 3, "10.0.0.1")
    assertEquals(listOf(AttentionItem.Etcd("10.0.0.1", listOf("NOSPACE"), 3, 3)), items)
    assertEquals(Severity.FAIL, items.single().severity)
    assertEquals("NOSPACE", items.single().trouble)
    assertEquals("etcd||etcd|etcd", items.single().id.key)
    assertEquals(Severity.FAIL, Attention.etcd(null, listOf("CORRUPT"), 1, null).single().severity)
  }

  @Test
  fun membersNotReadYetTellNothing() {
    assertEquals(emptyList<AttentionItem>(), Attention.etcd(null, emptyList(), 3, null))
    assertEquals(emptyList<AttentionItem>(), Attention.etcd(emptyList(), emptyList(), 3, null))
  }
}
