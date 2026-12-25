package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ContainerStart
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import dev.talos.api.machine.Machine

/** CPU time counters since boot, in seconds, summed over every core. */
data class CpuSample(val busy: Double, val total: Double)

/** How the 1 minute load of a machine compares with the CPUs that share it. */
enum class LoadLevel {
  OK,
  HIGH,
  OVERLOADED;

  companion object {
    /** From this many times the CPU count on, the load is [OVERLOADED]. */
    const val OVERLOAD = 2.0

    /**
     * A load above [cpus] is [HIGH]: more tasks want a CPU or a disk than there are CPUs. Above
     * [OVERLOAD] times that it is [OVERLOADED]. Without a CPU count or a load, nothing is told.
     */
    fun of(load1: Double?, cpus: Int): LoadLevel =
      when {
        load1 == null || cpus <= 0 -> OK
        load1 > cpus * OVERLOAD -> OVERLOADED
        load1 > cpus -> HIGH
        else -> OK
      }
  }
}

/** Load, CPU counters and memory of a machine at one moment. Memory is in bytes. */
data class MachineStats(
  val load1: Double,
  val load5: Double,
  val load15: Double,
  val cpu: CpuSample?,
  val cores: Int,
  val memoryTotal: Long,
  val memoryAvailable: Long,
  /** The page cache, buffers and reclaimable kernel memory, as `free` counts its buff/cache: mostly given back when asked. */
  val memoryCache: Long = 0,
  val swapTotal: Long = 0,
  val swapFree: Long = 0,
) {
  val memoryUsed: Long
    get() = (memoryTotal - memoryAvailable).coerceAtLeast(0)

  val swapUsed: Long
    get() = (swapTotal - swapFree).coerceAtLeast(0)

  val loadLevel: LoadLevel
    get() = LoadLevel.of(load1, cores)

  /** Share of the CPU time spent working between [earlier] and this reading, 0 to 1; null when the counters did not move. */
  fun cpuUsageSince(earlier: MachineStats?): Double? {
    val from = earlier?.cpu ?: return null
    val to = cpu ?: return null
    val total = to.total - from.total
    if (total <= 0) return null
    return ((to.busy - from.busy) / total).coerceIn(0.0, 1.0)
  }
}

data class TalosProcess(val pid: Int, val name: String, val state: String, val threads: Int, val cpuSeconds: Double, val residentBytes: Long, val args: String)

enum class ProcessSort {
  MEMORY,
  CPU,
}

/** One socket. [remote] is null for a socket that listens or is not connected. */
data class TalosSocket(val proto: String, val local: String, val remote: String?, val state: String, val process: String?, val pid: Int?)

/** One filesystem. [volume] names the Kubernetes volume it is, when the kubelet mounted it for pods. */
data class TalosMount(val mountedOn: String, val filesystem: String, val size: Long, val available: Long, val volume: String? = null) {
  val used: Long
    get() = (size - available).coerceAtLeast(0)

  /** Share in use, 0 to 1. */
  val fill: Double
    get() = if (size > 0) used.toDouble() / size else 0.0

  val nearlyFull: Boolean
    get() = fill > NEARLY_FULL

  /** Whether it lives in memory and has nothing to say: what it holds is gone at the next start, and it has room left. */
  val idle: Boolean
    get() = filesystem in MEMORY && !nearlyFull

  companion object {
    const val NEARLY_FULL = 0.85

    /** Filesystems that live in memory and name no device. */
    internal val MEMORY = setOf("tmpfs", "shm", "devtmpfs", "devshm")
  }
}

/**
 * One entry of a directory. [link] is where a symbolic link leads; [refused] why it is no file
 * to open; [credentials] why it, or what it leads to, takes the device unlock.
 */
data class TalosFileEntry(val name: String, val path: String, val isDir: Boolean, val size: Long, val link: String?, val refused: Txt?, val credentials: Txt? = null) {
  /** The path a tap opens: where a link leads, so the gate judges the real place. */
  val target: String
    get() = link?.let { TalosFileGate.resolve(path.substringBeforeLast('/'), it) } ?: path
}

/** What was read of a file, by what its first bytes say it is. */
sealed interface FileContent {
  val type: FileType

  /** [text] is the first [TalosFileGate.READ_CAP] bytes at most; [truncated] when the file goes on. */
  data class Text(val text: String, val bytes: Int, val truncated: Boolean) : FileContent {
    override val type: FileType
      get() = FileType(FileKind.TEXT, "text/plain")
  }

  /** An image whole, encoded as the machine holds it; [bytes] is null when it passes [TalosFiles.IMAGE_CAP]. */
  class Image(override val type: FileType, val bytes: ByteArray?) : FileContent

  /** Bytes Lookout has no view for. */
  data class Binary(override val type: FileType) : FileContent

  /**
   * A file that holds credentials, by its path or by what a first read found in it ([why]),
   * with nothing of it kept: it is read again, and shown, once the device unlock confirmed it.
   */
  data class Credentials(val why: Txt, override val type: FileType) : FileContent
}

/** What a path holds: the entries of a directory, or the start of a file. */
sealed interface TalosPath {
  val path: String

