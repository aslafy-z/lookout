package casa.nerds.lookout.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.LookoutTheme

/**
 * How much of what is drawn here waits to be read again: 1 while it is only known from before, 0
 * once it was read, between the two as it fades. Its text keeps its words, on a skeleton
 * ([CheckedText]), and its state its place, without a color ([checkedColor]).
 */
val LocalChecked = compositionLocalOf { 0f }

/** Where the sheen of the skeletons is, from 0 to 1 across the window: one for the page, so it runs over all of them together. */
private val LocalSheen = compositionLocalOf<State<Float>?> { null }

/** Runs the sheen under [content] while [running]. With the animations of the device off, the skeletons stand still. */
@Composable
fun Sheen(running: Boolean, content: @Composable () -> Unit) {
  val sheen = if (running) rememberInfiniteTransition(label = "sheen").animateFloat(0f, 1f, infiniteRepeatable(tween(SHEEN_MS, easing = LinearEasing)), label = "sheen") else null
  CompositionLocalProvider(LocalSheen provides sheen, content = content)
}

/** [color] once what it tells was read, the second text color until then. */
@Composable
fun checkedColor(color: Color): Color = LocalChecked.current.let { if (it == 0f) color else lerp(color, MaterialTheme.colorScheme.onSurfaceVariant, it) }

/** A text that stands on a skeleton while it waits to be read again ([LocalChecked]), a bar behind each of its lines. */
@Composable
fun CheckedText(
  text: String,
  modifier: Modifier = Modifier,
  style: TextStyle,
  color: Color = Color.Unspecified,
  fontFamily: FontFamily? = null,
  maxLines: Int = Int.MAX_VALUE,
  softWrap: Boolean = true,
  overflow: TextOverflow = TextOverflow.Clip,
) {
  val skeleton = rememberSkeleton()
  Text(text, modifier.then(skeleton.behind()), style = style, color = color, fontFamily = fontFamily, maxLines = maxLines, softWrap = softWrap, overflow = overflow, onTextLayout = { skeleton.lines = it })
}

@Composable
fun rememberSkeleton(): TextSkeleton = remember { TextSkeleton() }

/** The skeleton of one text: its [lines] as laid out, and where it stands, which the sheen is drawn from. */
class TextSkeleton {
  var lines: TextLayoutResult? by mutableStateOf(null)
  private var place: LayoutCoordinates? = null

  @Composable
  fun behind(): Modifier {
    val much = LocalChecked.current
    if (much == 0f) return Modifier
    val bar = MaterialTheme.colorScheme.surfaceContainerHighest
    val light = LookoutTheme.colors.sheen
    val sheen = LocalSheen.current
    return Modifier.onPlaced { place = it }.drawBehind {
      val laid = lines ?: return@drawBehind
      val band = SHEEN.toPx()
      val at = place?.takeIf { it.isAttached }?.positionInWindow() ?: Offset.Zero
      // The middle of the band in this text: it crosses a phone's width and comes in from outside of it.
      val middle = (sheen?.value ?: 0f) * (SPAN.toPx() + 2 * band) - band - at.x - at.y * SLANT
      val brush = if (sheen == null) null else Brush.linearGradient(listOf(bar, light, bar), start = Offset(middle - band, 0f), end = Offset(middle + band, 2 * band * SLANT))
      val over = OVER.toPx()
      for (i in 0 until laid.lineCount) {
        val left = laid.getLineLeft(i)
        val width = laid.getLineRight(i) - left
        if (width <= 0f) continue
        val top = laid.getLineTop(i) + INSET.toPx()
        val place = Offset(left - over, top)
        val size = Size(width + 2 * over, laid.getLineBottom(i) - INSET.toPx() - top)
        val round = CornerRadius(over)
        if (brush == null) drawRoundRect(bar, place, size, round, alpha = much) else drawRoundRect(brush, place, size, round, alpha = much)
      }
    }
  }
}

private const val SHEEN_MS = 1_400

/** Half the width of the band of light, and how far it runs: past a tall phone's corner, since it slants. */
private val SHEEN = 96.dp
private val SPAN = 720.dp
private const val SLANT = 0.35f

/** How far a bar stands out of its text at the sides, and in from the line above and below. */
private val OVER = 4.dp
private val INSET = 1.dp
