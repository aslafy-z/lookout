package casa.nerds.lookout.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindLabel
import casa.nerds.lookout.ui.theme.Corners

/** The line between two rows of a flat list. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
  HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * A list as one flat surface: each of [items] is a [row] on the page itself, a hairline between
 * two of them, and no card around any.
 */
@Composable
fun <T> FlatRows(items: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
  Column(modifier) {
    items.forEachIndexed { i, item ->
      if (i > 0) Hairline()
      row(item)
    }
  }
}

/**
 * A row of a list that opens what it names, as Search lists objects: flat on the page, at least
 * 48 dp high, a pressed shape when tapped. [leading] is a [KindColumn] or a health glyph,
 * [content] the name and the line under it, [trailing] what acts on the row alone (a copy menu,
 * Show). A row that names nothing to open passes [enabled] false and takes no tap. A row whose
 * lines can unfold passes [Alignment.Top], so its glyph stays by its name. The row whose page
 * shows in the pane beside the list is [selected].
 */
@Composable
fun ListRow(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  selected: Boolean = false,
  verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
  leading: (@Composable () -> Unit)? = null,
  trailing: (@Composable RowScope.() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  // The mark fills the row's whole box, square, under the press of its shape.
  val mark = if (selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = Corners.card,
    color = if (selected) Color.Transparent else MaterialTheme.colorScheme.surface,
    contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
    modifier = modifier.fillMaxWidth().then(mark).heightIn(min = 48.dp),
  ) {
    Row(Modifier.padding(start = 8.dp, end = if (trailing != null) 0.dp else 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = verticalAlignment, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      leading?.invoke()
      Column(Modifier.weight(1f), content = content)
      trailing?.invoke(this)
    }
  }
}

/**
 * The kind column of a [ListRow] naming an object: [kind] as [KindLabel] writes it, read in full by
 * a screen reader.
 */
@Composable
fun KindColumn(kind: String) {
  KindColumn(KindLabel.of(kind), Modifier.semantics { contentDescription = kind })
}

/**
 * The first column of a [ListRow] whose rows are of several kinds: [label] on at most two lines,
 * in a width of [KIND_COLUMN] times the label's font size, so the [KindLabel.LETTERS] letters of a
 * line fit at any font scale and the names of a list start in one column. The width follows the
 * label's own size: Android scales a large size less than a small one, so a width in sp would not.
 */
@Composable
fun KindColumn(label: String, modifier: Modifier = Modifier) {
  val style = MaterialTheme.typography.labelMedium
  val width = with(LocalDensity.current) { style.fontSize.toDp() } * KIND_COLUMN
  Text(label, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = KindLabel.LINES, overflow = TextOverflow.Ellipsis, modifier = modifier.width(width))
}

/** Font sizes of `labelMedium` that hold a line of [KindLabel.LETTERS] lowercase letters, the widest ("download") with room to spare. */
private const val KIND_COLUMN = 5f

/** A [SwitchRow] whose second line is the plain sentence [supporting]. */
@Composable
fun SwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  supporting: String? = null,
  enabled: Boolean = true,
  titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
  inset: Boolean = true,
) {
  SwitchRow(title, checked, onCheckedChange, modifier, enabled, titleStyle, inset, supportingContent = supporting?.let { { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } })
}

/**
 * A setting turned on and off: [title], an optional second line, and a switch at the end.
 *
 * The whole row is the switch, so a tap on its title or its line turns it too, and a screen
 * reader reads it as one switch named by its text. A row that also opens a page passes [onOpen]:
 * a tap on the row opens it, behind a chevron, and the switch keeps its own tap target, named
 * [title].
 *
 * [inset] keeps 4 dp at each side for the pressed shape, on a page whose rows pad 12; a row in a
 * sheet passes false to line up with the sheet's gutter.
 */
@Composable
fun SwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
  inset: Boolean = true,
  onOpen: (() -> Unit)? = null,
  openLabel: String? = null,
  supportingContent: (@Composable () -> Unit)?,
) {
  val target =
    if (onOpen != null) Modifier.clickable(onClickLabel = openLabel, onClick = onOpen)
    else Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
  // A switch of its own takes a 48 dp target: less padding keeps the row as high as the others.
  Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Corners.inset).then(target).padding(horizontal = if (inset) 4.dp else 0.dp, vertical = if (onOpen != null) 4.dp else 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = titleStyle)
      supportingContent?.invoke()
    }
    if (onOpen != null) {
      // Before the switch, so the switches of a list stay in one column.
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
    } else {
      Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
  }
}
