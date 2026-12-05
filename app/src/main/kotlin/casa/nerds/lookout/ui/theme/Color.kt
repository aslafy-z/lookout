package casa.nerds.lookout.ui.theme

import androidx.compose.ui.graphics.Color

// Graphite surfaces, from darkest to highest tonal elevation.
internal val Graphite = Color(0xFF0E1012)
internal val SurfaceLow = Color(0xFF16191C)
internal val SurfaceMid = Color(0xFF1D2125)
internal val SurfaceHigh = Color(0xFF262B30)
internal val Hairline = Color(0xFF2F353B)

internal val TextPrimary = Color(0xFFECEEF0)
internal val TextSecondary = Color(0xFFA3ABB3)
internal val TextTertiary = Color(0xFF8A939C)

// Layer hues carry meaning (Kubernetes vs machine), so Dynamic Color never
// replaces them.
internal val KubeBlue = Color(0xFF8AB4FF)
internal val KubeBlueOn = Color(0xFF0B1B33)
internal val KubeBlueContainer = Color(0xFF2B3A55)
internal val KubeBlueOnContainer = Color(0xFFDCE7FF)

internal val TalosViolet = Color(0xFFB69CFF)
internal val TalosVioletOn = Color(0xFF1E1433)
internal val TalosVioletContainer = Color(0xFF2A2440)
internal val TalosVioletOnContainer = Color(0xFFD9CCFF)

// Health colors pair with a shape (circle, triangle, diamond, hollow circle)
// so a state never depends on hue alone.
internal val HealthOk = Color(0xFF5EC2D8)

/** Tells series apart (pods in merged logs) without borrowing a health meaning. */
internal val Series = listOf(Color(0xFF8AB4FF), Color(0xFFB69CFF), Color(0xFFE6C79C), Color(0xFFF2A0C8), Color(0xFFA8D88A), Color(0xFFC8CED4))
internal val HealthWarn = Color(0xFFF2B544)

// Fill and label of a status pill.
internal val HealthOkContainer = Color(0xFF13303A)
internal val HealthOkOnContainer = Color(0xFFA8E3F0)
internal val HealthWarnContainer = Color(0xFF3A2E14)
internal val HealthWarnOnContainer = Color(0xFFFFE0A3)
internal val HealthFail = Color(0xFFFF7A45)
internal val HealthFailOn = Color(0xFF2A1206)
internal val HealthFailContainer = Color(0xFF3A2018)
internal val HealthFailOnContainer = Color(0xFFFFD6C5)
internal val HealthPending = TextSecondary
