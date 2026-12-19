package casa.nerds.lookout.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * Design study SR1 (where search lives, and a direct way to the kinds), on a design branch only.
 * The `design_search` extra picks the option:
 * - 0: main as it is (Search tab, field at its top, kinds as short-name chips that write a query);
 * - 1: a magnifier at the top right of Now, Machines and Events opens the Search tab, keyboard up;
 *   the empty page lists the kinds by category, full names, one tap to the list;
 * - 2: the tab becomes Resources (the catalog, no keyboard on arrival, the field over it); the
 *   magnifier at the top right of the other tabs opens it with the keyboard up;
 * - 3: no Search tab: three tabs, the magnifier at the top right opens Search as a page, the
 *   catalog on its empty page.
 */
object SearchDesign {
  var option by mutableStateOf("0")

  /** The magnifier at the top right of the other tabs. */
  val action get() = option in setOf("1", "2", "3")

  /** The empty page lists the kinds by category instead of the chips. */
  val catalog get() = option in setOf("1", "2", "3")

  /** The tab is named Resources and does not raise the keyboard on arrival. */
  val resources get() = option == "2"

  /** No Search tab in the bar: the magnifier is the way in. */
  val noTab get() = option == "3"

  /** Set by the magnifier: the next arrival on the tab raises the keyboard even when the tab alone would not. */
  var wantKeyboard by mutableStateOf(false)

  @StringRes fun label(tab: TopLevel): Int = if (tab == TopLevel.SEARCH && resources) R.string.tab_resources else tab.label

  fun icon(tab: TopLevel): Int = if (tab == TopLevel.SEARCH && resources) R.drawable.ic_kinds else tab.icon

  fun inBar(tab: TopLevel): Boolean = !(noTab && tab == TopLevel.SEARCH)
}

/** What the magnifier does: opens the Search tab (or page) with the keyboard up. */
val LocalOpenSearch = staticCompositionLocalOf<() -> Unit> { {} }

/** The magnifier at the top right of a tab's header, in the options that have one. */
@Composable
fun SearchAction(modifier: Modifier = Modifier) {
  if (!SearchDesign.action) return
  val open = LocalOpenSearch.current
  IconButton(onClick = {
    SearchDesign.wantKeyboard = true
    open()
  }, modifier = modifier) { Icon(painterResource(R.drawable.ic_search), contentDescription = stringResource(R.string.search_open)) }
}

private enum class Category(@StringRes val title: Int, val kinds: List<String>) {
  WORKLOADS(R.string.search_types_workloads, listOf("Deployment", "StatefulSet", "DaemonSet", "CronJob", "Job", "Pod", "HorizontalPodAutoscaler")),
  NETWORK(R.string.search_types_network, listOf("Service", "Ingress", "Gateway", "HTTPRoute", "NetworkPolicy", "EndpointSlice", "IngressClass")),
  CONFIG(R.string.search_types_config, listOf("ConfigMap", "Secret")),
  STORAGE(R.string.search_types_storage, listOf("PersistentVolumeClaim", "PersistentVolume", "StorageClass", "VolumeSnapshot")),
  CLUSTER(R.string.search_types_cluster, listOf("Node", "Namespace", "CustomResourceDefinition", "PriorityClass")),
  ACCESS(R.string.search_types_access, listOf("ServiceAccount", "Role", "RoleBinding", "ClusterRole", "ClusterRoleBinding")),
}

/** The words of a kind: a run of capitals is one word (HTTPRoute is HTTP Route). */
private val WORDS = Regex("[A-Z0-9]+(?![a-z])|[A-Z][a-z0-9]*|[a-z0-9]+")

/** The least width of a kind's cell at font 1.0: two to a phone's width, more on a wider page. */
private val CELL = 160.dp

/**
 * The kinds the index holds, by category, each a cell with its count that opens its list in one tap ([onKind]).
 * Kinds of no category (integrations, custom kinds the index holds) close the list, then the way to the
 * [other] kinds the cluster serves and to the Talos types.
 */
@Composable
fun KindCatalog(kinds: List<Pair<String, Int>>, other: Int, talos: Boolean, onKind: (String) -> Unit, onOther: () -> Unit, onTalos: () -> Unit) {
  val counts = kinds.toMap()
  val known = Category.entries.flatMap { it.kinds }.toSet()
  val groups = Category.entries.map { stringResource(it.title) to it.kinds.filter { k -> (counts[k] ?: 0) > 0 }.map { k -> k to counts.getValue(k) } }.toMutableList()
  groups += stringResource(R.string.search_types_other) to kinds.filter { it.first !in known && it.first != "ReplicaSet" }.sortedBy { it.first.lowercase() }
  Column {
    SectionTitle(stringResource(R.string.search_types))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val scale = LocalDensity.current.fontScale
      val columns = (maxWidth / (CELL * scale)).toInt().coerceIn(1, 4)
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.filter { it.second.isNotEmpty() }.forEach { (title, entries) ->
          Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
          entries.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              row.forEach { (kind, count) -> KindCell(kind, count, Modifier.weight(1f)) { onKind(kind) } }
              repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
          }
        }
        if (other > 0 || talos) Spacer(Modifier.size(8.dp))
        if (other > 0) LinkCell(stringResource(R.string.search_types_custom, other), onOther)
        if (talos) LinkCell(stringResource(R.string.search_types_talos), onTalos)
      }
    }
  }
}

@Composable
private fun KindCell(kind: String, count: Int, modifier: Modifier, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.heightIn(min = 48.dp)) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      // Its words apart, so a long kind breaks between them, never inside one.
      Text(WORDS.findAll(kind).joinToString(" ") { it.value }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      Text(count.toString(), fontFamily = Mono, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
    }
  }
}

@Composable
private fun LinkCell(label: String, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(20.dp))
    }
  }
}
