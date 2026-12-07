package casa.nerds.lookout.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import casa.nerds.lookout.R

/**
 * A list on the left, [listWidth] wide, and what it opened on the right, as [twoPanes] places
 * them. With a null [listWidth] (no room, [hasRoomForTwoPanes]) every screen shows alone.
 * Each entry carries its [Pane] in its metadata ([withPane]).
 */
class ListDetailSceneStrategy(private val listWidth: Dp?) : SceneStrategy<NavKey> {
  override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
    val width = listWidth ?: return null
    val panes = twoPanes(entries.map { Slot(it.metadata[PANE] as? Pane ?: Pane.DETAIL, it.contentKey) }) { it.pane } ?: return null
    return ListDetailScene(entries[panes.list], panes.detail?.let(entries::get), entries.dropLast(1), width)
  }

  /** What [twoPanes] compares: two entries of the same content are the same screen. */
  private data class Slot(val pane: Pane, val content: Any)

  companion object {
    private const val PANE = "casa.nerds.lookout.pane"

    /** [entry], the screen of [key], with the pane [paneOf] gives it in its metadata. */
    fun withPane(key: NavKey, entry: NavEntry<NavKey>): NavEntry<NavKey> = NavEntry(key, entry.contentKey, entry.metadata + (PANE to paneOf(key))) { entry.Content() }
  }
}

/**
 * [list] and, beside it, [detail]. The scene is the list's: what opens beside it changes in
 * place, and the page turns only when another list takes the left pane.
 */
private data class ListDetailScene(
  val list: NavEntry<NavKey>,
  val detail: NavEntry<NavKey>?,
  override val previousEntries: List<NavEntry<NavKey>>,
  val listWidth: Dp,
) : Scene<NavKey> {
  override val key: Any = ListDetailScene::class to list.contentKey
  override val entries: List<NavEntry<NavKey>> = listOfNotNull(list, detail)
  override val content: @Composable () -> Unit = {
    Row(Modifier.fillMaxSize()) {
      Box(Modifier.width(listWidth).fillMaxHeight()) { list.Content() }
      VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { if (detail != null) detail.Content() else NothingOpen() }
    }
  }
}

/** The right pane before anything is opened. */
@Composable
private fun NothingOpen() {
  Text(stringResource(R.string.pane_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
