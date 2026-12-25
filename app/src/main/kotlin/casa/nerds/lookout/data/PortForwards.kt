package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubePortForward
import casa.nerds.lookout.kube.PortTunnel
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.TunnelSink
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking

/**
 * What a forward leads to: [port] of [pod]. [service] names the Service it was asked through and
 * [servicePort] its port there; [workload] the workload it was asked on, when a pod of it takes
 * the place of another, and [node] the machine of the pod of a DaemonSet. [scheme] is `http` or `https` when a browser opens the port.
 */
data class ForwardTarget(
  val namespace: String,
  val pod: String,
  val port: Int,
  val service: String? = null,
  val servicePort: Int? = null,
  val scheme: String? = null,
  val workload: WorkloadRef? = null,
  val node: String? = null,
) {
  /** Whether the owner asked for what is behind a name rather than for this very pod: another pod of it serves as well. */
  val follows: Boolean
    get() = service != null || workload != null
}

/**
 * A forward that runs: a listener on [localPort] of the phone's loopback address, relayed to
 * [target] in the cluster stored under [clusterKey] and named [cluster]. [open] connections are
 * relayed now, of [served] since [startedAt]; [problem] is why the last one that failed did, until the pod answers another.
 * With [lost] no pod was there to lead to when last looked for: every connection fails until one is.
 */
data class PortForward(
  val id: Int,
  val clusterKey: String,
  val cluster: String,
  val target: ForwardTarget,
  val localPort: Int,
  val startedAt: Long,
  val open: Int = 0,
  val served: Int = 0,
  val problem: String? = null,
  val lost: Boolean = false,
) {
  /** Where the forward listens. */
  val address: String
    get() = "${PortForwards.LOOPBACK}:$localPort"

  /** The address a browser opens, or null when the port is not one a browser opens. */
  val url: String?
    get() = target.scheme?.let { "$it://$address" }

  /** The pod, the Service or the workload and the port the forward was asked for, as `kubectl port-forward` names them. */
  val name: String
    get() =
      target.service?.let { "svc/$it:${target.servicePort ?: target.port}" }
        ?: target.workload?.let { "${Search.short(it.kind)}/${it.name}:${target.port}" }
        ?: "${target.pod}:${target.port}"
}

/**
 * The port-forwards of one cluster: starting one passes the [gate] with a proof of the device
 * unlock, so a read-only cluster or a missing proof refuses it before a port is opened. Every
 * connection made to it later passes the read-only gate: the forward is the operation the
 * owner confirmed. [again] finds the pod a target that [ForwardTarget.follows] a Service or a
 * workload leads to now, null when none is ready.
 */
class ClusterForwards(private val clusterKey: String, private val gate: WriteGate, private val again: suspend (ForwardTarget) -> ForwardTarget? = { null }, private val tunnels: suspend () -> KubePortForward) {
  /**
   * Listens on the phone's loopback address and relays each connection to [target], kept in
   * [forwards] until stopped there. [localPort] is tried first when given (0 leaves the choice to the system), then the target's
   * own number; when neither is free the system picks one.
   */
  suspend fun start(forwards: PortForwards, target: ForwardTarget, proof: Proof?, localPort: Int? = null): PortForward =
    gate.write(dryRun = false, proof = proof) { forwards.start(clusterKey, clusterKey.substringAfter('/'), target, localPort, gate::check, again, tunnels) }
}

/**
 * Every port-forward that runs, of every cluster. Each one listens on 127.0.0.1 only, and
 * relays each connection it accepts over a WebSocket of its own. Nothing of what passes is
 * kept. A forward lives until [stop]: leaving the app or its lock do not end it. A connection
 * whose local side is done sending stays open for the pod's answer, until the pod closes it or
 * sent nothing for [lingerMs]. A forward to a Service or a workload goes on with another ready
 * pod of it when its own is gone, as after a rollout: it is the same place the owner confirmed.
 * With none ready it is told as lost, and looks for one every [lookMs] until it finds it.
 */
class PortForwards(private val clock: () -> Long = System::currentTimeMillis, private val lingerMs: Long = LINGER_MS, private val lookMs: Long = LOOK_MS) {
  private val _running = MutableStateFlow<List<PortForward>>(emptyList())

  /** The forwards that run, oldest first. */
  val running: StateFlow<List<PortForward>> = _running.asStateFlow()

  private val listeners = ConcurrentHashMap<Int, Listener>()
  private val ids = AtomicInteger()
  private val threads: ExecutorService = Executors.newCachedThreadPool { work -> Thread(work, "port-forward").apply { isDaemon = true } }

