package casa.nerds.lookout.talos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtcdTest {

  private fun status(id: Long, leader: Long = 1, term: Long = 4, index: Long = 900, applied: Long = 900, size: Long = 100, inUse: Long = 90) =
    EtcdMemberStatus(id, size, inUse, leader, index, term, applied, emptyList(), false, "3.6.0")

  private fun view(id: Long, name: String, s: EtcdMemberStatus?, alarms: List<String> = emptyList()) = EtcdMemberView(TalosEtcdMember(name, id, false), s, alarms, if (s == null) "unreachable" else null)

  @Test
  fun healthyThreeMembersTolerateOne() {
    val r = Etcd.read(listOf(view(1, "a", status(1)), view(2, "b", status(2)), view(3, "c", status(3))))
    assertEquals(2, r.quorum)
    assertEquals(1, r.tolerates)
    assertEquals("a", r.leader)
    assertEquals(emptyList<String>(), r.findings)
  }

  @Test
  fun aSingleMemberToleratesNothing() {
    val r = Etcd.read(listOf(view(1, "polaris", status(1))))
    assertEquals(1, r.quorum)
    assertEquals(0, r.tolerates)
  }

  @Test
  fun namesTheSilentMemberAndTheMarginLeft() {
    val r = Etcd.read(listOf(view(1, "a", status(1)), view(2, "b", status(2)), view(3, "c", null)))
    assertTrue(r.findings.single(), r.findings.single().startsWith("c does not answer; 0 more failures"))
  }

  @Test
  fun losingQuorumSaysWritesStop() {
    val r = Etcd.read(listOf(view(1, "a", status(1)), view(2, "b", null), view(3, "c", null)))
    assertTrue(r.findings.first().contains("below quorum"))
  }

  @Test
  fun flagsAlarmsLagAndFreePages() {
    val r = Etcd.read(listOf(view(1, "a", status(1, applied = 10, index = 5000, size = 1000, inUse = 200), listOf("NOSPACE"))))
    assertEquals(3, r.findings.size)
    assertTrue(r.findings[0].contains("NOSPACE"))
    assertTrue(r.findings[1].contains("4990 entries behind"))
    assertTrue(r.findings[2].contains("80% of the database is free pages"))
  }
}
