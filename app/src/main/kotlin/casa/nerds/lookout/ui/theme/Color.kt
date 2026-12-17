package casa.nerds.lookout.ui.theme

import androidx.compose.ui.graphics.Color

/** Every color of one theme; [colorScheme] and [lookoutColors] map it to roles. */
internal class Palette(
  val dark: Boolean,
  // Surfaces, from the page to the highest tonal elevation.
  val background: Color,
  val surfaceLowest: Color,
  val surfaceLow: Color,
  val surfaceMid: Color,
  val surfaceHigh: Color,
  val hairline: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textTertiary: Color,
  // Layer hues carry meaning (Kubernetes vs machine), so Dynamic Color never replaces them.
  val kube: Color,
  val onKube: Color,
  val kubeContainer: Color,
  val onKubeContainer: Color,
  val machine: Color,
  val onMachine: Color,
  // Health colors pair with a shape (circle, triangle, diamond, hollow circle) so a state never depends on hue alone.
  val healthOk: Color,
  val healthWarn: Color,
  val healthFail: Color,
  val onHealthFail: Color,
  // The warn and fail shapes: a glyph needs 3:1, not the 4.5:1 of text, so it can be brighter than the text color.
  val glyphWarn: Color,
  val glyphFail: Color,
  // The shape of "as expected": a gray dot, so a list of healthy rows shows no hue.
  val glyphOk: Color,
  // What is used of something, as a bar or a line of a chart, and the second line of a chart.
  val usage: Color,
  val usageSoft: Color,
  // Fill and text of an added line in the diff of a change, beside the fail pair for a removed one.
  val healthOkContainer: Color,
  val onHealthOkContainer: Color,
  // Fill and label of a status pill.
  val healthWarnContainer: Color,
  val onHealthWarnContainer: Color,
  val healthFailContainer: Color,
  val onHealthFailContainer: Color,
  /**
   * Tells series apart (pods in merged logs, containers in a pod's log) without borrowing a
   * health meaning, in an order that keeps the first ones furthest apart: blue, olive, magenta,
   * teal-green, violet, plum.
   */
  val series: List<Color>,
  /** The green a log line or the shell asks for (ANSI green). */
  val ansiGreen: Color,
) {
  /**
   * The fills of the cluster colors ([casa.nerds.lookout.store.ClusterColor], in its order): one
   * per color for both themes, so a cluster looks the same in either. Each holds white text at
   * 4.98:1 or more and stands 3.82:1 from the dark page and 4.64:1 from the light one, so a 3 dp
   * line of it reads on either page without a second shade.
   */
  val clusterFills: List<Color>
    get() = CLUSTER_FILLS
}

/** Red, orange, green, blue, violet, magenta: the same lightness, white text at 4.98:1 or more on each. */
private val CLUSTER_FILLS = listOf(Color(0xFFD62A1D), Color(0xFFC04A00), Color(0xFF007F63), Color(0xFF3269DE), Color(0xFF8A54CB), Color(0xFFD21D7E))

internal val DarkPalette =
  Palette(
    dark = true,
    background = Color(0xFF0E1012),
    surfaceLowest = Color(0xFF0E1012),
    surfaceLow = Color(0xFF16191C),
    surfaceMid = Color(0xFF1D2125),
    surfaceHigh = Color(0xFF262B30),
    hairline = Color(0xFF2F353B),
    textPrimary = Color(0xFFECEEF0),
    textSecondary = Color(0xFFA3ABB3),
    textTertiary = Color(0xFF8A939C),
    kube = Color(0xFF8AB4FF),
    onKube = Color(0xFF0B1B33),
    kubeContainer = Color(0xFF2B3A55),
    onKubeContainer = Color(0xFFDCE7FF),
    machine = Color(0xFFB69CFF),
    onMachine = Color(0xFF1E1433),
    healthOk = Color(0xFF5EC2D8),
    healthWarn = Color(0xFFF2B544),
    healthFail = Color(0xFFFF6B5E),
    onHealthFail = Color(0xFF2A1206),
    glyphWarn = Color(0xFFF2B544),
    glyphFail = Color(0xFFFF6B5E),
    glyphOk = Color(0xFF808991),
    usage = Color(0xFFAEB6BE),
    usageSoft = Color(0xFF6B747D),
    healthOkContainer = Color(0xFF13303A),
    onHealthOkContainer = Color(0xFFA8E3F0),
    healthWarnContainer = Color(0xFF3A2E14),
    onHealthWarnContainer = Color(0xFFFFE0A3),
    healthFailContainer = Color(0xFF3A2018),
    onHealthFailContainer = Color(0xFFFFD6C5),
    series = listOf(Color(0xFF8AB4FF), Color(0xFFD8D860), Color(0xFFF878B0), Color(0xFF90E0A0), Color(0xFFC0A0FF), Color(0xFFF0C0F8)),
    ansiGreen = Color(0xFFA8D88A),
  )

internal val LightPalette =
  Palette(
    dark = false,
    background = Color(0xFFF6F7F9),
    surfaceLowest = Color(0xFFFFFFFF),
    surfaceLow = Color(0xFFECEEF1),
    surfaceMid = Color(0xFFE4E7EB),
    surfaceHigh = Color(0xFFDBDFE4),
    hairline = Color(0xFFCDD2D8),
    textPrimary = Color(0xFF16191C),
    textSecondary = Color(0xFF454C54),
    textTertiary = Color(0xFF59616A),
    kube = Color(0xFF1F52C0),
    onKube = Color(0xFFFFFFFF),
    kubeContainer = Color(0xFFDCE7FF),
    onKubeContainer = Color(0xFF0B1B33),
    machine = Color(0xFF5F3DC4),
    onMachine = Color(0xFFFFFFFF),
    healthOk = Color(0xFF0A6577),
    healthWarn = Color(0xFF7A4D00),
    healthFail = Color(0xFFB42318),
    onHealthFail = Color(0xFFFFFFFF),
    glyphWarn = Color(0xFFB36F00),
    glyphFail = Color(0xFFD92D20),
    glyphOk = Color(0xFF6B747D),
    usage = Color(0xFF4F5760),
    usageSoft = Color(0xFF7A838C),
    healthOkContainer = Color(0xFFCFEDF4),
    onHealthOkContainer = Color(0xFF07434F),
    healthWarnContainer = Color(0xFFFAE4B4),
    onHealthWarnContainer = Color(0xFF523400),
    healthFailContainer = Color(0xFFFFDACB),
    onHealthFailContainer = Color(0xFF5C1A00),
    // Olive and teal-green a step darker than drawn in the study, for 4.5:1 on an error line's wash.
    series = listOf(Color(0xFF1F52C0), Color(0xFF5A6800), Color(0xFFB0186A), Color(0xFF006C54), Color(0xFF7A3DC4), Color(0xFF8A5070)),
    ansiGreen = Color(0xFF33691E),
  )

/** Design study D2 (`HealthDesign`), on a design branch only: green and blue glyphs, light then dark, and the mark inside a circle. */
internal val DesignHealthGreen = Color(0xFF2E7D32) to Color(0xFF7BC67E)
internal val DesignHealthBlue = Color(0xFF1F52C0) to Color(0xFF8AB4FF)
internal val DesignMark = Color(0xFFFFFFFF)
