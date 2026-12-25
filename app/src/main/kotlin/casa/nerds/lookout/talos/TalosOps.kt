package casa.nerds.lookout.talos

import casa.nerds.lookout.text.plus
import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.Txt
import dev.talos.api.machine.Machine
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * A change Lookout asks of a Talos machine, reached through [node] (null for the endpoint
 * itself): the call, its request, and the request's fields as a person reads them.
 */
sealed interface TalosOp {
  val node: String?
  val method: String

  /** Whether the machine answers only once the work is done, minutes later for some. */
  val patient: Boolean
    get() = false

  fun message(): ByteArray

  /** The fields of the request as they are sent, one per line; empty when the request has none. */
  fun fields(): List<String>

  /** `talosctl service <id> restart`. */
  data class ServiceRestart(override val node: String?, val service: String) : TalosOp {
    override val method get() = "machine.MachineService/ServiceRestart"

    override fun message(): ByteArray = Machine.ServiceRestartRequest.newBuilder().setId(service).build().toByteArray()

    override fun fields() = listOf("id: $service")
  }

  /** `talosctl reboot` in its default mode: the machine stops its services in order, then restarts. */
  data class Reboot(override val node: String?) : TalosOp {
    override val method get() = "machine.MachineService/Reboot"

    override fun message(): ByteArray = Machine.RebootRequest.newBuilder().setMode(Machine.RebootRequest.Mode.DEFAULT).build().toByteArray()

    override fun fields() = listOf("mode: ${Machine.RebootRequest.Mode.DEFAULT.name}")
  }

  /** `talosctl etcd forfeit-leadership`: the etcd member of the machine hands the leadership to another one. */
  data class ForfeitLeadership(override val node: String?) : TalosOp {
    override val method get() = "machine.MachineService/EtcdForfeitLeadership"

    override fun message(): ByteArray = Machine.EtcdForfeitLeadershipRequest.getDefaultInstance().toByteArray()

    override fun fields() = emptyList<String>()
  }

  /** `talosctl etcd defrag`: the etcd member of the machine writes its database again without its free pages, and answers nothing meanwhile. */
  data class EtcdDefragment(override val node: String?) : TalosOp {
    override val method get() = "machine.MachineService/EtcdDefragment"

    override val patient get() = true

    override fun message() = ByteArray(0)

    override fun fields() = emptyList<String>()
  }

  /** `talosctl etcd alarm disarm`: clears every alarm of etcd, whichever member raised it. */
  data class EtcdAlarmDisarm(override val node: String?) : TalosOp {
    override val method get() = "machine.MachineService/EtcdAlarmDisarm"

    override fun message() = ByteArray(0)

    override fun fields() = emptyList<String>()
  }
}

/** The words around a [TalosOp]: what is shown before it is sent, what the machine answered, why it failed. */
object TalosOps {
  private const val GRPC_PERMISSION_DENIED = 7
  private const val BRIEF = 240

  /** No status at all, a call cancelled, a deadline passed, a server that went away: none is the machine's answer to the call. */
  private val UNANSWERED = setOf(-1, 1, 4, 14)

  /** The call [op] makes, field by field as it is sent, for a person to read before confirming. */
  fun shown(op: TalosOp): Txt =
    (listOfNotNull(op.node?.let { "node: $it" }, op.method).map(::raw) + op.fields().map { raw("  $it") }.ifEmpty { listOf(raw("  ") + txt(R.string.talos_op_no_field)) }).joined("\n")

  /**
   * What the machine answered to [op], in a few words. A failure comes back as a gRPC status:
   * Lookout names one machine per call, which apid proxies one to one.
   */
  fun answer(op: TalosOp, response: ByteArray): Txt =
    when (op) {
      is TalosOp.ServiceRestart ->
        Machine.ServiceRestartResponse.parseFrom(response).messagesList.firstOrNull()?.resp?.takeIf { it.isNotBlank() }?.let(::raw) ?: txt(R.string.talos_op_restarts, op.service)
      is TalosOp.Reboot -> txt(R.string.talos_op_reboot_accepted)
      is TalosOp.ForfeitLeadership ->
        Machine.EtcdForfeitLeadershipResponse.parseFrom(response).messagesList.firstOrNull()?.member?.takeIf { it.isNotBlank() }?.let { txt(R.string.talos_op_leadership_handed, it) } ?: txt(R.string.talos_op_not_leader)
      is TalosOp.EtcdDefragment -> txt(R.string.talos_op_defragmented)
      is TalosOp.EtcdAlarmDisarm -> {
        val cleared = Machine.EtcdAlarmDisarmResponse.parseFrom(response).messagesList.flatMap { it.memberAlarmsList }.map { it.alarm.name }.distinct()
        if (cleared.isEmpty()) txt(R.string.talos_op_no_alarm) else txt(R.string.talos_op_disarmed, cleared.joinToString())
      }
    }

  /** Why [op] failed: a refusal names the roles that may ask for it, anything else is the machine's own words. */
  fun failure(e: Throwable): Txt {
    val grpc = e as? GrpcException ?: return e.txt()
    val said = grpc.message.orEmpty().substringAfterLast("desc = ").trim('"', ' ')
    return when (grpc.code) {
      GRPC_PERMISSION_DENIED -> txt(R.string.talos_op_role)
      else -> txt(R.string.talos_machine_answered, brief(said.ifEmpty { "status ${grpc.code}" }))
    }
  }

  /** Whether [e] ended [op] before the machine answered, which may be at work all the same: only for what it answers once done. */
  fun unanswered(op: TalosOp, e: Throwable): Boolean =
    op.patient &&
      when (e) {
        is GrpcException -> e.code in UNANSWERED
        is ConnectException, is NoRouteToHostException, is UnknownHostException, is SSLHandshakeException -> false
        else -> e is IOException
      }

  private fun brief(said: String): String = if (said.length <= BRIEF) said else said.take(BRIEF / 3) + " … " + said.takeLast(BRIEF * 2 / 3)
}