  data class Directory(override val path: String, val entries: List<TalosFileEntry>) : TalosPath

  /** A regular file: its [size] as the machine listed it, and what was read of it. */
  data class File(override val path: String, val size: Long, val content: FileContent) : TalosPath {
    val name: String
      get() = path.substringAfterLast('/')
  }

  /** A path the machine answered for that is no file to show (a device, a pipe, a socket), with the reason in plain words. */
  data class Refused(override val path: String, val why: Txt) : TalosPath
}

/** The Talos machine API's answers as what the Machine screen shows. */
object TalosMachine {
  /** `/proc/meminfo` counts in kibibytes, and Talos passes its numbers on as they are. */
  private const val KIB = 1024L

  fun stats(load: Machine.LoadAvg?, stat: Machine.SystemStat?, memory: Machine.MemInfo?): MachineStats =
    MachineStats(
      load1 = load?.load1 ?: 0.0,
      load5 = load?.load5 ?: 0.0,
      load15 = load?.load15 ?: 0.0,
      cpu = stat?.takeIf { it.hasCpuTotal() }?.cpuTotal?.let(::sample),
      cores = stat?.cpuCount ?: 0,
      memoryTotal = (memory?.memtotal ?: 0) * KIB,
      memoryAvailable = (memory?.memavailable ?: 0) * KIB,
      memoryCache = ((memory?.cached ?: 0) + (memory?.buffers ?: 0) + (memory?.sreclaimable ?: 0)) * KIB,
      swapTotal = (memory?.swaptotal ?: 0) * KIB,
      swapFree = (memory?.swapfree ?: 0) * KIB,
    )

  /** Guest time is already counted in user and nice. */
  private fun sample(c: Machine.CPUStat): CpuSample {
    val busy = c.user + c.nice + c.system + c.irq + c.softIrq + c.steal
    return CpuSample(busy, busy + c.idle + c.iowait)
  }

  fun processes(list: List<Machine.ProcessInfo>): List<TalosProcess> =
    list.map { p ->
      val name = p.command.ifEmpty { p.executable.substringAfterLast('/') }.ifEmpty { p.args.substringBefore(' ').substringAfterLast('/') }
      TalosProcess(p.pid, name, p.state, p.threads, p.cpuTime, p.residentMemory, ContainerStart.arguments(p.args))
    }

  /** The heaviest first by [sort]; equal ones by PID, so the order holds from one reading to the next. */
  fun sorted(list: List<TalosProcess>, sort: ProcessSort): List<TalosProcess> =
    when (sort) {
      ProcessSort.MEMORY -> list.sortedWith(compareByDescending<TalosProcess> { it.residentBytes }.thenBy { it.pid })
      ProcessSort.CPU -> list.sortedWith(compareByDescending<TalosProcess> { it.cpuSeconds }.thenBy { it.pid })
    }

  /** CPU time as a person says it: `0.71 s`, `12 min 03 s`, `3 h 12 min`. */
  fun cpuTime(seconds: Double): String {
    val whole = seconds.toLong()
    return when {
      seconds < 60 -> "%.2f s".format(seconds)
      whole < 3600 -> "%d min %02d s".format(whole / 60, whole % 60)
      else -> "%d h %02d min".format(whole / 3600, whole % 3600 / 60)
    }
  }

  /** Sockets without a peer first, then by port. */
  fun sockets(list: List<Machine.ConnectRecord>): List<TalosSocket> =
    list
      .sortedWith(compareBy({ it.remoteport != 0 }, { it.localport }, { it.l4Proto }, { it.localip }, { it.remoteip }, { it.remoteport }))
      .map { r ->
        TalosSocket(
          proto = r.l4Proto,
          local = address(r.localip, r.localport),
          remote = if (r.remoteport != 0) address(r.remoteip, r.remoteport) else null,
          // Only TCP has connection states; the kernel reports a fixed one for the others.
          state = if (r.l4Proto.startsWith("tcp") && r.state != Machine.ConnectRecord.State.RESERVED) r.state.name else "",
          process = r.process.name.takeIf { it.isNotEmpty() },
          pid = r.process.pid.takeIf { it != 0 },
        )
      }

  /** `10.0.0.1:443`, `[::]:50000`; `*` for a port not bound yet. */
  fun address(ip: String, port: Int): String = (if (':' in ip) "[$ip]" else ip) + ":" + (if (port == 0) "*" else port.toString())

