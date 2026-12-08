package casa.nerds.lookout.ui.theme

import androidx.compose.ui.graphics.Color

/** Every color of one theme; [colorScheme] and [lookoutColors] map it to roles. */
internal class Palette(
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
  // healthOk, healthWarn and healthFail are the colors of words: they hold 4.5:1 on every surface.
  val healthOk: Color,
  val healthWarn: Color,
  val healthFail: Color,
  val onHealthFail: Color,
  // The warn and fail shapes: a glyph needs 3:1, not the 4.5:1 of text, so it can be brighter than the text color.
  val glyphWarn: Color,
  val glyphFail: Color,
  // The shape of "as expected": a green dot, small enough that a list of healthy rows stays calm.
  val glyphOk: Color,
  // What is used of something, as a bar or a line of a chart, and the second line of a chart.
  val usage: Color,
  val usageSoft: Color,
  // Fill and label of a status pill, one pair per state. The ok and fail pairs also mark the added and the removed lines of a diff,
  // and the fail pair is the fill of what Now puts first and of a banner.
  val healthOkContainer: Color,
  val onHealthOkContainer: Color,
  val healthWarnContainer: Color,
  val onHealthWarnContainer: Color,
  val healthFailContainer: Color,
  val onHealthFailContainer: Color,
  // The faint fills: a card that reports a problem on a page, and an error line of a log. Every text color holds on them.
  val healthWarnSoft: Color,
  val healthFailSoft: Color,
  // The cyan of the sixteen colors a terminal expects.
  val cyan: Color,
  /** Tells series apart (pods in merged logs) without borrowing a health meaning. */
  val series: List<Color>,
)

internal val DarkPalette =
  Palette(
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
    healthOk = Color(0xFF6FCF97),
    healthWarn = Color(0xFFF2B544),
    healthFail = Color(0xFFFF6B5E),
    onHealthFail = Color(0xFF2A1206),
    glyphWarn = Color(0xFFF2B544),
    glyphFail = Color(0xFFFF6B5E),
    glyphOk = Color(0xFF6FCF97),
    usage = Color(0xFFAEB6BE),
    usageSoft = Color(0xFF6B747D),
    healthOkContainer = Color(0xFF14321F),
    onHealthOkContainer = Color(0xFFB5E8C9),
    healthWarnContainer = Color(0xFF3A2E14),
    onHealthWarnContainer = Color(0xFFFFE0A3),
    healthFailContainer = Color(0xFF3A2018),
    onHealthFailContainer = Color(0xFFFFD6C5),
    healthWarnSoft = Color(0xFF2A2212),
    healthFailSoft = Color(0xFF2A1A17),
    cyan = Color(0xFF5EC2D8),
    series = listOf(Color(0xFF8AB4FF), Color(0xFFB69CFF), Color(0xFFE6C79C), Color(0xFFF2A0C8), Color(0xFFA8D88A), Color(0xFFC8CED4)),
  )

internal val LightPalette =
  Palette(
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
    healthOk = Color(0xFF0F6B3F),
    healthWarn = Color(0xFF7A4D00),
    healthFail = Color(0xFFB42318),
    onHealthFail = Color(0xFFFFFFFF),
    glyphWarn = Color(0xFFB36F00),
    glyphFail = Color(0xFFD92D20),
    glyphOk = Color(0xFF1F8F55),
    usage = Color(0xFF4F5760),
    usageSoft = Color(0xFF7A838C),
    healthOkContainer = Color(0xFFD5F0E0),
    onHealthOkContainer = Color(0xFF0B4A2E),
    healthWarnContainer = Color(0xFFFAE4B4),
    onHealthWarnContainer = Color(0xFF523400),
    healthFailContainer = Color(0xFFFFDACB),
    onHealthFailContainer = Color(0xFF5C1A00),
    healthWarnSoft = Color(0xFFFDF3DC),
    healthFailSoft = Color(0xFFFDEDE8),
    cyan = Color(0xFF0A6577),
    series = listOf(Color(0xFF1F52C0), Color(0xFF5F3DC4), Color(0xFF7D5A1E), Color(0xFFA62B6E), Color(0xFF33691E), Color(0xFF4F5760)),
  )
