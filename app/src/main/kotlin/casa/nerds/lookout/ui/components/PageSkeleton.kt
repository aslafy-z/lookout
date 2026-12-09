package casa.nerds.lookout.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
