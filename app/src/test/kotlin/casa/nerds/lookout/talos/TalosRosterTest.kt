package casa.nerds.lookout.talos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TalosRosterTest {

  private fun member(name: String, type: String, vararg addresses: String) = MemberSpec(name, addresses.toList(), name, type, "Talos (v1.14.6)")

  private fun etcd(name: String, address: String?) = TalosEtcdMember(name, name.hashCode().toLong(), false, address)

  @Test
  fun discoveredMachinesWithTheirEtcdMembershipControlPlanesFirst() {
    val roster =
      TalosRoster.of(
        listOf(member("worker-1", "worker", "10.9.0.21"), member("cp-2", "controlplane", "10.9.0.12"), member("cp-1", "init", "fd00::11", "10.9.0.11")),
        listOf(etcd("cp-1", "10.9.0.11")),
        listOf("10.9.0.11"),
      )
    assertEquals(
      listOf(
        RosterMachine("10.9.0.11", "cp-1", controlPlane = true, etcdMember = true),
        RosterMachine("10.9.0.12", "cp-2", controlPlane = true, etcdMember = false),
        RosterMachine("10.9.0.21", "worker-1", controlPlane = false, etcdMember = false),
      ),
      roster,
    )
  }

  @Test
  fun withoutTheMemberListMembershipIsUnknown() {
    val roster = TalosRoster.of(listOf(member("cp-1", "controlplane", "10.9.0.11")), null, emptyList())
    assertEquals(listOf(RosterMachine("10.9.0.11", "cp-1", controlPlane = true, etcdMember = null)), roster)
  }

  @Test
  fun aMachineIsFoundByTheNameOfItsNode() {
    fun machine(address: String, hostname: String?) = RosterMachine(address, hostname, controlPlane = null, etcdMember = null)
    val roster = listOf(machine("10.9.0.11", "cp-1"), machine("10.9.0.21", "worker-1.lab.example"), machine("10.9.0.22", null))
    assertEquals("10.9.0.11", TalosRoster.addressOf("cp-1", roster))
    assertEquals("without its domain", "10.9.0.21", TalosRoster.addressOf("worker-1", roster))
    assertNull(TalosRoster.addressOf("worker-2", roster))
    assertNull("two could be it", TalosRoster.addressOf("worker-1", roster + machine("10.9.0.23", "worker-1.other.example")))
  }

  @Test
  fun withoutDiscoveryEtcdAndTheTalosconfigNameTheMachines() {
    // A node may carry the port of its apid; the same machine is named once.
    val roster = TalosRoster.of(emptyList(), listOf(etcd("cp-1", "10.9.0.11"), etcd("cp-2", "10.9.0.12")), listOf("10.9.0.11:50000", "10.9.0.21"))
    assertEquals(
      listOf(
        RosterMachine("10.9.0.11", "cp-1", controlPlane = true, etcdMember = true),
        RosterMachine("10.9.0.12", "cp-2", controlPlane = true, etcdMember = true),
        RosterMachine("10.9.0.21", null, controlPlane = null, etcdMember = false),
      ),
      roster,
    )
  }

  @Test
  fun anEtcdMemberMatchesItsMachineByHostnameWhenItsAddressDiffers() {
    val roster = TalosRoster.of(listOf(member("cp-1", "controlplane", "192.168.1.11")), listOf(etcd("cp-1", "10.9.0.11")), emptyList())
    assertEquals(listOf(RosterMachine("192.168.1.11", "cp-1", controlPlane = true, etcdMember = true)), roster)
  }
}
