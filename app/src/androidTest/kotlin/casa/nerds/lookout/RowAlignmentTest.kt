package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.objects.EndpointRow
import casa.nerds.lookout.ui.objects.QuotaRow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Where one line sits in a row its minimum height or a 48 dp button makes taller, and where
 * wrapped words start. The font scale here grows text linearly, where a device grows large text
 * less: the places checked are the same.
 */
class RowAlignmentTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val address = "10.244.1.17:8080"
  private val short = "Not read: timed out"
  private val long = "Not read: the kubelet of every node that mounts this claim did not answer within 10 seconds"

  /** Draws [content] [width] wide at [fontScale]; returns the line height of [style]. */
  private fun show(width: Dp = 360.dp, fontScale: Float = 1f, style: @Composable () -> TextStyle, content: @Composable () -> Unit): Dp {
    var line = 0.dp
    rule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        LookoutTheme(dark = true) {
          line = with(LocalDensity.current) { style().lineHeight.toDp() }
          Box(Modifier.width(width).testTag("host")) { content() }
        }
      }
    }
    return line
  }

  private fun bounds(tag: String): DpRect = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

  private fun words(text: String): DpRect = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()

  private fun glyph(label: String): DpRect = rule.onNodeWithContentDescription(label, useUnmergedTree = true).getUnclippedBoundsInRoot()

  private val DpRect.middle: Dp get() = (top + bottom) / 2

  private fun assertNear(expected: Dp, actual: Dp, what: String, within: Dp = 1.dp) = assertEquals(what, expected.value, actual.value, within.value)

  private fun anAddressAloneSitsMidway(fontScale: Float) {
    val line = show(fontScale = fontScale, style = { MaterialTheme.typography.bodyMedium }) { EndpointRow(Endpoint(address, ready = true, pod = null), "media") {} }
    val row = bounds("host")
    val text = words(address)
    assertTrue("one line", text.bottom - text.top < line * 1.5f)
    assertTrue("a 48 dp row", row.bottom - row.top >= 48.dp - 0.5.dp)
    assertNear(row.middle, text.middle, "the address in the middle of the row")
    assertNear(text.middle, glyph("Healthy").middle, "the glyph on the address")
  }

  @Test fun anAddressWithoutAPodSitsMidwayInItsRow() = anAddressAloneSitsMidway(1f)

  // Up to about 1.4 the line still leaves room in the 48 dp row; past it the row grows with the line.
  @Test fun anAddressWithoutAPodSitsMidwayAtALargerFontSize() = anAddressAloneSitsMidway(1.3f)

  @Test
  fun anAddressUnderItsPodKeepsTheGlyphByThePod() {
    show(style = { MaterialTheme.typography.bodyMedium }) { EndpointRow(Endpoint(address, ready = false, pod = "web-7d9f-x2k4p"), "media") {} }
    val row = bounds("host")
    val name = words("web-7d9f-x2k4p")
    assertTrue("the pod on the first line", name.top - row.top < 12.dp)
    assertNear(name.middle, glyph("Warning").middle, "the glyph on the pod's line", within = 1.5.dp)
  }

  private fun oneFailureLineSitsBesideRetry(fontScale: Float) {
    val line = show(fontScale = fontScale, style = { MaterialTheme.typography.bodySmall }) { ReadFailed(short, onRetry = {}) }
    val text = words(short)
    val retry = words("Retry")
    assertTrue("one line", text.bottom - text.top < line * 1.5f)
    assertNear(retry.middle, text.middle, "the line level with Retry")
    assertNear(text.middle, glyph("Warning").middle, "the glyph on the line")
  }

  @Test fun oneLineOfAFailedReadSitsLevelWithRetry() = oneFailureLineSitsBesideRetry(1f)

  @Test fun oneLineOfAFailedReadSitsLevelWithRetryAtTwiceTheFontSize() = oneFailureLineSitsBesideRetry(2f)

  @Test
  fun wrappedWordsOfAFailedReadKeepTheGlyphOnTheirFirstLineAndRetryBesideThem() {
    val line = show(width = 240.dp, style = { MaterialTheme.typography.bodySmall }) { ReadFailed(long, cause = "dial tcp 10.0.0.4:10250: i/o timeout", onRetry = {}) }
    val host = bounds("host")
    val text = words(long)
    assertTrue("the words wrap past three lines", text.bottom - text.top >= line * 3 - 0.5.dp)
    assertNear(host.top, text.top, "the words at the top")
    assertNear(text.middle, words("Retry").middle, "Retry beside the words")
    assertNear(text.top + line / 2, glyph("Warning").middle, "the glyph on the first line")
    assertTrue("Details under the words", words("Details").top >= text.bottom - 0.5.dp)
  }

  @Test
  fun aQuotaHasItsUseBesideItsNameThenUnderItAtALargeFont() {
    val scale = mutableFloatStateOf(1f)
    rule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, scale.floatValue)) {
        LookoutTheme(dark = true) { Box(Modifier.width(328.dp)) { QuotaRow(QuotaUse("compute", "persistentvolumeclaims", "8", "10", 0.8f), named = false) } }
      }
    }
    assertNear(words("persistentvolumeclaims").middle, words("8 used of 10").middle, "the use on the line of the name", within = 2.dp)
    rule.runOnIdle { scale.floatValue = 1.6f }
    val name = words("persistentvolumeclaims")
    val use = words("8 used of 10")
    assertTrue("the use under the name", use.top >= name.bottom - 1.dp)
    assertTrue("the name on one line", name.bottom - name.top < (use.bottom - use.top) * 1.8f)
  }
}
