package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.StoreCircuit
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.DeviceGroup
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.MemoryFull
import casa.nerds.lookout.kube.NodeResources
import casa.nerds.lookout.kube.PodAsks
import casa.nerds.lookout.kube.PodMetrics
import casa.nerds.lookout.kube.PodMetricsList
import casa.nerds.lookout.kube.PodShare
import casa.nerds.lookout.kube.PodsUse
import casa.nerds.lookout.kube.ResourceLine
import casa.nerds.lookout.kube.ResourceUse
import casa.nerds.lookout.kube.Waits
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.MetricsSource
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.metricsSource
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.machines.rememberMachineUse
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * What the pods of a page use now against what they ask for and may use: of one pod ([one]), or
 * of the [pods] of a workload together. A line per resource; a tap opens the same in words, with
 * the split by container and by pod. Without a source of metrics the lines tell what is asked
 * for, and with no pod running, what one asks for ([asks]). What the pods wait for and the [devices]
 * claimed come after them.
 */
@Composable
internal fun ResourcesSection(namespace: String, asks: PodAsks, pods: List<KubePod>, one: Boolean, devices: List<DeviceGroup>, navigate: (NavKey) -> Unit) {
  val running = remember(pods) { ResourceUse.running(pods) }
  val read = podsUse(namespace, running.map { it.metadata.name })
  val use = read?.value
  val lines = remember(asks, running, use) { ResourceUse.lines(asks, running, use) }
  val about =
    listOfNotNull(
        when {
          running.isEmpty() -> if (one) null else stringResource(R.string.res_per_pod)
          use == null -> if (one) null else pluralStringResource(R.plurals.res_pods, running.size, running.size)
          one -> stringResource(R.string.time_now)
          else -> pluralStringResource(R.plurals.res_pods_now, running.size, running.size)
        },
        if (use == null && read?.error != null) stringResource(R.string.res_use_unread) else null,
      )
      .joinToString(" \u00b7 ")
  ResourceCard(about, lines, { it.words(USAGE_WARN.toDouble()) }, devices, navigate, waitsOf = { open -> podWaits(namespace, running, ask = open) }) {
    if (asks.containers.size > 1) {
      Hairline()
      Split("containers", stringResource(R.string.res_by_container), "${asks.containers.size}") {
        if (asks.each.initCounted) Text(stringResource(R.string.label_res_init) + ": " + stringResource(R.string.res_init_counted), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        remember(asks, running, use, one) { ResourceUse.containers(asks, running.singleOrNull()?.metadata?.name?.takeIf { one }, use) }.forEach { (name, each) -> Share(name, each, null) }
      }
    }
    if (running.size > 1 && use != null) {
      val shares = remember(running, use) { ResourceUse.pods(running, use) }
      Hairline()
      Split("pods", stringResource(R.string.res_by_pod), shares.firstOrNull()?.let { tightest(it) } ?: "${running.size}") {
        shares.take(ObjectLists.CAP).forEach { share -> Share(share.pod, share.lines) { navigate(ObjectKey("Pod", namespace, share.pod)) } }
      }
    }
  }
}

/**
 * The Resources section of a page: a line for each of [lines], with [about] at the end of its
 * title, then one for each group of [devices]. A tap opens each with its bar over the whole width
 * and its [words], each device, which opens its claim, then [more].
 * [flagged] is what else needs a look and shows folded too. [waitsOf] gives what is waited for, once
 * the card is open or not: folded it takes a line from the share that is worth one. Without a line it says that nothing
 * is asked for.
 */
@Composable
internal fun ResourceCard(about: String, lines: List<ResourceLine>, words: (ResourceLine) -> Txt?, devices: List<DeviceGroup>, navigate: (NavKey) -> Unit, flagged: (@Composable () -> Unit)? = null, waitsOf: @Composable (Boolean) -> Waits? = { null }, more: @Composable ColumnScope.() -> Unit = {}) {
  var open by rememberSaveable("resources") { mutableStateOf(false) }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val fold = lines.isNotEmpty() || devices.isNotEmpty()
    SectionTitle(stringResource(R.string.res_title), if (fold) Modifier.clickable { open = !open } else Modifier) {
      if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (fold) FoldChevron(open, Modifier.padding(start = 4.dp))
    }
    if (!fold) {
      EmptyNote(stringResource(R.string.res_none))
      return@Column
    }
    val waits = waitsOf(open)
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
      if (!open) {
        Column(Modifier.clickable { open = true }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          lines.forEach { ShortLine(it) }
          if (waits?.told == true) ShortWaits(waits)
          devices.forEach { ShortDevices(it) }
          flagged?.invoke()
        }
      } else {
        Column(Modifier.padding(horizontal = 12.dp)) {
          lines.forEachIndexed { i, line ->
            if (i > 0) Hairline()
            FullLine(line, words(line))
          }
          if (waits != null) {
            if (lines.isNotEmpty()) Hairline()
            FullWaits(waits)
          }
          devices.forEachIndexed { i, group ->
            if (i > 0 || lines.isNotEmpty() || waits != null) Hairline()
            FullDevices(group, navigate)
          }
          more()
        }
      }
    }
  }
}