  internal fun start(clusterKey: String, cluster: String, target: ForwardTarget, localPort: Int?, check: () -> Unit, again: suspend (ForwardTarget) -> ForwardTarget?, tunnels: suspend () -> KubePortForward): PortForward {
    val server = bind(listOfNotNull(localPort, target.port.takeIf { it >= FIRST_UNPRIVILEGED }, 0).distinct())
    val forward = PortForward(ids.incrementAndGet(), clusterKey, cluster, target, server.localPort, clock())
    val listener = Listener(forward.id, server, target, check, again, tunnels)
    listeners[forward.id] = listener
    _running.update { it + forward }
    threads.execute(listener::accept)
    return forward
  }

  /** Closes the listener of the forward [id] and every connection it relays. */
  fun stop(id: Int) {
    listeners.remove(id)?.close()
    _running.update { list -> list.filterNot { it.id == id } }
  }

  /** Stops every forward of the clusters stored under [clusterKeys]. */
  fun stopClusters(clusterKeys: Collection<String>) = _running.value.filter { it.clusterKey in clusterKeys }.forEach { stop(it.id) }

  fun stopAll() = _running.value.forEach { stop(it.id) }

  private fun change(id: Int, change: (PortForward) -> PortForward) = _running.update { list -> list.map { if (it.id == id) change(it) else it } }

  /** A listener on the loopback address, on the first of [ports] that is free; 0 lets the system pick. */
  private fun bind(ports: List<Int>): ServerSocket {
    val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    var failure: IOException? = null
    for (port in ports) {
      try {
        return ServerSocket(port, BACKLOG, loopback)
      } catch (e: IOException) {
        failure = e
      }
    }
    throw failure ?: TxtIOException(txt(R.string.forward_no_port))
  }

