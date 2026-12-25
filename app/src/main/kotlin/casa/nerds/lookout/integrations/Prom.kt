package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KeptItems
import casa.nerds.lookout.kube.Labels
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

data class Point(val time: Instant, val value: Double)

data class Series(val labels: Map<String, String>, val points: List<Point>)

/**
 * The span of time a chart or a log history covers: the last [duration] up to now, or, with an
 * [end], the window that ends there (picked, or zoomed into on a chart). [label] is how the
 * charts name it.
 */
data class MetricWindow(val duration: Duration, val end: Instant? = null) {

  /** A window that follows the clock, one of [entries]; a window with an end stays where it was put. */
  val last: Boolean
    get() = end == null

  /** Stands for the window in the keys of the reads: another window is another read. */
  val key: String
    get() = if (end == null) "last${duration.seconds}" else "${end.epochSecond - duration.seconds}-${end.epochSecond}"

  /** "15 min", "1 h", "7 d" for the last ones; a window with an end in clock times ([between]). */
  val label: String
    get() = if (end == null) length(duration) else WindowLabel.between(end.minus(duration), end, ZoneId.systemDefault(), Instant.now())

  /**
   * How often a read of the window is asked again while shown, as of [now]: a window up to now
   * as any read ([Resource.POLL]), and so is one whose end is so recent that the store may not
   * hold its last scrapes yet ([SETTLED]); one that ended before holds what was stored then and
   * never changes, so it is read once (a failed read is still tried again, as every read is).
   */
  fun poll(now: Instant = Instant.now()): Long = if (end == null || end.isAfter(now.minus(SETTLED))) Resource.POLL else ONCE

  /** How long after [now] [poll] turns to once: null for a window up to now or one already settled. */
  fun untilSettled(now: Instant = Instant.now()): Duration? = end?.plus(SETTLED)?.let { Duration.between(now, it) }?.takeIf { !it.isNegative && !it.isZero }

  /** Where the window ends: [end], else [now]. */
  fun endAt(now: Instant = Instant.now()): Instant = end ?: now

  fun startAt(now: Instant = Instant.now()): Instant = endAt(now).minus(duration)

  /**
   * Whether [at] falls in the window as of [now]. A window up to now is drawn up to its newest
   * point, a scrape or so before now, so its start is given one [step] more.
   */
  fun holds(at: Instant, now: Instant = Instant.now()): Boolean {
    val start = if (end == null) startAt(now).minusSeconds(step()) else startAt(now)
    return !at.isBefore(start) && !at.isAfter(endAt(now))
  }

  /**
   * When the data of a chart stopped: its [newest] point when it was read, at [readAt], long after
   * that point (over 5 min and two [step]s, more than a scrape or a store takes); null while it
   * goes on, and for a window with an end.
   */
  fun stopped(newest: Instant?, readAt: Instant?): Instant? =
    newest?.takeIf { end == null && readAt != null && Duration.between(it, readAt) > maxOf(Duration.ofSeconds(2 * step()), LATE) }

  /** How far from an instant a point of a chart may stand and still be read as its value: one and a half [step]s. */
  fun reach(): Duration = Duration.ofSeconds(step()).multipliedBy(3).dividedBy(2)

  /**
   * How many bars a chart of counts draws: each at least 5 minutes wide, so an increase over one
   * bar spans several scrapes, and bars that do not overlap add up to the window.
   */
  val bars: Int
    get() = (duration.seconds / 300).coerceIn(1, 24).toInt()

  /** Seconds between two points of a chart of [points] points, as [Prom.range] asks for them. */
  fun step(points: Int = Prom.POINTS): Long = (duration.seconds / points).coerceAtLeast(15)

  /**
   * [query] with its 5 minute rate fitted to the window: widened to the step on long windows, so
   * each point averages the time it stands for instead of sampling 5 minutes of it; narrowed to
   * 2 minutes on windows of 30 minutes and less, so a short window is not one smoothed line.
   * Two minutes hold at least two samples at any scrape interval up to a minute.
   */
  fun stretch(query: String, points: Int = Prom.POINTS): String {
    val step = step(points)
    return when {
      duration <= SHORT && step <= 120 -> query.replace("[5m]", "[2m]")
      step <= 300 -> query
      else -> query.replace("[5m]", "[${step}s]")
    }
  }

