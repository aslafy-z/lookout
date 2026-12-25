package casa.nerds.lookout.talos

import cosi.resource.ResourceOuterClass
import cosi.resource.StateOuterClass
import dev.talos.api.machine.Machine
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** etcd's members as the screen reads them, against a channel that plays a cluster with or without a leader. */
class EtcdViewsTest {
  private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())

  /** Whether etcd's member list answers: it does only with a leader. */
  private var leader = true

  /** The machine that answers no call at all, if one is away. */
  private var away: String? = null

  private val machines = listOf("cp-1" to "10.9.0.11", "cp-2" to "10.9.0.12", "cp-3" to "10.9.0.13")

  private fun member(name: String, address: String, type: String) =
    ResourceOuterClass.Resource.newBuilder()
      .setMetadata(ResourceOuterClass.Metadata.newBuilder().setNamespace("cluster").setType("Members.cluster.talos.dev").setId(name))
      .setSpec(ResourceOuterClass.Spec.newBuilder().setYamlSpec("nodeId: $name\naddresses:\n    - $address\nhostname: $name\nmachineType: $type\noperatingSystem: Talos (v1.14.6)\n"))
      .build()

  private val channel = Interceptor { chain ->
    val request = chain.request()
    val method = request.url.encodedPath.removePrefix("/").substringAfter('/')
    val node = request.header("node")
    seen += listOfNotNull(method, node).joinToString(" ")
    fun ok(vararg messages: ByteArray): Response {
      val body = Buffer()
      messages.forEach { body.write(Grpc.frame(it)) }
      return Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK").header("grpc-status", "0").body(body.asResponseBody(Grpc.GRPC, body.size)).build()
    }
    fun failed(message: String) =
      Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK").header("grpc-status", "2").header("grpc-message", message.replace(" ", "%20")).body(Buffer().asResponseBody(Grpc.GRPC, 0)).build()
    if (node != null && node == away) return@Interceptor failed("connection refused")
    when (method) {
      "EtcdMemberList" ->
        if (!leader) failed("etcdserver: no leader")
        else
          ok(
            Machine.EtcdMemberListResponse.newBuilder()
              .addMessages(Machine.EtcdMembers.newBuilder().addAllMembers(machines.mapIndexed { i, (name, address) -> Machine.EtcdMember.newBuilder().setId(i + 1L).setHostname(name).addClientUrls("https://$address:2379").build() }))
              .build()
              .toByteArray()
          )
      "List" ->
        ok(*(machines.map { (name, address) -> member(name, address, "controlplane") } + member("worker-1", "10.9.0.21", "worker")).map { StateOuterClass.ListResponse.newBuilder().setResource(it).build().toByteArray() }.toTypedArray())
      // cp-2 is away; the others answer for their own member, without a leader when there is none.
      "EtcdStatus" ->
        if (node == "10.9.0.12") failed("connection refused")
        else {
          val id = machines.indexOfFirst { it.second == node } + 1L
          val status = Machine.EtcdMemberStatus.newBuilder().setMemberId(id).setLeader(if (leader) 1 else 0).setRaftTerm(2)
          if (!leader) status.addErrors("etcdserver: no leader")
          ok(Machine.EtcdStatusResponse.newBuilder().addMessages(Machine.EtcdStatus.newBuilder().setMemberStatus(status)).build().toByteArray())
        }
      // The list of the whole cluster, whichever member is asked.
      "EtcdAlarmList" -> {
        val alarm = Machine.EtcdMemberAlarm.newBuilder().setMemberId(3).setAlarm(Machine.EtcdMemberAlarm.AlarmType.NOSPACE)
        ok(Machine.EtcdAlarmListResponse.newBuilder().addMessages(Machine.EtcdAlarm.newBuilder().addMemberAlarms(alarm)).build().toByteArray())
      }
      else -> error("unexpected call $method")
    }
  }

  private val client = TalosClient(Grpc("https://talos.invalid:50000", OkHttpClient.Builder().addInterceptor(channel).build()))

  @Test
  fun withALeaderTheMemberListNamesTheMembers() = runBlocking {
    val read = client.etcdViews(null)
    assertTrue(read.listed)
    assertEquals(listOf("cp-1", "cp-2", "cp-3"), read.views.map { it.member.hostname })
    assertNull(read.views[1].status)
    assertEquals(listOf(emptyList(), emptyList(), listOf("NOSPACE")), read.views.map { it.alarms })
    assertEquals(1L, Etcd.read(read).members[0].status?.leader)
    // Now's tile counts every member the list names, one away included.
    assertEquals(EtcdTile(3, noLeader = false), Etcd.tile(read))
  }

  @Test
  fun withoutALeaderEachControlPlaneTellsOfItsOwnMember() = runBlocking {
    leader = false
    val read = client.etcdViews(null)
    assertFalse(read.listed)
    // The workers run no etcd: only the control planes the cluster discovered are asked.
    assertEquals(listOf("cp-1" to "10.9.0.11", "cp-2" to "10.9.0.12", "cp-3" to "10.9.0.13"), read.views.map { it.member.hostname to it.member.address })
    assertEquals(listOf(1L, 0L, 3L), read.views.map { it.member.id })
    assertEquals(listOf(true, false, true), read.views.map { it.status != null })
    assertTrue(seen.none { it.startsWith("EtcdStatus 10.9.0.21") })
    val reading = Etcd.read(read)
    assertFalse(reading.listed)
    assertNull(reading.leader)
    assertEquals(2, reading.quorum)
    // Now's tile counts the members that answer, and says there is no leader.
    assertEquals(EtcdTile(2, noLeader = true), Etcd.tile(read))
  }

  @Test
  fun theAlarmsAreToldWhenTheMachineAskedIsAway() = runBlocking {
    away = "10.9.0.12"
    val read = client.etcdViews("10.9.0.12")
    assertFalse(read.listed)
    assertEquals(setOf("NOSPACE"), read.alarms)
    away = null
    assertEquals(setOf("NOSPACE"), client.etcdViews("10.9.0.11").alarms)
  }

  @Test
  fun aListAskedOfAMachineThatIsAwayStillFindsTheLeader() {
    // The list was not had, yet the members that answer follow one leader: etcd has one.
    val views = listOf(1L to 1L, 3L to 1L).map { (id, leader) -> EtcdMemberView(TalosEtcdMember("cp-$id", id, false, "10.9.0.1$id"), EtcdMemberStatus(id, 0, 0, leader, 0, 2, 0, emptyList(), false, ""), emptyList(), null) }
    assertEquals(EtcdTile(2, noLeader = false), Etcd.tile(EtcdMembers(views, listed = false)))
  }
}
