package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.Etcd
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.MemberSpec
import casa.nerds.lookout.talos.Quorum
import casa.nerds.lookout.talos.QuorumVerdict
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosOp
import java.io.File
import java.net.ConnectException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The day the demo's Kubernetes API is down (`demo_down`): the machines answer, etcd has no quorum, and one restart brings it back. */
class DemoDownTest {

  private fun asset(name: String) = listOf("src/main/assets/demo/$name", "app/src/main/assets/demo/$name").map(::File).first { it.exists() }

  private val down = DemoDown()
  private val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(asset("cluster.json").inputStream().use(DemoData::read), down = { down }) })
  private val talos = TalosClient(DemoHttp.talos(OkHttpClient()) { asset("talos.json").inputStream().use { DemoTalos.read(it, down = { down }) } })

  @Test
  fun theApiServerAnswersNothingWhileTheMachinesDo() = runBlocking {
    assertTrue(runCatching { kube.listNodes() }.exceptionOrNull() is ConnectException)
    // The roster of Machines: every machine, from the endpoint's own list.
    val members = talos.list(CosiType.MEMBERS, null).map { it.spec(MemberSpec.serializer()).hostname }
    assertEquals(setOf("cp-1", "cp-2", "cp-3", "worker-1", "worker-2", "worker-3"), members.toSet())
    assertTrue(talos.node("10.7.0.11").unhealthyServices.isEmpty())
    assertTrue(talos.node("10.7.0.21").unhealthyServices.isEmpty())
    // No machine is busy that day: the one the demo keeps under load is at rest.
    assertTrue(talos.node(DemoDown.BUSY).load1!! < 2)
    // One control plane is restarting and silent, another has etcd failed.
    assertEquals(14, (runCatching { talos.node(DemoDown.AWAY) }.exceptionOrNull() as GrpcException).code)
    val broken = talos.node(DemoDown.BROKEN)
    assertEquals(listOf("etcd"), broken.unhealthyServices)
    assertEquals("etcd: Failed to run: task \"etcd\" failed: exit code 2", broken.cause)
    assertEquals("Failed", broken.services.first { it.id == "etcd" }.state)
    // Its log ends on why.
    assertTrue(withTimeout(5_000) { talos.followServiceLogs(DemoDown.BROKEN, "etcd").first { it.contains("\"level\":\"fatal\"") } }.contains("failed to save Raft hard state"))
  }

  @Test
  fun etcdHasNoLeaderAndARestartOfTheFailedMemberIsAllowed() = runBlocking {
    val read = talos.etcdViews(null)
    assertFalse(read.listed)
    // The endpoint's member answers alone, without a leader.
    assertEquals(listOf("cp-1"), read.views.filter { it.status != null }.map { it.member.hostname })
    assertEquals(Etcd.tile(read).let { it.members to it.noLeader }, 1 to true)
    val target = Quorum.memberOf(read.views, DemoDown.BROKEN, "cp-3")
    assertTrue(Quorum.verdict(read.views, target) is QuorumVerdict.Safe)
  }

  @Test
  fun theRestartIsPlayedOnceAndTheClusterIsWholeAgain() = runBlocking {
    // No other change is taken, on that day either.
    for (op in listOf(TalosOp.Reboot(DemoDown.BROKEN), TalosOp.ServiceRestart(DemoDown.BROKEN, "kubelet"), TalosOp.ServiceRestart("10.7.0.11", "etcd"))) {
      assertEquals(7, (runCatching { talos.send(op) }.exceptionOrNull() as GrpcException).code)
    }
    assertFalse(down.restored)
    talos.send(TalosOp.ServiceRestart(DemoDown.BROKEN, "etcd"))
    assertTrue(down.restored)
    assertEquals(7, (runCatching { talos.send(TalosOp.ServiceRestart(DemoDown.BROKEN, "etcd")) }.exceptionOrNull() as GrpcException).code)
    // etcd lists its three members again, every machine answers, and the API server is back on a quiet day.
    val read = talos.etcdViews(null)
    assertTrue(read.listed)
    assertEquals(3, read.views.count { it.status != null })
    assertNull(Etcd.read(read).findings.firstOrNull())
    assertTrue(talos.node(DemoDown.BROKEN).unhealthyServices.isEmpty())
    assertTrue(talos.node(DemoDown.AWAY).unhealthyServices.isEmpty())
    assertEquals(6, kube.listNodes().items.size)
    assertTrue(kube.podSummaries().none { it.state == PodState.FAIL || it.state == PodState.PENDING })
  }
}
