package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.CertificateEnd
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Until when a client certificate is valid, in the words of the talosconfig and the kubeconfig
 * alike: flagged by its glyph and its color in its last days and once over. [lead] (the roles
 * of a talosconfig certificate) goes before it, in mono.
 */
@Composable
fun CertificateLine(end: CertificateEnd, now: Long, modifier: Modifier = Modifier, lead: String? = null) {
  val left = end.left(now)
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
    if (left != CertificateEnd.Left.Fine) HealthGlyph(if (left == CertificateEnd.Left.Over) Health.FAIL else Health.WARN)
    Text(certificateText(end, left, lead), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun certificateText(end: CertificateEnd, left: CertificateEnd.Left, lead: String?): AnnotatedString {
  val day = remember(end.expires) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.ofEpochSecond(end.expires).atZone(ZoneId.systemDefault())) }
  val until =
    when (left) {
      CertificateEnd.Left.Fine -> stringResource(R.string.certificate_until, day)
      is CertificateEnd.Left.Soon -> if (left.days == 0) stringResource(R.string.certificate_today) else pluralStringResource(R.plurals.certificate_soon, left.days, left.days)
      CertificateEnd.Left.Over -> stringResource(R.string.certificate_over, day)
    }
  val flag =
    when (left) {
      CertificateEnd.Left.Fine -> null
      is CertificateEnd.Left.Soon -> LookoutTheme.colors.healthWarn
      CertificateEnd.Left.Over -> MaterialTheme.colorScheme.error
    }
  return buildAnnotatedString {
    if (!lead.isNullOrEmpty()) {
      withStyle(SpanStyle(fontFamily = Mono)) { append(lead) }
      append(" · ")
    }
    if (flag != null) withStyle(SpanStyle(color = flag)) { append(until) } else append(until)
  }
}