  companion object {
    val MINUTES_5 = MetricWindow(Duration.ofMinutes(5))
    val MINUTES_15 = MetricWindow(Duration.ofMinutes(15))
    val MINUTES_30 = MetricWindow(Duration.ofMinutes(30))
    val HOUR = MetricWindow(Duration.ofHours(1))
    val HOURS_6 = MetricWindow(Duration.ofHours(6))
    val DAY = MetricWindow(Duration.ofDays(1))
    val WEEK = MetricWindow(Duration.ofDays(7))

    /** The windows offered, up to now. */
    val entries = listOf(MINUTES_5, MINUTES_15, MINUTES_30, HOUR, HOURS_6, DAY, WEEK)

    /** The windows one tap away, above a chart or a log's history; the others are in the menu beside them. */
    val chips = listOf(MINUTES_15, HOUR, HOURS_6, DAY, WEEK)

    /** A poll long enough never to come while a page is open, short enough to add to a clock. */
    private const val ONCE = 365L * 24 * 60 * 60 * 1000

    /** How long after an instant a store may still be taking in the scrapes up to it. */
    private val SETTLED: Duration = Duration.ofMinutes(2)

    /** How long after its last point a series may still go on: a scrape, its way to the store, and what the store holds back. */
    private val LATE: Duration = Duration.ofMinutes(5)

    /** The shortest window: a zoom or a pick narrower than it widens to it, around its middle. */
    val SHORTEST: Duration = Duration.ofMinutes(5)

    private val SHORT = Duration.ofMinutes(30)

    /**
     * The window from [start] to [end], at least [SHORTEST] long, never past [now]: one that
     * would pass it moves back to end there. A zoom asks for it, inside what a chart drew.
     */
    fun between(start: Instant, end: Instant, now: Instant = Instant.now()): MetricWindow {
      var from = minOf(start, end)
      var to = maxOf(start, end)
      if (Duration.between(from, to) < SHORTEST) {
        val middle = from.plus(Duration.between(from, to).dividedBy(2))
        from = middle.minus(SHORTEST.dividedBy(2))
        to = middle.plus(SHORTEST.dividedBy(2))
      }
      if (to.isAfter(now)) {
        from = from.minus(Duration.between(now, to))
        to = now
      }
      return MetricWindow(Duration.between(from, to), to)
    }

    /**
     * The window picked as a [day] and two clock times in [zone]: a [to] at or before [from] ends
     * on the next day, so a night can be picked, and a night that would start after [now] is the
     * one before. A window that runs past now keeps its start and ends now (at least [SHORTEST]
     * long); one that starts after now has nothing to show yet: null. Else as [between].
     */
    fun picked(day: LocalDate, from: LocalTime, to: LocalTime, zone: ZoneId, now: Instant = Instant.now()): MetricWindow? {
      val overnight = !to.isAfter(from)
      val first = if (overnight && day.atTime(from).atZone(zone).toInstant().isAfter(now)) day.minusDays(1) else day
      val start = first.atTime(from).atZone(zone).toInstant()
      val end = (if (overnight) first.plusDays(1) else first).atTime(to).atZone(zone).toInstant()
      return when {
        start.isAfter(now) -> null
        !end.isAfter(now) -> between(start, end, now)
        Duration.between(start, now) < SHORTEST -> MetricWindow(SHORTEST, now)
        else -> MetricWindow(Duration.between(start, now), now)
      }
    }

    /** A length in the largest unit it fills: "5 min", "1 h", "7 d". */
    fun length(d: Duration): String =
      when {
        d.toDays() >= 2 && d.toHours() % 24 == 0L -> "${d.toDays()} d"
        d.toHours() >= 1 && d.toMinutes() % 60 == 0L -> "${d.toHours()} h"
        else -> "${d.toMinutes()} min"
      }
  }
}

/** A window with an end in clock times, as the rest of the app writes them: "14:02–14:17", "3 Dec 14:02–14:17". */
object WindowLabel {
  private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
  private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
  private val YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

  /** One moment as [between] writes the ends of a window: "14:02", "3 Dec 14:02". */
  fun at(moment: Instant, zone: ZoneId, now: Instant): String {
    val at = moment.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    return if (at.toLocalDate() == today) TIME.format(at) else "${(if (at.year == today.year) DAY else YEAR).format(at)} ${TIME.format(at)}"
  }

