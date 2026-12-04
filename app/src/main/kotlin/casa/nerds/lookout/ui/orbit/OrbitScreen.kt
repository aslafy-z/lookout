package casa.nerds.lookout.ui.orbit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.MachinesKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SitesKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.rememberLoad
import casa.nerds.lookout.ui.theme.LookoutColors
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.delay

private data class OrbitData(val cluster: String, val nodes: List<OrbitNode>, val ips: Map<String, String?>, val podsByNode: Map<String, List<KubePod>>, val unscheduled: List<KubePod>)

private fun stateOf(p: KubePod): DotState =
  when {
    p.problem != null -> DotState.FAIL
    p.status.phase == "Pending" -> DotState.PENDING
    p.status.phase == "Running" && p.status.containerStatuses.any { !it.ready } -> DotState.WARN
    else -> DotState.OK
  }

/** The cluster drawn as an orrery: control planes at the center, machines on an orbit. */
@Composable
fun OrbitScreen(navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm =
    rememberLoad("orbit") {
      val (cluster, client) = app.currentKube() ?: error("Import a kubeconfig in Fleet to see the cluster map.")
      val nodes = client.listNodes().items
      val pods = client.listPods().items.filter { it.status.phase != "Succeeded" }
      val byNode = pods.filter { it.spec.nodeName != null }.groupBy { it.spec.nodeName!! }
      OrbitData(
        cluster.context,
        nodes.map { n ->
          OrbitNode(n.metadata.name, n.isControlPlane, n.isReady, n.metadata.labels["topology.kubernetes.io/zone"], byNode[n.metadata.name].orEmpty().map(::stateOf).sortedBy { it.ordinal })
        },
        nodes.associate { it.metadata.name to it.internalIp },
        byNode,
        pods.filter { it.spec.nodeName == null },
      )
    }
  LaunchedEffect(Unit) {
    while (true) {
      delay(30_000)
      vm.refresh()
    }
  }
  var selected by rememberSaveable { mutableStateOf<String?>(null) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.tab_orbit), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
      TextButton(onClick = { navigate(SitesKey) }) { Text(stringResource(R.string.sites_title)) }
      TextButton(onClick = { navigate(MachinesKey) }) { Text(stringResource(R.string.machines_title)) }
    }
    LoadContent(vm) { d ->
      Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(
          stringResource(R.string.orbit_subtitle, d.cluster, d.podsByNode.values.sumOf { it.size } + d.unscheduled.size, d.nodes.size),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 20.dp),
        )
        OrbitMap(d, selected) { selected = if (selected == it) null else it }
        Text(stringResource(R.string.orbit_hint), style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(horizontal = 20.dp))
        val node = d.nodes.firstOrNull { it.name == selected }
        if (node != null) Selection(node, d, navigate)
      }
    }
  }
}

@Composable
private fun OrbitMap(d: OrbitData, selected: String?, onSelect: (String) -> Unit) {
  val colors = LookoutTheme.colors
  val scheme = MaterialTheme.colorScheme
  val measurer = rememberTextMeasurer()
  val dot = with(LocalDensity.current) { 7.dp.toPx() }
  val label = TextStyle(fontFamily = Mono, fontSize = 11.sp, color = scheme.onSurface)
  val failing = d.podsByNode.values.flatten().count { it.problem != null }
  BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).padding(12.dp)) {
    val w = with(LocalDensity.current) { maxWidth.toPx() }
    val layout = remember(d, w) { OrbitLayout.layout(d.nodes, d.unscheduled.size, w, w, dot) }
    Canvas(
      Modifier.fillMaxSize()
        .pointerInput(layout) { detectTapGestures { p -> OrbitLayout.hit(layout, p.x, p.y)?.let { onSelect(it.node.name) } } }
        .semantics { contentDescription = "Cluster map: ${d.nodes.size} machines, $failing failing pods, ${d.unscheduled.size} unscheduled. Tap a machine for its pods." }
    ) {
      if (layout.orbitRadius > 0) {
        drawCircle(scheme.outlineVariant, layout.orbitRadius, Offset(size.width / 2, size.height / 2), style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 12f))))
      }
      layout.nodes.forEach { n ->
        if (n.node.name == selected) drawCircle(scheme.primary.copy(alpha = 0.10f), n.radius, Offset(n.x, n.y))
        val core = dot * 4
        if (n.node.controlPlane) drawCircle(colors.machine, core, Offset(n.x, n.y))
        else {
          drawCircle(scheme.surfaceContainerHighest, core, Offset(n.x, n.y))
          drawCircle(if (n.node.ready) scheme.onSurface else colors.healthWarn, core, Offset(n.x, n.y), style = Stroke(2f))
        }
        n.dots.forEachIndexed { i, (x, y) -> drawDot(colors, n.node.pods[i], x, y, dot) }
        val text = measurer.measure(n.node.name, label)
        drawText(text, topLeft = Offset((n.x - text.size.width / 2).coerceIn(0f, size.width - text.size.width), (n.y + n.radius).coerceAtMost(size.height - text.size.height)))
      }
      layout.drifting.forEach { (x, y) -> drawDot(colors, DotState.PENDING, x, y, dot * 1.3f) }
    }
  }
}

private fun DrawScope.drawDot(colors: LookoutColors, state: DotState, x: Float, y: Float, r: Float) {
  when (state) {
    DotState.OK -> drawCircle(colors.healthOk, r, Offset(x, y))
    DotState.PENDING -> drawCircle(colors.healthPending, r, Offset(x, y), style = Stroke(r * 0.5f))
    DotState.WARN ->
      drawPath(Path().apply { moveTo(x, y - r * 1.6f); lineTo(x + r * 1.5f, y + r); lineTo(x - r * 1.5f, y + r); close() }, colors.healthWarn)
    DotState.FAIL ->
      drawPath(Path().apply { moveTo(x, y - r * 1.8f); lineTo(x + r * 1.8f, y); lineTo(x, y + r * 1.8f); lineTo(x - r * 1.8f, y); close() }, colors.healthFail)
  }
}

@Composable
private fun Selection(node: OrbitNode, d: OrbitData, navigate: (NavKey) -> Unit) {
  val pods = d.podsByNode[node.name].orEmpty()
  val troubled = pods.filter { stateOf(it) != DotState.OK }
  Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(node.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = LookoutTheme.colors.onMachineContainer)
          Text(
            stringResource(R.string.orbit_selection, pods.size, troubled.size) + (node.zone?.let { " · $it" } ?: "") + if (!node.ready) " · NotReady" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        TextButton(onClick = { navigate(MachineKey(d.ips[node.name], node.name)) }) { Text(stringResource(R.string.orbit_machine)) }
      }
      troubled.take(8).forEach { p ->
        Surface(onClick = { navigate(ObjectKey("Pod", p.metadata.namespace, p.metadata.name)) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HealthGlyph(if (p.problem != null) Health.FAIL else if (p.status.phase == "Pending") Health.PENDING else Health.WARN)
            Text(p.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1)
            Text(p.problem ?: p.status.phase.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    }
  }
}
