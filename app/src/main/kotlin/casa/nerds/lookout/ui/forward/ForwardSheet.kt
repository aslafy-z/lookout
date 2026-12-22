package casa.nerds.lookout.ui.forward

import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.Reading
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.ForwardReads
import casa.nerds.lookout.data.ForwardTarget
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.forward.PortForwardService
import casa.nerds.lookout.kube.ForwardPort
import casa.nerds.lookout.kube.ForwardPorts
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.theme.Mono
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import casa.nerds.lookout.ui.theme.Corners

/** The pod a forward goes to and the ports it offers; [pod] is null when no pod is ready to take it. */
private data class ForwardChoices(val pod: String?, val ports: List<ForwardPort>)

/** Whether a forward can be asked from the page of an object of [kind] with [pods] under it. */
fun forwardable(kind: String, group: String?, pods: List<KubePod>): Boolean = group.isNullOrEmpty() && kind == "Service" || pods.isNotEmpty()

/** Whether Forward port is seldom needed ([PageAction.menu]): on a Service's page it is the read the page is opened for. */
fun forwardInMenu(kind: String, group: String?): Boolean = !(group.isNullOrEmpty() && kind == "Service")

/** Whether a forward can start now: a Service finds its pod when asked, a pod or workload needs a container that runs. */
fun canForward(kind: String, group: String?, pods: List<KubePod>): Boolean = group.isNullOrEmpty() && kind == "Service" || pods.any { it.runningContainers.isNotEmpty() }

private fun KubePod.ready(): Boolean = status.phase == "Running" && metadata.deletionTimestamp == null && status.conditions.any { it.type == "Ready" && it.status == "True" }

/**
 * Reads what can be forwarded for the object [name] of [kind]: the ports of the pod itself, of
 * the first ready pod of [pods] for a workload, or of a Service led to a ready pod behind it.
 */
