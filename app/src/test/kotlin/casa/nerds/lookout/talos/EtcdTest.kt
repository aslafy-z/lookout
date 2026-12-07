package casa.nerds.lookout.talos

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtcdTest {

  private fun status(id: Long, leader: Long = 1, term: Long = 4, index: Long = 900, applied: Long = 900, size: Long = 100, inUse: Long = 90) =
    EtcdMemberStatus(id, size, inUse, leader, index, term, applied, emptyList(), false, "3.6.0")

  private fun view(id: Long, name: String, s: EtcdMemberStatus?, alarms: List<String> = emptyList()) = EtcdMemberView(TalosEtcdMember(name, id, false), s, alarms, if (s == null) raw("unreachable") else null)

  @Test
  fun healthyThreeMembersTolerateOne() {
    val r = Etcd.read(listOf(view(1, "a", status(1)), view(2, "b", status(2)), view(3, "c", status(3))))
    assertEquals(2, r.quorum)
    assertEquals(1, r.tolerates)
    assertEquals("a", r.leader)
    assertEquals(emptyList<String>(), r.findings.map { it.en() })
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
    assertTrue(r.findings.map { it.en() }.single(), r.findings.map { it.en() }.single().startsWith("c does not answer; 0 more failures"))
  }

  @Test
  fun losingQuorumSaysWritesStop() {
    val r = Etcd.read(listOf(view(1, "a", status(1)), view(2, "b", null), view(3, "c", null)))
    assertTrue(r.findings.map { it.en() }.first().contains("below quorum"))
  }

  @Test
  fun flagsAlarmsLagAndFreePages() {
    val r = Etcd.read(listOf(view(1, "a", status(1, applied = 10, index = 5000, size = 1000 * MIB, inUse = 200 * MIB), listOf("NOSPACE"))))
    assertEquals(3, r.findings.map { it.en() }.size)
    assertTrue(r.findings.map { it.en() }[0].contains("NOSPACE"))
    assertTrue(r.findings.map { it.en() }[1].contains("4990 entries behind"))
    assertTrue(r.findings.map { it.en() }[2].contains("80% of the database is free pages"))
  }

  @Test
  fun aFreshSmallDatabaseMostlyFreeIsNotCalledFragmented() {
    val r = Etcd.read(listOf(view(1, "a", status(1, size = 11 * MIB, inUse = 4 * MIB))))
    assertEquals(emptyList<String>(), r.findings.map { it.en() })
  }

  @Test
  fun defragmentIsSuggestedFromAHundredMibFreeAndHalfTheDatabase() {
    assertTrue(Etcd.fragmented(status(1, size = 180 * MIB, inUse = 80 * MIB)))
    assertFalse(Etcd.fragmented(status(1, size = 180 * MIB, inUse = 80 * MIB + 1)))
    // Much free space, but less than half the database: no defragment either.
    assertFalse(Etcd.fragmented(status(1, size = 1000 * MIB, inUse = 600 * MIB)))
  }

  private companion object {
    const val MIB = 1024L * 1024
  }
}
