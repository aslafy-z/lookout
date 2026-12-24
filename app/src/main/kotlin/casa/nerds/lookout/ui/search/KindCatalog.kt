package casa.nerds.lookout.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.theme.Mono

/** What a kind is for, in the order Browse lists them; [kinds] in the order they are looked for, the most opened first. */
internal enum class KindSection(@StringRes val title: Int, val kinds: List<String>) {
  WORKLOADS(R.string.browse_workloads, listOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "CronJob", "Job", "ReplicaSet", "HorizontalPodAutoscaler", "PodDisruptionBudget")),
  NETWORK(R.string.browse_network, listOf("Service", "Ingress", "Gateway", "HTTPRoute", "NetworkPolicy", "EndpointSlice", "IngressClass", "GatewayClass")),
  CONFIG(R.string.browse_config, listOf("ConfigMap", "Secret")),
  STORAGE(R.string.browse_storage, listOf("PersistentVolumeClaim", "PersistentVolume", "StorageClass", "VolumeSnapshot")),
  CLUSTER(R.string.browse_cluster, listOf("Node", "Namespace", "CustomResourceDefinition", "PriorityClass")),
  ACCESS(R.string.browse_access, listOf("ServiceAccount", "Role", "RoleBinding", "ClusterRole", "ClusterRoleBinding")),

  /** The kinds of integrations, by name. */
  OTHER(R.string.browse_other, emptyList());

  companion object {
    private val PLACED = entries.flatMap { it.kinds }.toSet()

    /** The [counts] of each section that has some: a kind of no section goes under [OTHER], so none is ever left out. */
    fun of(counts: List<Pair<String, Int>>): List<Pair<KindSection, List<Pair<String, Int>>>> {
      val by = counts.toMap()
      return entries
        .map { s -> s to if (s == OTHER) counts.filter { it.first !in PLACED }.sortedBy { it.first.lowercase() } else s.kinds.mapNotNull { k -> by[k]?.let { k to it } } }
        .filter { it.second.isNotEmpty() }
    }
  }
}

/** The words of a kind: a run of capitals is one (HTTPRoute is HTTP and Route). */
private val WORDS = Regex("[A-Z0-9]+(?![a-z])|[A-Z][a-z0-9]*|[a-z0-9]+")

/** [kind] as it is written, with places to break between its words, so a long one never breaks inside one. */
internal fun breakable(kind: String): String = WORDS.findAll(kind).joinToString("\u200B") { it.value }

/** The least width of a kind at font 1.0: two to a phone's width, more on a wider page. */
private val CELL = 160.dp

/** The kinds of one [section] with their counts; a tap lists a kind's objects ([onKind]). [failing] counts those with a problem. */
@Composable
internal fun KindRows(section: KindSection, counts: List<Pair<String, Int>>, failing: Map<String, Int>, onKind: (String) -> Unit) {
  Column {
    SectionTitle(stringResource(section.title))
    KindGrid(counts, failing, onKind)
  }
}

/** Kinds with their [counts] as flat rows side by side, those with a problem counted in red ([failing]); a tap gives the kind to [onKind]. */
@Composable
internal fun KindGrid(counts: List<Pair<String, Int>>, failing: Map<String, Int>, onKind: (String) -> Unit) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = (maxWidth / (CELL * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
    Column {
      counts.chunked(columns).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Bottom) {
          row.forEach { (kind, count) -> KindRow(kind, count, failing[kind] ?: 0, Modifier.weight(1f)) { onKind(kind) } }
          repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
  }
}

@Composable
private fun KindRow(kind: String, count: Int, failing: Int, modifier: Modifier, onClick: () -> Unit) {
  val said = listOfNotNull(kind, count.toString(), failing.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.browse_failing, it, it) }).joinToString(", ")
  Column(modifier.clickable(onClick = onClick).semantics { contentDescription = said }) {
    Row(Modifier.heightIn(min = 48.dp).padding(vertical = 4.dp).clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(breakable(kind), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      if (failing > 0) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          HealthGlyph(Health.FAIL, describe = false)
          Text(failing.toString(), fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
        }
      }
      Text(count.toString(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
  }
}

/** A row that opens something else than the objects of a kind: the screen of an integration, the kinds the cluster serves besides, the types of Talos. */
@Composable
internal fun MoreKindsRow(label: String, onClick: () -> Unit) {
  Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
    Row(Modifier.heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
  }
}
