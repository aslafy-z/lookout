package casa.nerds.lookout.talos

import casa.nerds.lookout.text.plus
import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import casa.nerds.lookout.kube.Tty
import com.google.protobuf.ByteString
import dev.talos.api.common.Common
import dev.talos.api.machine.Debug
import dev.talos.api.machine.Image
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable

/**
 * What a debug container may reach on its machine, as the Talos API names it. [image] and
 * [args] are what a sheet starts on: the privileged profile takes any image with a shell, the
 * host one finds its tools under the image's `/nix` only, and runs the bash of the image's Nix
 * profile when it is given no argument.
 */
enum class DebugProfile(val wire: Debug.DebugContainerRunRequestSpec.Profile, val image: String, val args: List<String>) {
  PRIVILEGED(Debug.DebugContainerRunRequestSpec.Profile.PROFILE_PRIVILEGED, "busybox:stable", listOf("sh")),
  HOST_NS(Debug.DebugContainerRunRequestSpec.Profile.PROFILE_HOST_NS, "docker.io/nixos/nix:latest", emptyList()),
}

/** A debug container to run on the machine reached through [node] (null for the endpoint itself): `talosctl debug`. */
@Serializable data class TalosDebugRun(val node: String?, val image: String, val profile: DebugProfile, val args: List<String>)

/** One layer of an image being pulled: [offset] of [total] bytes, both 0 when the machine did not say. */
data class PullLayer(val status: Image.ImageServicePullLayerProgress.Status, val offset: Long, val total: Long)

/** How far the pull of an image is. [name] is the image as the machine stored it, known once the pull is over. */
data class PullState(val layers: Map<String, PullLayer> = emptyMap(), val name: String? = null) {

  /** This state after [response]. */
  fun fold(response: Image.ImageServicePullResponse): PullState =
    when (response.responseCase) {
      Image.ImageServicePullResponse.ResponseCase.NAME -> copy(name = response.name)
      Image.ImageServicePullResponse.ResponseCase.PULL_PROGRESS -> {
        val p = response.pullProgress.progress
        copy(layers = layers + (response.pullProgress.layerId to PullLayer(p.status, p.offset, p.total)))
      }
      else -> this
    }

  /** The layers that need nothing more: unpacked, or on the machine already. */
  val ready: Int
    get() = layers.values.count { it.status == Image.ImageServicePullLayerProgress.Status.EXTRACT_COMPLETE || it.status == Image.ImageServicePullLayerProgress.Status.ALREADY_EXISTS }

  /** Bytes downloaded so far, over the layers that told their size. */
  val bytes: Long
    get() = layers.values.sumOf { if (it.status == Image.ImageServicePullLayerProgress.Status.DOWNLOADING) it.offset.coerceAtMost(it.total) else it.total }

  val total: Long
    get() = layers.values.sumOf { it.total }
}

/** The requests of a Talos debug shell, and the words for what they are and how they fail. */
object TalosDebug {
  const val PULL = "machine.ImageService/Pull"
  const val RUN = "machine.DebugService/ContainerRun"

  /** Given to the container so full-screen programs know the terminal they draw on. */
  val ENV = mapOf("TERM" to "xterm-256color")

  private const val GRPC_NOT_FOUND = 5
  private const val GRPC_PERMISSION_DENIED = 7
  private const val GRPC_UNIMPLEMENTED = 12
  private const val BRIEF = 240

  /**
   * Talos's own containerd, the one `talosctl debug` uses unless told otherwise: it runs before
   * and without Kubernetes, and keeps its images in memory.
   */
  val containerd: Common.ContainerdInstance = Common.ContainerdInstance.newBuilder().setDriver(Common.ContainerDriver.CONTAINERD).setNamespace(Common.ContainerdNamespace.NS_SYSTEM).build()

  fun pull(image: String): Image.ImageServicePullRequest = Image.ImageServicePullRequest.newBuilder().setContainerd(containerd).setImageRef(image).build()

  /** The first message of a run: the container to create from [image], the name the machine stored the pulled image under. */
  fun spec(run: TalosDebugRun, image: String): Debug.DebugContainerRunRequest =
    Debug.DebugContainerRunRequest.newBuilder()
      .setSpec(Debug.DebugContainerRunRequestSpec.newBuilder().setContainerd(containerd).setImageName(image).addAllArgs(run.args).putAllEnv(ENV).setProfile(run.profile.wire).setTty(true))
      .build()

