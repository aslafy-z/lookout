package casa.nerds.lookout.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.Corners

/**
 * The shape of a page while it reads, in a pane of a large screen: header, headline and rows,
 * where a phone shows a spinner. Without [header], the page's own header is already drawn.
 */
@Composable
fun PageSkeleton(modifier: Modifier = Modifier, header: Boolean = true) {
  val bar = MaterialTheme.colorScheme.surfaceContainerHigh
  Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp)) {
    if (header) {
      Box(Modifier.size(220.dp, 24.dp).background(bar, Corners.inset))
      Spacer(Modifier.height(8.dp))
      Box(Modifier.size(120.dp, 12.dp).background(bar, Corners.inset))
      Spacer(Modifier.height(32.dp))
    }
    Box(Modifier.size(160.dp, 20.dp).background(bar, Corners.inset))
    repeat(4) {
      Spacer(Modifier.height(16.dp))
      Box(Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.surfaceContainer, Corners.card))
    }
  }
}

/**
 * The shape of a list while it has nothing to show yet, in a pane of a large screen: its title
 * and rows of a glyph and a name, narrower in a compact list. The pane is never blank at a cold
 * start or right after a cluster switch, while the page beside it shows [PageSkeleton].
 */
@Composable
fun ListSkeleton(modifier: Modifier = Modifier) {
  val compact = LocalPane.current.compact
  val bar = MaterialTheme.colorScheme.surfaceContainerHigh
  val side = if (compact) 12.dp else 16.dp
  Column(modifier.fillMaxSize().padding(horizontal = side, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    Box(Modifier.size(if (compact) 88.dp else 180.dp, if (compact) 16.dp else 24.dp).background(bar, Corners.inset))
    LIST_SKELETON_WIDTHS.forEach { width ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(12.dp).background(bar, Corners.pill))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Box(Modifier.fillMaxWidth(width).height(12.dp).background(bar, Corners.pill))
          if (!compact) Box(Modifier.width(120.dp).height(8.dp).background(bar, Corners.pill))
        }
      }
    }
  }
}

/** The lengths of the placeholder names, as a share of the row: uneven, as names are. */
private val LIST_SKELETON_WIDTHS = listOf(0.7f, 0.5f, 0.85f, 0.6f, 0.4f, 0.75f, 0.55f)