/** The pod closest to a limit, when it is near enough to matter. */
@Composable
private fun tightest(share: PodShare): String? {
  val line = share.fullest ?: return null
  val of = line.ofLimit?.takeIf { it >= USAGE_WARN } ?: return null
  return stringResource(if (line.resource == ContainerResources.CPU) R.string.res_tight_cpu else R.string.res_tight_memory, share.pod, (of * 100).toInt())
}

/** What a resource is called at the start of its line. */
@Composable
private fun label(resource: String): String =
  when (resource) {
    ContainerResources.CPU -> stringResource(R.string.res_cpu)
    ContainerResources.MEMORY -> stringResource(R.string.res_title_memory)
    ContainerResources.EPHEMERAL -> stringResource(R.string.res_title_ephemeral)
    NodeResources.PODS -> stringResource(R.string.label_pods)
    NodeResources.SWAP -> stringResource(R.string.machine_swap)
    NodeResources.DISK -> stringResource(R.string.machine_pods_disk)
    NodeResources.IMAGE_DISK -> stringResource(R.string.machine_image_disk)
    else -> resource
  }

/** A resource on one line: its name, its bar, and the use of the limit. */
@Composable
private fun ShortLine(line: ResourceLine) {
  Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    val fill = line.fill
    // The names of the lines with a bar share a width, so the bars start in one column.
    val named = if (fill != null) Modifier.width(NAME_WIDTH * LocalDensity.current.fontScale) else Modifier.weight(1f)
    Text(label(line.resource), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = named)
    if (fill != null) UseBar(line, fill, Modifier.weight(1f))
    if (line.look) HealthGlyph(Health.WARN, size = 10.dp)
    Text(line.short.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, modifier = if (fill != null) Modifier.weight(VALUE_WEIGHT) else Modifier)
  }
}

/** What is waited for the most on one line, with the share of the time as its bar. A disk that is slow is no trouble in itself: it stays in the color of a use. */
@Composable
private fun ShortWaits(waits: Waits) {
  Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(R.string.res_waits), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(NAME_WIDTH * LocalDensity.current.fontScale))
    ProgressBar({ (waits.most / 100).toFloat() }, Modifier.weight(1f).padding(vertical = 4.dp))
    Text(waits.said.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, modifier = Modifier.weight(VALUE_WEIGHT))
  }
}

