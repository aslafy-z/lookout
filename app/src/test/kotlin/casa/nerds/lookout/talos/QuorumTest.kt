package casa.nerds.lookout.talos

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuorumTest {

  private fun status(id: Long, leader: Long = 1, errors: List<String> = emptyList()) = EtcdMemberStatus(id, 100, 90, leader, 900, 4, 900, errors, false, "3.6.0")

  private fun up(id: Long, name: String, learner: Boolean = false) = EtcdMemberView(TalosEtcdMember(name, id, learner, "10.0.0.$id"), status(id), emptyList(), null)

  private fun down(id: Long, name: String) = EtcdMemberView(TalosEtcdMember(name, id, false, "10.0.0.$id"), null, emptyList(), raw("unreachable"))

  @Test
  fun oneOfThreeHealthyLeavesQuorumWithoutMargin() {
    val members = listOf(up(1, "a"), up(2, "b"), up(3, "c"))
    val v = Quorum.verdict(members, members[0])
    assertTrue(v.reason.en(), v is QuorumVerdict.NoMargin)
    assertTrue(v.reason.en(), v.reason.en().contains("2 of 3"))
  }

  @Test
  fun oneOfFiveHealthyIsSafeAndSaysWhatIsLeft() {
    val members = (1L..5L).map { up(it, "m$it") }
    val v = Quorum.verdict(members, members[2])
    assertTrue(v.reason.en(), v is QuorumVerdict.Safe)
    assertTrue(v.reason.en(), v.reason.en().contains("4 of 5") && v.reason.en().contains("1 more"))
  }

  @Test
  fun oneOfTwoHealthyOfThreeIsRefusedAndNamesTheMemberToBringBack() {
    val members = listOf(up(1, "a"), up(2, "b"), down(3, "c"))
    val v = Quorum.verdict(members, members[0])
    assertTrue(v.reason.en(), v is QuorumVerdict.Refused)
    assertTrue(v.reason.en(), v.reason.en().contains("1 of 3") && v.reason.en().contains("c (does not answer)"))
  }

  @Test
  fun aTwoMemberClusterCannotLoseOne() {
    val members = listOf(up(1, "a"), up(2, "b"))
    val v = Quorum.verdict(members, members[1])
    assertTrue(v.reason.en(), v is QuorumVerdict.Refused)
    assertTrue(v.reason.en(), v.reason.en().contains("cannot lose one"))
  }

  @Test
  fun theOnlyMemberTakesTheWholeClusterDown() {
    val members = listOf(up(1, "solo"))
    assertTrue(Quorum.verdict(members, members[0]) is QuorumVerdict.WholeCluster)
  }

  @Test
  fun aMemberAlreadyDownTakesNothingAway() {
    val members = listOf(up(1, "a"), up(2, "b"), down(3, "c"))
    val v = Quorum.verdict(members, members[2])
    assertTrue(v.reason.en(), v is QuorumVerdict.Safe)
    assertTrue(v.reason.en(), v.reason.en().contains("does not answer"))
  }

  @Test
  fun aMemberWithoutALeaderOrWithErrorsIsNotCountedHealthy() {
    val lost = EtcdMemberView(TalosEtcdMember("b", 2, false), status(2, leader = 0), emptyList(), null)
    val erring = EtcdMemberView(TalosEtcdMember("c", 3, false), status(3, errors = listOf("etcdserver: corrupt")), emptyList(), null)
    val a = up(1, "a")
    assertTrue(Quorum.verdict(listOf(a, lost, up(3, "c")), a) is QuorumVerdict.Refused)
    val v = Quorum.verdict(listOf(a, up(2, "b"), erring), a)
    assertTrue(v.reason.en(), v is QuorumVerdict.Refused && v.reason.en().contains("etcdserver: corrupt"))
  }

  @Test
  fun aMemberUnderAnAlarmStillVotes() {
    fun over(id: Long, name: String) = EtcdMemberView(TalosEtcdMember(name, id, false), status(id, errors = listOf("memberID:1 alarm:NOSPACE ")), emptyList(), null)
    val members = listOf(over(1, "a"), over(2, "b"), down(3, "c"))
    assertTrue(Quorum.verdict(members, members[0]) is QuorumVerdict.Refused)
    val solo = over(1, "solo")
    assertTrue(Quorum.verdict(listOf(solo), solo) is QuorumVerdict.WholeCluster)
  }

  @Test
  fun aMachineWithALearnerIsSafe() {
    val members = listOf(up(1, "a"), up(2, "b"), up(3, "c"), up(4, "new", learner = true))
    assertTrue(Quorum.verdict(members, members[3]) is QuorumVerdict.Safe)
  }

  @Test
  fun aMachineWhoseMemberIsNotFoundIsRefused() {
    val v = Quorum.verdict(listOf(up(1, "a"), up(2, "b"), up(3, "c")), null)
    assertTrue(v.reason.en(), v is QuorumVerdict.Refused)
  }

  @Test
  fun learnersDoNotCountTowardQuorum() {
    val members = listOf(up(1, "a"), up(2, "b"), up(3, "new", learner = true))
    assertTrue(Quorum.verdict(members, members[0]) is QuorumVerdict.Refused)
  }

  @Test
  fun noVoterAtAllIsRefused() {
    assertTrue(Quorum.verdict(emptyList(), null) is QuorumVerdict.Refused)
  }

  @Test
  fun theMemberOfAMachineIsFoundByItsOwnIdThenByAddressThenByName() {
    val members = listOf(up(1, "a"), up(2, "b"))
    assertEquals("a", Quorum.memberOf(members, "10.0.0.2", "b", id = 1)?.member?.hostname)
    assertEquals("b", Quorum.memberOf(members, "10.0.0.2", "a", id = 0)?.member?.hostname)
    assertEquals("b", Quorum.memberOf(members, "10.0.0.2", "a")?.member?.hostname)
    assertEquals("a", Quorum.memberOf(members, null, "a")?.member?.hostname)
    assertEquals("a", Quorum.memberOf(members, "192.168.1.9", "a")?.member?.hostname)
    assertNull(Quorum.memberOf(members, "192.168.1.9", "worker-1"))
  }
}
