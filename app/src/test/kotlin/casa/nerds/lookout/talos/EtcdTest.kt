package casa.nerds.lookout.talos

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtcdTest {

  private fun status(id: Long, leader: Long = 1, term: Long = 4, index: Long = 900, applied: Long = 900, size: Long = 100, inUse: Long = 90, errors: List<String> = emptyList()) =
    EtcdMemberStatus(id, size, inUse, leader, index, term, applied, errors, false, "3.6.0")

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
  fun aDefragmentSaysWhatHoldsEtcdMeanwhile() {
    val a = view(1, "a", status(1))
    val b = view(2, "b", status(2))
    val away = view(3, "c", null)
    fun does(views: List<EtcdMemberView>, v: EtcdMemberView?) = Etcd.defragmenting(read(views), v).let { it::class.simpleName to it.reason.en() }
    val three = listOf(a, b, view(3, "c", status(3)))
    assertEquals("Safe" to "The other members answer meanwhile.", does(three, b))
    assertEquals("NoMargin" to "It is the leader: hand off the leadership first, or writes may wait until it is done.", does(three, a))
    assertEquals("Refused" to "1 of 3 members would be left to answer meanwhile. Bring back c (does not answer) first.", does(listOf(a, b, away), b))
    assertEquals("NoMargin" to "3 of 5 members would be left to answer meanwhile. Bring back c (does not answer) first.", does(listOf(a, b, away, view(4, "d", status(4)), view(5, "e", status(5))), b))
    // Two members that both answer: nothing to bring back, so it is said and not refused.
    assertEquals("NoMargin" to "One other member is left to answer until it is done.", does(listOf(a, b), b))
    assertEquals("NoMargin", does(listOf(a), a).first)
    assertEquals("Refused", does(three, null).first)
  }

  @Test
  fun overItsQuotaADefragmentIsNotRefused() {
    val said = listOf("memberID:1 alarm:NOSPACE ")
    val a = view(1, "a", status(1, errors = said), listOf("NOSPACE"))
    val b = view(2, "b", status(2, errors = said))
    val verdict = Etcd.defragmenting(read(listOf(a, b, view(3, "c", null))), b)
    assertTrue(verdict.reason.en(), verdict is QuorumVerdict.NoMargin)
  }

  @Test
  fun theAlarmEachMemberRepeatsIsSaidOnce() {
    val said = listOf("memberID:1 alarm:NOSPACE ")
    val views = listOf(view(1, "a", status(1, errors = said), listOf("NOSPACE")), view(2, "b", status(2, errors = said + "etcdserver: corrupt")))
    assertEquals(listOf("b: etcdserver: corrupt"), read(views).findings.map { it.en() }.filter { "alarm:" in it || "corrupt" in it })
  }

  @Test
  fun theAlarmsAreKnownWithoutTheirList() {
    // An id past what a signed number holds, as the list of members gives it.
    val id = "10276657743932975437"
    val said = listOf("memberID:$id alarm:CORRUPT ", "memberID:2  alarm:NOSPACE")
    val views = listOf(view(id.toULong().toLong(), "a", status(1, errors = said)), view(2, "b", status(2, errors = said)))
    val read = Etcd.read(Etcd.members(views, emptyList(), listed = true))
    assertEquals(listOf(listOf("CORRUPT"), listOf("NOSPACE")), read.members.map { it.alarms })
    assertEquals(setOf("CORRUPT", "NOSPACE"), read.alarms)
    assertFalse(Etcd.disarms(read))
    val verdict = Etcd.disarming(read)
    assertTrue(verdict.reason.en(), verdict is QuorumVerdict.Refused && "CORRUPT" in verdict.reason.en())
  }

  @Test
  fun onlyTheAlarmOfAFullDatabaseIsClearedHereAndOnceThereIsRoom() {
    // Less than half of it is free, and it is still what keeps etcd over its quota.
    val full = status(1, size = 2000 * MIB, inUse = 1400 * MIB)
    fun raising(vararg alarms: String, s: EtcdMemberStatus = status(1)) = read(listOf(view(1, "a", s, alarms.toList()), view(2, "b", status(2))))
    assertFalse(Etcd.disarms(raising()))
    assertTrue(Etcd.disarms(raising("NOSPACE")))
    assertFalse(Etcd.disarms(raising("NOSPACE", "CORRUPT")))
    assertTrue(Etcd.disarming(raising("NOSPACE")) is QuorumVerdict.Safe)
    assertTrue("cleared since the sheet opened", Etcd.disarming(raising()) is QuorumVerdict.Refused)
    assertEquals("Defragment first: a.", Etcd.disarming(raising("NOSPACE", s = full)).reason.en())
    val silent = Etcd.disarming(read(listOf(view(1, "a", status(1), listOf("NOSPACE")), view(2, "b", null))))
    assertTrue(silent.reason.en(), silent is QuorumVerdict.NoMargin && silent.reason.en().startsWith("No answer from b"))
    val corrupt = Etcd.disarming(raising("NOSPACE", "CORRUPT"))
    assertTrue(corrupt.reason.en(), corrupt is QuorumVerdict.Refused && "CORRUPT" in corrupt.reason.en())
  }

  private companion object {
    const val MIB = 1024L * 1024
  }
}
