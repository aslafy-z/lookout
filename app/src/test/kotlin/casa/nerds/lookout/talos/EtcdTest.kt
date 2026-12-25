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

  private fun read(views: List<EtcdMemberView>) = Etcd.read(EtcdMembers(views))

  @Test
  fun healthyThreeMembersTolerateOne() {
    val r = read(listOf(view(1, "a", status(1)), view(2, "b", status(2)), view(3, "c", status(3))))
    assertEquals(2, r.quorum)
    assertEquals(1, r.tolerates)
    assertEquals("a", r.leader)
    assertEquals(emptyList<String>(), r.findings.map { it.en() })
  }

  @Test
  fun aSingleMemberToleratesNothing() {
    val r = read(listOf(view(1, "polaris", status(1))))
    assertEquals(1, r.quorum)
    assertEquals(0, r.tolerates)
  }

  @Test
  fun namesTheSilentMemberAndTheMarginLeft() {
    val r = read(listOf(view(1, "a", status(1)), view(2, "b", status(2)), view(3, "c", null)))
    assertTrue(r.findings.map { it.en() }.single(), r.findings.map { it.en() }.single().startsWith("c does not answer; 0 more failures"))
  }

  @Test
  fun losingQuorumSaysWritesStop() {
    val r = read(listOf(view(1, "a", status(1)), view(2, "b", null), view(3, "c", null)))
    assertTrue(r.findings.map { it.en() }.first().contains("below quorum"))
  }

  @Test
  fun flagsAlarmsLagAndFreePages() {
    val r = read(listOf(view(1, "a", status(1, applied = 10, index = 5000, size = 1000 * MIB, inUse = 200 * MIB), listOf("NOSPACE"))))
    assertEquals(4, r.findings.map { it.en() }.size)
    assertTrue(r.findings.map { it.en() }[0].contains("a raises NOSPACE"))
    assertTrue(r.findings.map { it.en() }[1].contains("defragment each member, then disarm"))
    assertTrue(r.findings.map { it.en() }[2].contains("4990 entries behind"))
    assertTrue(r.findings.map { it.en() }[3].contains("80% of the database is free pages"))
  }

  @Test
  fun aFreshSmallDatabaseMostlyFreeIsNotCalledFragmented() {
    val r = read(listOf(view(1, "a", status(1, size = 11 * MIB, inUse = 4 * MIB))))
    assertEquals(emptyList<String>(), r.findings.map { it.en() })
  }

  @Test
  fun defragmentIsSuggestedFromAHundredMibFreeAndHalfTheDatabase() {
    assertTrue(Etcd.fragmented(status(1, size = 180 * MIB, inUse = 80 * MIB)))
    assertFalse(Etcd.fragmented(status(1, size = 180 * MIB, inUse = 80 * MIB + 1)))
    // Much free space, but less than half the database: no defragment either.
    assertFalse(Etcd.fragmented(status(1, size = 1000 * MIB, inUse = 600 * MIB)))
  }

  @Test
  fun anAlarmGoesToTheMemberThatRaisedIt() {
    val views = listOf(view(1, "a", status(1)), view(2, "b", status(2)), view(3, "c", null))
    // Each member that answers tells the whole list; 9 is a member that was removed.
    val told = listOf(EtcdAlarm(3, "NOSPACE"), EtcdAlarm(9, "NOSPACE"))
    val read = Etcd.members(views, told + told, listed = true)
    assertEquals(listOf(emptyList(), emptyList(), listOf("NOSPACE")), read.views.map { it.alarms })
    assertEquals(listOf("NOSPACE"), read.strays)
    val said = Etcd.read(read).findings.map { it.en() }
    assertEquals(listOf("c raises NOSPACE", "A member not listed here raises NOSPACE"), said.filter { "raises" in it }.map { it.substringBefore(": writes") })
  }

  @Test
  fun aDefragmentIsOfferedWhereItGivesSpaceBackOrEtcdIsOverItsQuota() {
    val full = view(1, "a", status(1, size = 1000 * MIB, inUse = 200 * MIB))
    val small = view(2, "b", status(2))
    val away = view(3, "c", null)
    val calm = read(listOf(full, small, away))
    assertEquals(listOf(true, false, false), calm.members.map { Etcd.defragments(calm, it) })
    val over = read(listOf(full.copy(alarms = listOf("NOSPACE")), small, away))
    assertEquals(listOf(true, true, false), over.members.map { Etcd.defragments(over, it) })
  }

  @Test
  fun aDefragmentIsAskedForWithWhatHoldsEtcdMeanwhile() {
    val a = view(1, "a", status(1))
    val b = view(2, "b", status(2))
    fun before(views: List<EtcdMemberView>, v: EtcdMemberView) = Etcd.beforeDefragment(read(views), v)?.en()
    val three = listOf(a, b, view(3, "c", status(3)))
    assertEquals(null, before(three, b))
    assertTrue(before(three, a).orEmpty().startsWith("It is the leader"))
    assertTrue(before(listOf(a, b, view(3, "c", null)), b).orEmpty().startsWith("c does not answer"))
    assertTrue(before(listOf(a), a).orEmpty().startsWith("It is the only voting member"))
  }

  @Test
  fun onlyTheAlarmOfAFullDatabaseIsClearedHereAndOnceThereIsRoom() {
    val full = status(1, size = 1000 * MIB, inUse = 200 * MIB)
    fun raising(vararg alarms: String, s: EtcdMemberStatus = status(1)) = read(listOf(view(1, "a", s, alarms.toList()), view(2, "b", status(2))))
    assertFalse(Etcd.disarms(raising()))
    assertTrue(Etcd.disarms(raising("NOSPACE")))
    assertFalse(Etcd.disarms(raising("NOSPACE", "CORRUPT")))
    assertEquals(null, Etcd.beforeDisarm(raising("NOSPACE")))
    assertEquals("Defragment first: a.", Etcd.beforeDisarm(raising("NOSPACE", s = full))?.en())
  }

  private companion object {
    const val MIB = 1024L * 1024
  }
}