  /**
   * Mounts that hold data, the fullest first, one line per filesystem. Kernel filesystems
   * report no size and are left out, as is the read-only root, a few KiB that are always full.
   * A machine that runs pods mounts hundreds more that tell nothing of their own: the layers
   * of each container, which are the disk they sit on, and the memory volumes of each pod
   * (tokens, secrets, /dev/shm), kept only when nearly full. A volume mounted at several
   * paths (for the node, then for each pod) is told once, at its shortest path, and one the
   * kubelet mounted under its own directory carries the name of its volume, which its path
   * holds. An overlay elsewhere (`/opt` over `/var`) keeps its files on the filesystem under it
   * and reports that one's numbers: with that one listed, it is left out.
   */
  fun mounts(list: List<Machine.MountStat>): List<TalosMount> {
    val held =
      list
        .filter { it.size >= MIN_MOUNT_BYTES }
        .map { TalosMount(it.mountedOn, it.filesystem, it.size, it.available) }
        .filterNot { m -> POD_PATHS.any { m.mountedOn.startsWith(it) } && (m.filesystem == OVERLAY || (m.filesystem in TalosMount.MEMORY && !m.nearlyFull)) }
    val under = held.filter { it.filesystem != OVERLAY }.map { it.size to it.available }.toSet()
    return held
      .filterNot { it.filesystem == OVERLAY && (it.size to it.available) in under }
      .groupBy { m -> if (m.filesystem == OVERLAY || m.filesystem in TalosMount.MEMORY) m.mountedOn else "${m.filesystem} ${m.size} ${m.available}" }
      .map { (_, same) ->
        val shortest = same.minWith(compareBy<TalosMount> { it.mountedOn.length }.thenBy { it.mountedOn })
        val device = shortest.filesystem != OVERLAY && shortest.filesystem !in TalosMount.MEMORY
        if (device && shortest.mountedOn.startsWith(KUBELET)) shortest.copy(volume = same.firstNotNullOfOrNull { volumeOf(it.mountedOn) }) else shortest
      }
      .distinctBy { it.mountedOn }
      .sortedWith(compareByDescending<TalosMount> { it.fill }.thenBy { it.mountedOn })
  }

  /**
   * The volume a kubelet path belongs to: the name the pod gives it, which for a claim is the
   * name of its PersistentVolume (`pvc-...`). The path a CSI driver stages a volume at names
   * it by a hash, which tells nothing.
   */
  fun volumeOf(path: String): String? = POD_VOLUME.matchEntire(path)?.groupValues?.get(1)

  private const val KUBELET = "/var/lib/kubelet/"

  /** `/var/lib/kubelet/pods/<uid>/volumes/<plugin>/<volume>`, with `/mount` behind it for CSI. */
  private val POD_VOLUME = Regex("""/var/lib/kubelet/pods/[^/]+/volumes/[^/]+/([^/]+)(?:/mount)?""")

  /** Below this a mount is a stub (the read-only root of Talos), not a place that fills. */
  private const val MIN_MOUNT_BYTES = 1L shl 20

  private const val OVERLAY = "overlay"

  /** Where the container runtime and the kubelet mount what belongs to one container or one pod. */
  private val POD_PATHS = listOf("/run/containerd/", "/var/lib/kubelet/pods/")

  /**
   * The entries of the directory [dir] out of a listing of it, directories first. The listing
   * starts with the directory itself, which is left out. A link is judged by where it leads too.
   */
  fun entries(dir: String, list: List<Machine.FileInfo>): List<TalosFileEntry> =
    list
      .filter { it.relativeName != "." && it.relativeName.isNotEmpty() }
      .map { f ->
        val path = TalosFileGate.normalize("$dir/${f.relativeName}")
        val link = f.link.takeIf { it.isNotEmpty() }
        val target = link?.let { TalosFileGate.resolve(dir, it) }
        val refused = TalosFileGate.refusal(path) ?: target?.let(TalosFileGate::refusal)
        val credentials = if (refused == null) TalosFileGate.credentials(path) ?: target?.let(TalosFileGate::credentials) else null
        TalosFileEntry(f.relativeName, path, f.isDir, f.size, link, refused, credentials)
      }
      .sortedWith(compareBy({ !it.isDir }, { it.name }))

  /** Bits of Go's `os.FileMode` that mark a device, a pipe, a socket or an irregular file. */
  private const val NOT_A_FILE = (1 shl 26) or (1 shl 25) or (1 shl 24) or (1 shl 21) or (1 shl 19)

  fun isSpecial(mode: Int): Boolean = mode and NOT_A_FILE != 0

  /**
   * What [read], the start of the file at [path], is: text; an image, whole when [complete];
   * or bytes without a view. [size] is what the machine listed. A text that holds credentials
   * is handed back only when [unlocked]: otherwise it comes back as [FileContent.Credentials],
   * the text dropped.
   */
  fun file(path: String, size: Long, read: ByteArray, complete: Boolean, unlocked: Boolean = false): TalosPath {
    val type = TalosFiles.sniff(path, read)
    return when (type.kind) {
      FileKind.IMAGE -> TalosPath.File(path, size, FileContent.Image(type, read.takeIf { complete && it.size <= TalosFiles.IMAGE_CAP }))
      FileKind.BINARY -> TalosPath.File(path, size, FileContent.Binary(type))
      FileKind.TEXT -> {
        val shown = read.copyOf(minOf(read.size, TalosFileGate.READ_CAP))
        val text = shown.toString(Charsets.UTF_8)
        if (!unlocked) TalosFileGate.contentCredentials(text)?.let { return TalosPath.File(path, size, FileContent.Credentials(it, type)) }
        TalosPath.File(path, size, FileContent.Text(text, shown.size, truncated = !complete || read.size > shown.size))
      }
    }
  }
}