  fun between(start: Instant, end: Instant, zone: ZoneId, now: Instant): String {
    val from = start.atZone(zone)
    val to = end.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    fun day(at: java.time.ZonedDateTime) = if (at.year == today.year) DAY.format(at) else YEAR.format(at)
    return when {
      from.toLocalDate() != to.toLocalDate() -> "${day(from)} ${TIME.format(from)} – ${day(to)} ${TIME.format(to)}"
      from.toLocalDate() == today -> "${TIME.format(from)}–${TIME.format(to)}"
      else -> "${day(from)} ${TIME.format(from)}–${TIME.format(to)}"
    }
  }
}

/**
 * Range queries against VictoriaMetrics, Mimir or Prometheus through the API server proxy. All
 * answer the Prometheus HTTP API, VictoriaMetrics cluster under /select/0/prometheus and Mimir
 * under /prometheus, for the tenant its integration names in a header. Every query is of the one
 * cluster the integration is asked [within][Integration.within], when its store holds several.
 */
class Prom(private val kube: KubeClient, private val integration: Integration) {

  suspend fun range(query: String, window: Duration = Duration.ofHours(1), points: Int = POINTS, timeoutMs: Long = TIMEOUT_MS, endAt: Instant? = null): List<Series> {
    val end = endAt ?: Instant.now()
    val start = end.minus(window)
    val step = (window.seconds / points).coerceAtLeast(15)
    val asked = integration.within?.let { SharedStore.within(query, it.matcher) } ?: query
    val path =
      integration.service!!.proxyPath(
        integration.pathPrefix + "/api/v1/query_range?query=" + URLEncoder.encode(asked, "UTF-8") + "&start=${start.epochSecond}&end=${end.epochSecond}&step=$step"
      )
    val response =
      try {
        // A metrics backend missing storage nodes holds queries open; giving up frees its queue.
        withTimeout(timeoutMs) { kube.get(path, RangeResponse.serializer(), integration.headers) }
      } catch (e: TimeoutCancellationException) {
        throw StoreUnreachable(txt(R.string.metrics_store_timeout, integration.kind.title, timeoutMs / 1000))
      } catch (e: KubeApiException) {
        // The API server answers 503 itself when no pod backs the Service; otherwise 429 and 503
        // are the store saying it is overloaded.
        if (e.code == 503 && "no endpoints" in e.message.orEmpty()) throw StoreUnreachable(txt(R.string.log_store_no_pod, integration.kind.title))
        if (e.code == 429 || e.code == 503) throw StoreUnreachable(txt(R.string.log_store_overloaded, integration.kind.title, e.code))
        throw e
      }
    return parse(response)
  }

