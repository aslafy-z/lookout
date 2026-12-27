package casa.nerds.lookout.demo

import com.google.protobuf.ByteString
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine

/**
 * The demo cluster on the day its Kubernetes API is down: what [DemoApi] and [DemoTalos] answer
 * once the app is started with the `demo_down` extra, for the film of the journey "Kubernetes
 * is down, Talos still answers". None of it was captured from a broken cluster: it is written
 * over the demo's data, in the shapes a Docker Talos cluster gave when it was broken that way.
 *
 * Until its one change is played, etcd has no quorum, so the API server answers nothing: every
 * call to it fails as a server that is not there. The machines still answer the Talos API, but
 * [AWAY], which is restarting, and none is busy. On [BROKEN] the etcd service has failed, and its log ends on why;
 * the member of the endpoint's machine runs alone, without a leader, and etcd cannot list its
 * members.
 *
 * The change is a restart of etcd on [BROKEN], and the day plays it: the call is answered as
 * the machine answers one, and from then on the cluster is whole, on the quiet day of
 * [DemoQuiet], [AWAY] back with it. No other change is taken.
 */
class DemoDown {

  /** Whether the restart was played: the cluster answers again. */
  @Volatile
  var restored: Boolean = false
    private set

  /** Whether the call is the one change of the day, not yet played. */
  fun plays(method: String, address: String, request: ByteArray): Boolean =
    !restored && method == RESTART && address == BROKEN && runCatching { Machine.ServiceRestartRequest.parseFrom(request).id }.getOrNull() == SERVICE

  /** Plays the restart, and gives what the machine answers to one. */
  fun played(): ByteArray {
    restored = true
    return Machine.ServiceRestartResponse.newBuilder().addMessages(Machine.ServiceRestart.getDefaultInstance()).build().toByteArray()
  }

  /**
   * What the machine at [address] answers to [method] while the cluster is down, from what it
   * answered at the capture ([captured], its messages); null where the capture's answer stands.
   */
  fun answer(method: String, address: String, request: ByteArray, captured: () -> List<ByteArray>): DemoTalos.Answer? {
    // The whole day is a quiet one but for etcd: the machine the demo keeps busy is at rest.
    if (method == "machine.MachineService/LoadAvg" && address == BUSY) return DemoTalos.Answer(captured().map(::rested))
    if (restored) return null
    if (address == AWAY) return DemoTalos.Answer(emptyList(), UNAVAILABLE, "connection error: desc = \"transport: Error while dialing: dial tcp $AWAY:50000: connect: connection refused\"")
    return when (method) {
      "machine.MachineService/EtcdMemberList" -> DemoTalos.Answer(emptyList(), UNKNOWN, NO_LEADER)
      "machine.MachineService/EtcdStatus", "machine.MachineService/EtcdAlarmList" ->
        when {
          address == BROKEN -> DemoTalos.Answer(emptyList(), UNKNOWN, "dial tcp 127.0.0.1:2379: connect: connection refused")
          method.endsWith("EtcdStatus") -> DemoTalos.Answer(captured().map(::leaderless))
          else -> null
        }
      "machine.MachineService/ServiceList" -> if (address == BROKEN) DemoTalos.Answer(captured().map(::failed)) else null
      "machine.MachineService/Logs" ->
        if (address == BROKEN && runCatching { Machine.LogsRequest.parseFrom(request).id }.getOrNull() == SERVICE) {
          DemoTalos.Answer(captured() + Common.Data.newBuilder().setBytes(ByteString.copyFromUtf8(LAST_LINES)).build().toByteArray(), stays = runCatching { Machine.LogsRequest.parseFrom(request).follow }.getOrDefault(false))
        } else null
      else -> null
    }
  }

  /** The member's status with no leader to follow, as etcd tells it without a quorum. */
  private fun leaderless(message: ByteArray): ByteArray {
    val response = Machine.EtcdStatusResponse.parseFrom(message).toBuilder()
    for (i in 0 until response.messagesCount) {
      val status = response.getMessages(i).memberStatus.toBuilder().setLeader(0).clearErrors().addErrors(NO_LEADER)
      response.setMessages(i, response.getMessages(i).toBuilder().setMemberStatus(status))
    }
    return response.build().toByteArray()
  }

  /** The load of a machine with little to do. */
  private fun rested(message: ByteArray): ByteArray {
    val response = Machine.LoadAvgResponse.parseFrom(message).toBuilder()
    for (i in 0 until response.messagesCount) response.setMessages(i, response.getMessages(i).toBuilder().setLoad1(REST).setLoad5(REST + 0.2).setLoad15(REST + 0.3))
    return response.build().toByteArray()
  }

  /** The services of the machine with etcd failed. */
  private fun failed(message: ByteArray): ByteArray {
    val response = Machine.ServiceListResponse.parseFrom(message).toBuilder()
    for (i in 0 until response.messagesCount) {
      val list = response.getMessages(i).toBuilder()
      for (j in 0 until list.servicesCount) {
        val service = list.getServices(j)
        if (service.id != SERVICE) continue
        val event = Machine.ServiceEvent.newBuilder().setState("Failed").setMsg(FAILURE)
        list.setServices(j, service.toBuilder().setState("Failed").setEvents(service.events.toBuilder().addEvents(event)).setHealth(service.health.toBuilder().setUnknown(false).setHealthy(false).setLastMessage(FAILURE)))
      }
      response.setMessages(i, list)
    }
    return response.build().toByteArray()
  }

  companion object {
    /** The control plane whose etcd failed. */
    const val BROKEN = "10.7.0.13"

    /** The control plane that is restarting and does not answer. */
    const val AWAY = "10.7.0.12"

    /** The worker whose load the demo shows as too high, to have one such machine to look at. */
    const val BUSY = "10.7.0.21"
    private const val REST = 0.9

    const val SERVICE = "etcd"
    const val RESTART = "machine.MachineService/ServiceRestart"
    const val NO_LEADER = "etcdserver: no leader"
    private const val FAILURE = "Failed to run: task \"etcd\" failed: exit code 2"
    private const val UNKNOWN = 2
    private const val UNAVAILABLE = 14

    /** How the log of etcd ends on the machine where it failed: a disk too slow to sync to, then the write that was given up. */
    private const val LAST_LINES =
      """{"level":"warn","ts":"2026-12-07T16:42:58.104512Z","caller":"wal/wal.go:805","msg":"slow fdatasync","took":"4.618203417s","expected-duration":"1s"}
{"level":"warn","ts":"2026-12-07T16:43:07.730981Z","caller":"etcdserver/raft.go:416","msg":"leader failed to send out heartbeat on time; took too long, leader is overloaded likely from slow disk","to":"2ec5934a2f872eb8","heartbeat-interval":"100ms","expected-duration":"200ms","exceeded-duration":"9.412s"}
{"level":"fatal","ts":"2026-12-07T16:43:11.902644Z","caller":"etcdserver/raft.go:265","msg":"failed to save Raft hard state and entries","error":"input/output error"}
"""
  }
}