  fun stdin(bytes: ByteArray): Debug.DebugContainerRunRequest = Debug.DebugContainerRunRequest.newBuilder().setStdinData(ByteString.copyFrom(bytes)).build()

  fun resize(columns: Int, rows: Int): Debug.DebugContainerRunRequest =
    Debug.DebugContainerRunRequest.newBuilder().setTermResize(Debug.DebugContainerTerminalResize.newBuilder().setWidth(columns).setHeight(rows)).build()

  /** A typed image reference or argument list without the spaces around it. */
  fun args(typed: String): List<String> = typed.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

  /** The two calls [run] makes, field by field as they are sent, for a person to read before confirming. */
  fun shown(run: TalosDebugRun): Txt =
    listOfNotNull(
        run.node?.let { raw("node: $it") },
        raw(PULL),
        raw("  containerd: ${containerd.driver.name} / ${containerd.namespace.name}"),
        raw("  image_ref: ${run.image}"),
        raw(RUN),
        raw("  containerd: ${containerd.driver.name} / ${containerd.namespace.name}"),
        raw("  image_name: ") + txt(R.string.talos_debug_image_as_pulled),
        raw("  args: ${run.args.joinToString(", ", "[", "]") { "\"$it\"" }}"),
        raw("  env: ${ENV.entries.joinToString(", ") { "${it.key}=${it.value}" }}"),
        raw("  profile: ${run.profile.wire.name}"),
        raw("  tty: true"),
      )
      .joined("\n")

  /**
   * Why a pull or a run failed: a refusal names the role a debug shell needs, and anything else
   * is the machine's own words, which name the registry, the image or the runtime at fault.
   */
  fun failure(e: Throwable): Txt {
    val grpc = e as? GrpcException ?: return e.txt()
    val said = grpc.message.orEmpty().substringAfterLast("desc = ").trim('"', ' ')
    return when (grpc.code) {
      GRPC_PERMISSION_DENIED -> txt(R.string.talos_debug_role)
      GRPC_NOT_FOUND -> txt(R.string.talos_debug_image_not_found, brief(said))
      GRPC_UNIMPLEMENTED -> grpcFailure(grpc.code, grpc.message.orEmpty())
      else -> txt(R.string.talos_machine_answered, brief(said.ifEmpty { "status ${grpc.code}" }))
    }
  }

  /** [said] whole while it is short; else its start and its end, where a chain of errors names what was tried and what went wrong. */
  private fun brief(said: String): String = if (said.length <= BRIEF) said else said.take(BRIEF / 3) + " … " + said.takeLast(BRIEF * 2 / 3)
}

/**
 * A debug container on a Talos machine, with a terminal: created when [events] is collected,
 * removed by the machine when the call ends, whichever side ends it. There is one output
 * stream; what the container writes to stderr comes with the rest.
 */
class TalosDebugTty internal constructor(private val call: GrpcDuplex, spec: Debug.DebugContainerRunRequest) : Tty {
  @Volatile private var live = false
  private var size: Pair<Int, Int>? = null

  init {
    call.send(spec.toByteArray())
  }

  override val events: Flow<ExecEvent> = flow {
    live = true
    try {
      call.messages.collect { message ->
        val response = Debug.DebugContainerRunResponse.parseFrom(message)
        when (response.respCase) {
          Debug.DebugContainerRunResponse.RespCase.STDOUT_DATA -> emit(ExecEvent.Output(stderr = false, response.stdoutData.toByteArray()))
          Debug.DebugContainerRunResponse.RespCase.EXIT_CODE -> {
            live = false
            // The machine ends the call once this side has ended its own.
            call.finish()
            emit(ExecEvent.Exit(if (response.exitCode == 0) ExecStatus.Success else ExecStatus.Exit(response.exitCode)))
          }
          else -> Unit
        }
      }
    } catch (e: GrpcException) {
      throw TxtException(TalosDebug.failure(e))
    } finally {
      live = false
    }
  }

  override fun write(bytes: ByteArray): Boolean = live && call.send(TalosDebug.stdin(bytes).toByteArray())

  override fun resize(columns: Int, rows: Int) {
    synchronized(this) {
      if (size == columns to rows) return
      size = columns to rows
    }
    call.send(TalosDebug.resize(columns, rows).toByteArray())
  }

  /** Ends this side of the call: the machine closes the container's stdin, and kills what still runs once the call is dropped. */
  override suspend fun hangUp() {
    call.finish()
  }
}