  /** The listener of one forward and the connections it relays. */
  private inner class Listener(
    private val id: Int,
    private val server: ServerSocket,
    @Volatile private var target: ForwardTarget,
    private val check: () -> Unit,
    private val again: suspend (ForwardTarget) -> ForwardTarget?,
    private val tunnels: suspend () -> KubePortForward,
  ) {
    private val connections = ConcurrentHashMap.newKeySet<Connection>()

    /** The node could not reach the port on the last connection: the pod may be on its way out, so the next one looks for a ready pod first. */
    @Volatile private var doubted = false

    /** The pod [target] leads to now, kept for the next connections; null when none is ready, or when that could not be asked. */
    private fun found(): ForwardTarget? =
      runCatching { runBlocking { again(target) } }.getOrNull()?.also { now ->
        doubted = false
        if (now != target) {
          target = now
          change(id) { it.copy(target = now) }
        }
      }

    /** Whether a ready pod is being looked for. */
    private val looking = AtomicBoolean()
    private val ended = CountDownLatch(1)

    /** The forward is lost: looks for a ready pod now and then until one is there, a connection finds one, or the forward stops. */
    private fun lookAgain() {
      if (!target.follows || !looking.compareAndSet(false, true)) return
      threads.execute {
        try {
          while (!ended.await(lookMs, TimeUnit.MILLISECONDS)) {
            if (_running.value.none { it.id == id && it.lost }) break
            if (found() != null) {
              change(id) { if (it.lost) it.copy(lost = false, problem = null) else it }
              break
            }
          }
        } finally {
          looking.set(false)
          // Lost again just as this look ended: that loss found one still running.
          if (ended.count > 0 && _running.value.any { it.id == id && it.lost }) lookAgain()
        }
      }
    }

    fun accept() {
      while (!server.isClosed) {
        val socket =
          try {
            server.accept()
          } catch (e: IOException) {
            break
          }
        try {
          check()
        } catch (e: ReadOnlyException) {
          // The cluster was set read-only while the forward ran: it ends there.
          socket.close()
          break
        }
        val connection = Connection(socket)
        connections += connection
        // Stopped between the accept and here: the stop did not see this connection.
        if (server.isClosed) connection.drop() else threads.execute(connection::relay)
      }
      stop(id)
    }

    fun close() {
      ended.countDown()
      val _ = runCatching { server.close() }
      connections.forEach { it.drop() }
    }

    /** One connection made to the listener, relayed to the pod's port through a tunnel of its own. */
    private inner class Connection(private val socket: Socket) {
      @Volatile private var tunnel: PortTunnel? = null
      @Volatile private var over = false

      /** When the pod last sent something, on the clock of [System.nanoTime]. */
      @Volatile private var heardAt = 0L

      fun relay() {
        change(id) { it.copy(open = it.open + 1, served = it.served + 1) }
        try {
          val opened = open() ?: return
          val input = socket.getInputStream()
          val buffer = ByteArray(BUFFER)
          while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (!opened.send(buffer.copyOf(read))) return
          }
          // The local side is done sending. Closing the tunnel now would cut the pod's answer short: it stays until the pod is done too.
          heardAt = System.nanoTime()
          while (!over && System.nanoTime() - heardAt < lingerMs * 1_000_000) Thread.sleep(LINGER_STEP_MS)
          opened.close()
        } catch (e: IOException) {
          tunnel?.cancel() ?: closed(e.message)
        } catch (e: Exception) {
          // The cluster could not be reached at all (no credentials, say).
          tunnel?.cancel() ?: closed(e.message ?: e::class.simpleName)
        }
      }

      /**
       * A tunnel to the pod, or null once the connection is closed with why there is none. One
       * refused for a target that follows a Service or a workload is tried once more, on the
       * pod that is ready there now: nothing was read from the local side yet.
       */
      private fun open(): PortTunnel? {
        val through = runBlocking { tunnels() }
        if (doubted && target.follows) found()
        val to = target
        val first = Attempt()
        tunnel = through.open(to.namespace, to.pod, to.port, first)
        if (first.settled()) return tunnel
        val code = first.code
        if (code == null || code in DENIED) return refused(first.problem)
        if (!to.follows) return if (code == NOT_FOUND) refused(Words.say(txt(R.string.forward_pod_gone, to.pod)), lost = true) else refused(first.problem)
        val next = found() ?: return refused(Words.say(txt(R.string.forward_none_ready)), lost = true)
        if (next.pod == to.pod) return refused(first.problem)
        val second = Attempt()
        tunnel = through.open(next.namespace, next.pod, next.port, second)
        return if (second.settled()) tunnel else refused(second.problem)
      }

      private fun refused(problem: String?, lost: Boolean = false): PortTunnel? {
        if (lost) {
          change(id) { it.copy(lost = true) }
          lookAgain()
        }
        closed(problem)
        return null
      }

      /** One tunnel tried for this connection: until it opens, its end is an answer to [open], not the end of the connection. */
      private inner class Attempt : TunnelSink {
        private val answered = CountDownLatch(1)
        @Volatile private var live = false
        @Volatile private var heard = false

        @Volatile var code: Int? = null
          private set

        @Volatile var problem: String? = null
          private set

        /** Waits for the API server's answer: whether the tunnel is open. */
        fun settled(): Boolean {
          answered.await()
          return live
        }

        override fun opened() {
          live = true
          change(id) { if (it.lost) it.copy(lost = false, problem = null) else it }
          answered.countDown()
        }

        override fun refused(code: Int) {
          this.code = code
        }

        override fun data(bytes: ByteArray) {
          // The port works: what a connection before this one failed for is over. An open tunnel says nothing of it, as the node looks for the port later.
          if (!heard) change(id) { if (it.problem == null) it else it.copy(problem = null) }
          heard = true
          this@Connection.data(bytes)
        }

        override fun closed(problem: String?) {
          if (live) {
            if (problem != null && !heard) doubted = true
            this@Connection.closed(problem)
          } else {
            this.problem = problem
            answered.countDown()
          }
        }
      }

      fun data(bytes: ByteArray) {
        heardAt = System.nanoTime()
        socket.getOutputStream().apply {
          write(bytes)
          flush()
        }
      }

      fun closed(problem: String?) {
        over = true
        val _ = runCatching { socket.close() }
        if (connections.remove(this)) change(id) { it.copy(open = it.open - 1, problem = problem ?: it.problem) }
      }

      fun drop() {
        over = true
        val _ = runCatching { socket.close() }
        tunnel?.cancel()
        connections.remove(this)
      }
    }
  }

  companion object {
    /** The only address a forward listens on: the phone itself, never its network. */
    const val LOOPBACK = "127.0.0.1"

    private const val FIRST_UNPRIVILEGED = 1024
    private const val BACKLOG = 50
    private const val NOT_FOUND = 404

    /** The answers another pod would get too: no credentials, or no right to forward. */
    private val DENIED = setOf(401, 403)
    private const val BUFFER = 16 * 1024

    /** How long a connection done sending waits on a silent pod before it is closed. */
    const val LINGER_MS = 30_000L
    private const val LINGER_STEP_MS = 20L

    /** How often a forward with no ready pod looks for one. */
    const val LOOK_MS = 30_000L
  }
}