/** The same over the whole width, with what it is a share of and what else is waited for. */
@Composable
private fun FullWaits(waits: Waits) {
  Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.res_waits), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
      Selectable { Text(waits.said.text(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
    }
    waits.words?.let {
      ProgressBar({ (waits.most / 100).toFloat() }, Modifier.padding(vertical = 4.dp))
      Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** The devices of a claim or of a driver on one line, with a bar where it is known how many of them are held. */
@Composable
private fun ShortDevices(group: DeviceGroup) {
  val held = group.held
  Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(group.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    if (group.look) HealthGlyph(Health.WARN, size = 10.dp)
    Text(if (held != null) "$held / ${group.of}" else group.short.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
  }
}

/** The devices of a claim or of a driver, each a row that opens the claim that holds it. */
@Composable
private fun FullDevices(group: DeviceGroup, navigate: (NavKey) -> Unit) {
  val held = group.held
  Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(group.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
      val count = group.devices.size
      // The devices are named under it.
      Text(if (held != null) "$held / ${group.of}" else if (count > 0) pluralStringResource(R.plurals.dra_devices, count, count) else group.short.text(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
    }
    if (held != null) ProgressBar({ held.toFloat() / group.of!!.coerceAtLeast(1) }, Modifier.padding(vertical = 4.dp))
    group.words?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val glyphs = group.devices.any { it.look }
    group.devices.take(DEVICES).forEach { device -> EntryRow(if (glyphs && !device.look) device.copy(ok = true) else device, glyphs, navigate) {} }
    val more = group.devices.size - DEVICES
    if (more > 0) Text(pluralStringResource(R.plurals.dra_more, more, more), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A resource with its bar over the whole width and what the bar shows in words. */
@Composable
internal fun FullLine(line: ResourceLine, words: Txt?) {
  Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(label(line.resource), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
      if (line.look) HealthGlyph(Health.WARN, size = 10.dp)
      Selectable { Text(line.value.text(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
    }
    line.fill?.let { UseBar(line, it) }
    words?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/** The use of [line], [fill] of the bar, with a dashed mark where the request stands. Amber close to a limit it can run out of. */
@Composable
private fun UseBar(line: ResourceLine, fill: Float, modifier: Modifier = Modifier) {
  val mark = line.mark
  val color = MaterialTheme.colorScheme.onSurface
  Box(
    modifier
      .drawWithContent {
        drawContent()
        if (mark != null) {
          val dash = MARK_DASH.toPx()
          val x = size.width * mark
          drawLine(color, Offset(x, 0f), Offset(x, size.height), MARK_WIDTH.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
        }
      }
      .padding(vertical = 4.dp)
  ) {
    ProgressBar({ fill }, warnFrom = (line.warnFrom?.toFloat() ?: USAGE_WARN).takeIf { line.runsOut })
  }
}

/** A part of the section that unfolds the split of its lines, [title] with what is worth knowing of it folded ([about]). */
@Composable
private fun Split(key: String, title: String, about: String, content: @Composable () -> Unit) {
  var open by rememberSaveable("resources-$key") { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("$title \u00b7 $about", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    FoldChevron(open)
  }
  if (open) Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** One container or one pod of a split, with its lines on one; a pod opens its page. */
@Composable
private fun Share(name: String, lines: List<ResourceLine>, onOpen: (() -> Unit)?) {
  Row((if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).fillMaxWidth().heightIn(min = if (onOpen != null) 48.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
      Text(ResourceUse.line(lines).text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (onOpen != null) OpensChevron()
  }
}

/** The container of [pods] that is not ready with its memory at its limit ([ResourceUse.full]), from the read of [ResourcesSection]; null without a source. */
@Composable
internal fun memoryFull(namespace: String, pods: List<KubePod>): MemoryFull? {
  val running = remember(pods) { ResourceUse.running(pods) }
  val use = podsUse(namespace, running.map { it.metadata.name })?.value
  return remember(running, use) { use?.let { ResourceUse.full(running, it) } }
}

/**
 * What the [running] pods of a page wait for, of several the one that waits the most: as all the
 * kubelets told it last, for Now, while that is recent. Without it the kubelet of a lone pod is asked
 * once a person wants the detail ([ask]): its answer holds every pod of the machine, too much for
 * each page that opens.
 */
@Composable
private fun podWaits(namespace: String, running: List<KubePod>, ask: Boolean): Waits? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val told = remember(cluster.key) { app.data(cluster).volumeUse }.last.collectAsStateWithLifecycle().value
  val known =
    remember(told, running) { told.value?.takeIf { System.currentTimeMillis() - told.fetchedAt < ClusterData.SLOW_POLL }?.let { use -> Waits.most(use.waits, namespace, running.map { it.metadata.name }) } }
  val pod = running.singleOrNull()
  if (known != null || !ask || pod == null) return known
  val node = pod.spec.nodeName ?: return null
  return rememberMachineUse(node)?.collectOnPage()?.value?.value?.pods?.get("$namespace/${pod.metadata.name}")?.waits
}

/**
 * What the containers of [pods] use now: from the metrics store, so it agrees with the charts of
 * the Metrics tab, else from metrics-server, which also stands in for a store that does not
 * answer or holds nothing of these pods. Null without a source, or without a pod to ask about.
 */
@Composable
private fun podsUse(namespace: String, pods: List<String>): Loaded<PodsUse>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val store = rememberMetricsStore()
  if (metricsSource() == MetricsSource.NONE || pods.isEmpty()) return null
  return rememberRead("pods-use|${store?.let(StoreCircuit::key)}|$namespace|${pods.sorted().joinToString(",")}") {
      val kube = kube()
      suspend fun served(): PodsUse {
        val path = "/apis/metrics.k8s.io/v1beta1/namespaces/$namespace/pods"
        val one = pods.singleOrNull() ?: return PodsUse.of(kube.get(path, PodMetricsList.serializer()).items)
        return try {
          PodsUse.of(listOf(kube.get("$path/$one", PodMetrics.serializer())))
        } catch (e: KubeApiException) {
          // A pod it has not sampled yet.
          if (e.code == 404) PodsUse(emptyMap()) else throw e
        }
      }
      if (store == null) return@rememberRead served()
      val stored =
        try {
          Result.success(
            app.integrations.metricsCircuit.call(StoreCircuit.key(store)) {
              val prom = Prom(kube, store)
              val matcher = Prom.podMatcher(pods)
              suspend fun ask(query: String) = prom.range(query, WINDOW, points = 5, timeoutMs = STORE_TIMEOUT)
              coroutineScope {
                val cpu = async { ask(Prom.cpuByContainer(namespace, matcher)) }
                val memory = async { ask(Prom.memoryByContainer(namespace, matcher)) }
                PodsUse.of(cpu.await(), memory.await())
              }
            }
          )
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Result.failure(e)
        }
      if (stored.getOrNull()?.byPod?.isNotEmpty() == true) return@rememberRead stored.getOrThrow()
      try {
        served()
      } catch (e: KubeApiException) {
        // Not served either: what the store said, or why it could not.
        stored.getOrThrow()
      }
    }
    ?.collectOnPage()
    ?.value
}

/** The names of the lines with a bar at the normal font: "Memory". */
private val NAME_WIDTH: Dp = 64.dp

/** The room of a value beside its bar, of 1. */
private const val VALUE_WEIGHT = 1.2f

/** The most devices of a group that are listed: a machine has 8 GPUs, a network driver many more. */
private const val DEVICES = 16

private val MARK_WIDTH = 2.dp
private val MARK_DASH = 3.dp

private val WINDOW: Duration = Duration.ofMinutes(5)

/** One part of a page: it gives the store up sooner than a chart does. */
private const val STORE_TIMEOUT = 8_000L