  companion object {
    const val TIMEOUT_MS = 20_000L
    const val POINTS = 60

    fun parse(response: RangeResponse): List<Series> {
      if (response.status != "success") throw TxtException(response.error?.let(::raw) ?: txt(R.string.log_store_query_failed))
      return response.data.result.map { r ->
        Series(
          r.metric,
          r.values.mapNotNull { v ->
            val pair = v as? JsonArray ?: return@mapNotNull null
            val t = (pair.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val value = (pair.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            Point(Instant.ofEpochMilli((t * 1000).toLong()), value)
          },
        )
      }
    }

    /**
     * A label matcher for an exact set of pods: `pod=~"a|b"`. Pod names only hold letters,
     * digits, '-' and '.', so the dot is the one regex character to escape, doubled for the
     * PromQL string.
     */
    fun podMatcher(pods: List<String>): String = "pod=~\"" + pods.joinToString("|") { it.replace(".", "\\\\.") } + "\""

    fun cpu(namespace: String, podMatcher: String) =
      "sum(rate(container_cpu_usage_seconds_total{namespace=\"$namespace\",$podMatcher,container!=\"\",container!=\"POD\"}[5m]))"

    fun memory(namespace: String, podMatcher: String) =
      "sum(container_memory_working_set_bytes{namespace=\"$namespace\",$podMatcher,container!=\"\",container!=\"POD\"})"

    /** The share of the time, 0 to 1, in which each container of the pods was stopped, having used what its CPU limit gives it: no series for one without a limit. */
    fun cpuHeld(namespace: String, podMatcher: String): String {
      fun periods(series: String) = "sum by (container) (rate(container_cpu_cfs_$series{namespace=\"$namespace\",$podMatcher,container!=\"\",container!=\"POD\"}[5m]))"
      return "${periods("throttled_periods_total")} / ${periods("periods_total")}"
    }

    /** Percent of the time some process of the pods waited for a disk, in the one that waits the most (pressure stall, in cAdvisor from Kubernetes 1.34 on). */
    fun diskWaits(namespace: String, podMatcher: String) = waits("io", namespace, podMatcher)

    /** The same for memory. */
    fun memoryWaits(namespace: String, podMatcher: String) = waits("memory", namespace, podMatcher)

    private fun waits(resource: String, namespace: String, podMatcher: String) = "100 * max(rate(container_pressure_${resource}_waiting_seconds_total{namespace=\"$namespace\",$podMatcher}[5m]))"

    /** [cpu] of each container, labelled with its `pod` and `container`. */
    fun cpuByContainer(namespace: String, podMatcher: String) = cpu(namespace, podMatcher).replaceFirst("sum(", "$BY_CONTAINER (")

    /** [memory] of each container, labelled with its `pod` and `container`. */
    fun memoryByContainer(namespace: String, podMatcher: String) = memory(namespace, podMatcher).replaceFirst("sum(", "$BY_CONTAINER (")

    const val BY_CONTAINER = "sum by (pod, container)"

    /** Bytes per second into the pods; cAdvisor counts a pod's network once, on its sandbox, per interface. */
    fun networkReceive(namespace: String, podMatcher: String) = "sum(rate(container_network_receive_bytes_total{namespace=\"$namespace\",$podMatcher}[5m]))"

    fun networkTransmit(namespace: String, podMatcher: String) = "sum(rate(container_network_transmit_bytes_total{namespace=\"$namespace\",$podMatcher}[5m]))"

    private const val RESTARTS = "kube_pod_container_status_restarts_total"

    /** Container restarts within each step, from kube-state-metrics. */
    fun restarts(namespace: String, podMatcher: String) = "sum(increase($RESTARTS{namespace=\"$namespace\",$podMatcher}[5m]))"

    /** Answers a series when kube-state-metrics is scraped at all, whatever the pods asked about. */
    const val RESTARTS_KNOWN = "count($RESTARTS)"

    /** A label matcher for an exact set of claims, escaped like [podMatcher]. */
    fun claimMatcher(claims: List<String>): String = "persistentvolumeclaim=~\"" + claims.joinToString("|") { it.replace(".", "\\\\.") } + "\""

    /** What the kubelet measures of each claim a pod mounts; pods sharing a claim report the same. */
    fun volumeUsed(namespace: String, claimMatcher: String) = "max by (persistentvolumeclaim) (kubelet_volume_stats_used_bytes{namespace=\"$namespace\",$claimMatcher})"

    fun volumeCapacity(namespace: String, claimMatcher: String) = "max by (persistentvolumeclaim) (kubelet_volume_stats_capacity_bytes{namespace=\"$namespace\",$claimMatcher})"

    /**
     * What the kubelets measured of every claim, bytes and inodes in one answer, told apart by the
     * name of the metric; by `node` where the scrape names it, as a claim several nodes mount is measured on each.
     */
    const val VOLUMES =
      "max by (__name__, namespace, persistentvolumeclaim, node) ({__name__=~\"kubelet_volume_stats_(used_bytes|capacity_bytes|inodes_used|inodes)\"})"

    /**
     * The whole machine: the root cgroup of its node in cAdvisor, else what node-exporter
     * counts, where the kubelet's scrape drops cgroups without a pod (kube-prometheus-stack).
     */
    fun nodeCpu(node: String) = "sum(rate(container_cpu_usage_seconds_total{id=\"/\",node=\"$node\"}[5m])) or sum(${NodeExporter.CPU} * ${NodeExporter.on(node)})"

    fun nodeMemory(node: String) = "sum(container_memory_working_set_bytes{id=\"/\",node=\"$node\"}) or sum(${NodeExporter.MEMORY} * ${NodeExporter.on(node)})"
  }

  /**
   * What node-exporter counts of a machine, joined to its Node by the host name the machine
   * reports (`node_uname_info`), which is the Node's name. CPU is the time not idle, waiting on
   * disks or stolen by the hypervisor, as cAdvisor counts it; memory is what the kernel cannot
   * give back.
   */
  object NodeExporter {
    const val CPU = "rate(node_cpu_seconds_total{mode!~\"idle|iowait|steal\"}[5m])"
    const val MEMORY = "(node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes)"
    private const val JOIN = "on(instance) group_left(nodename) node_uname_info"

    /** The join to the machine of [node] alone. */
    fun on(node: String) = "$JOIN{nodename=\"$node\"}"

    /** [series] of every machine, labelled `node` like cAdvisor's. */
    fun byNode(series: String) = "sum by (node) (label_replace($series * $JOIN, \"node\", \"\$1\", \"nodename\", \"(.*)\"))"

    /** [series] of the machine of [node] alone, summed over its devices or modes. */
    private fun of(series: String, node: String) = "sum($series * ${on(node)})"

    /** CPU time spent waiting on disks, in cores. */
    fun iowait(node: String) = of("rate(node_cpu_seconds_total{mode=\"iowait\"}[5m])", node)

    /** The 1 minute load average. */
    fun load(node: String) = of("node_load1", node)

    /** Memory the kernel holds as page cache and buffers: given back when asked for. */
    fun cache(node: String) = of("(node_memory_Cached_bytes + node_memory_Buffers_bytes)", node)

    /** Percent of the time some task waited on memory, or on IO (pressure stall information). */
    fun memoryPressure(node: String) = "100 * " + of("rate($MEMORY_PRESSURE[5m])", node)

    fun ioPressure(node: String) = "100 * " + of("rate(node_pressure_io_waiting_seconds_total[5m])", node)

    /** Bytes per second read from and written to the machine's disks, all devices. */
    fun diskRead(node: String) = of("rate(node_disk_read_bytes_total[5m])", node)

    fun diskWritten(node: String) = of("rate(node_disk_written_bytes_total[5m])", node)

    /** Bytes per second through the machine's own interfaces, leaving out loopback and the ones pods and overlays add. */
    fun networkReceive(node: String) = of("rate(node_network_receive_bytes_total{$OWN_DEVICES}[5m])", node)

    fun networkTransmit(node: String) = of("rate(node_network_transmit_bytes_total{$OWN_DEVICES}[5m])", node)

    /** The percent used of each filesystem that holds data, one series per mount point. */
    fun filesystems(node: String) = "max by (mountpoint) ($FILL * ${on(node)})"

    /** The hottest sensor the machine reports, in °C. */
    fun temperature(node: String) = "max(node_hwmon_temp_celsius * ${on(node)})"

    /**
     * Pods kube-state-metrics places on [node] that hold a place there, as max pods counts them:
     * pending or running, each once whatever the number of kube-state-metrics replicas.
     */
    fun pods(node: String) = "count(count by (namespace, pod) (kube_pod_info{node=\"$node\"} * on(namespace, pod) group_left() (kube_pod_status_phase{phase=~\"Pending|Running\"} == 1)))"

    /** Each machine's memory pressure, labelled `node`: what the Machines row warns of. */
    val MEMORY_PRESSURE_BY_NODE = "100 * " + byNode("rate($MEMORY_PRESSURE[5m])")

    /** Each machine's fullest filesystem, labelled `node`. */
    val FULLEST_BY_NODE = "max by (node) (label_replace($FILL * $JOIN, \"node\", \"\$1\", \"nodename\", \"(.*)\"))"

    private const val MEMORY_PRESSURE = "node_pressure_memory_waiting_seconds_total"
    private const val OWN_DEVICES = "device!~\"lo|veth.*|cali.*|flannel.*|cni.*|cilium.*|lxc.*|docker.*|kube-ipvs.*|tunl.*|vxlan.*\""
    /**
     * The machine's own filesystems that hold data. Pod volumes (mounted under the kubelet's
     * directory, Longhorn's or NFS's alike) and network filesystems are left out: their fill is
     * the volume's, warned of on its claim, not the machine's.
     */
    private const val DATA_FS = "fstype!~\"tmpfs|overlay|squashfs|ramfs|nsfs|devtmpfs|nfs.*|cifs|smb.*|fuse.*|ceph\",mountpoint!~\"/var/lib/kubelet/.+|/run/.+\""
    private const val FILL = "(100 * (1 - node_filesystem_avail_bytes{$DATA_FS} / node_filesystem_size_bytes{$DATA_FS}))"
  }
}

@Serializable data class RangeResponse(val status: String = "", val error: String? = null, val data: RangeData = RangeData())

@Serializable data class RangeData(@Serializable(with = KeptItems::class) val result: List<RangeResult> = emptyList())

@Serializable data class RangeResult(@Serializable(with = Labels::class) val metric: Map<String, String> = emptyMap(), val values: JsonArray = JsonArray(emptyList()))