private suspend fun choices(data: ClusterData, kind: String, namespace: String, name: String, pods: List<KubePod>): ForwardChoices =
  data.call(Priority.USER) { kube ->
    val base = "/api/v1/namespaces/$namespace"
    if (kind == "Service") {
      val service = kube.raw("$base/services/$name")
      val behind = ForwardPorts.selector(service)?.let { selector -> (kube.raw("$base/pods?labelSelector=" + URLEncoder.encode(selector, "UTF-8"))["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject } }.orEmpty()
      val ports = ForwardPorts.ofService(service, behind)
      ForwardChoices(ports.firstOrNull()?.pod, ports)
    } else {
      val pod = if (kind == "Pod") name else pods.filter { it.ready() }.minByOrNull { it.metadata.name }?.metadata?.name
      ForwardChoices(pod, pod?.let { ForwardPorts.ofPod(kube.raw("$base/pods/$it")) }.orEmpty())
    }
  }

/**
 * Asks which port of the object [name] of [kind], a built-in kind or empty for any other, to forward, says what a forward opens, then
 * asks for the screen lock and starts it. A pod's port may also be typed: pods do not have to
 * declare theirs. Once started, the list of forwards opens in its place. [onDone] closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForwardSheet(kind: String, namespace: String, name: String, pods: List<KubePod>, onDone: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  var loaded by remember { mutableStateOf<ForwardChoices?>(null) }
  var picked by remember { mutableStateOf<ForwardPort?>(null) }
  var typed by remember { mutableStateOf<String?>(null) }
  var scheme by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  var notificationsAnswer by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
  val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationsAnswer?.complete(it) }

  LaunchedEffect(Unit) {
    try {
      val read = choices(app.data(cluster), kind, namespace, name, pods)
      loaded = read
      picked = read.ports.firstOrNull()
      scheme = picked?.scheme
      if (read.pod != null && read.ports.isEmpty() && kind != "Service") typed = ""
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      error = app.data(cluster).failure(e).told().resolve(context.resources)
    }
  }

  val choices = loaded
  val port = typed?.let { it.toIntOrNull()?.takeIf { number -> number in 1..65535 } } ?: picked?.port.takeIf { typed == null }
  val pod = choices?.pod
  val target = if (pod != null && port != null) ForwardTarget(namespace, pod, port, name.takeIf { kind == "Service" && typed == null }, picked?.servicePort.takeIf { kind == "Service" && typed == null }, scheme, WorkloadRef(kind, namespace, name).takeIf { kind in ForwardReads.FOLLOWED }) else null

  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(
      Modifier.dropsSelectionOnTapOutside().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      SheetTitle(stringResource(R.string.forward_title))
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Selectable { Text(name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
            Text(stringResource(R.string.write_target, namespace, app.clusters.nameOf(cluster)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          CopyButton(stringResource(R.string.copy_target_name)) { name }
        }
      }
      when {
        choices == null -> error?.let { ReadFailed(it) } ?: Reading(stringResource(R.string.forward_loading))
        pod == null -> Text(stringResource(R.string.forward_no_pod), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        else -> {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(choices.ports, key = { "${it.servicePort}-${it.port}-${it.name}" }) { choice ->
              FilterChip(
                selected = typed == null && picked == choice,
                onClick = {
                  picked = choice
                  typed = null
                  scheme = choice.scheme
                },
                label = { Text(portLabel(choice), fontFamily = Mono) },
              )
            }
            // A Service forwards the ports it has; a pod takes any, declared or not.
            if (kind != "Service") item(key = "other") { FilterChip(selected = typed != null, onClick = { if (typed == null) { typed = ""; scheme = null } }, label = { Text(stringResource(R.string.forward_other)) }) }
          }
          typed?.let { text ->
            InsetField(
              value = text,
              onValueChange = { typed = it },
              input = PortDigits,
              placeholder = stringResource(R.string.forward_other_hint),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
          }
          if (kind != "Pod" && port != null) {
            Selectable { Text(stringResource(R.string.forward_to_pod, pod, port), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
          Text(stringResource(R.string.forward_browser), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("http", "https").forEach { choice -> FilterChip(selected = scheme == choice, onClick = { scheme = choice }, label = { Text(choice, fontFamily = Mono) }) }
            FilterChip(selected = scheme == null, onClick = { scheme = null }, label = { Text(stringResource(R.string.forward_browser_none)) })
          }
        }
      }
      Text(stringResource(R.string.forward_warning), style = MaterialTheme.typography.bodyMedium)
      // A failed read of the ports is told in their place; this is the answer of a start.
      if (choices != null) error?.let { Selectable { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      val title = stringResource(R.string.forward_title)
      Button(
        enabled = !busy && target != null,
        onClick = {
          val to = target ?: return@Button
          busy = true
          error = null
          scope.launch {
            try {
              // The notification is how a forward is seen and stopped from outside the app; refused, the forward still runs and shows in the list.
              // Asked before the unlock: the proof is good for a minute, and a person may take longer to answer.
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                val answer = CompletableDeferred<Boolean>()
                notificationsAnswer = answer
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                answer.await()
              }
              val proof = requireUnlock(context, title, "$namespace/${to.pod}:${to.port}", cluster)
              withContext(Dispatchers.IO) { app.data(cluster).forwards.start(app.forwards, to, proof) }
              PortForwardService.start(context)
              ForwardsList.open.value = true
              onDone()
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              error = e.message ?: e::class.simpleName
            } finally {
              busy = false
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(R.string.forward_unlock_start))
      }
      TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/** A port as its chip names it: the Service's port and where it leads, or the pod's port, with its name. */
@Composable
private fun portLabel(port: ForwardPort): String {
  val number = if (port.servicePort != null && port.servicePort != port.port) stringResource(R.string.forward_port_leads, port.servicePort, port.port) else port.port.toString()
  return port.name?.let { "$it $number" } ?: number
}

/** Takes the digits of what is typed or pasted, five at most, as a port has. */
private val PortDigits = InputTransformation {
  val digits = asCharSequence().filter(Char::isDigit).take(5)
  if (!digits.contentEquals(asCharSequence())) replace(0, length, digits)
}
