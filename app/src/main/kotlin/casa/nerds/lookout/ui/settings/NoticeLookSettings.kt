package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.integrations.ArgoCondition
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.NoticeLooks
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.NoticeLook
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.Duration
import java.time.Instant

/** Design branch only (#164): the look every notice takes. */
@Composable
fun NoticeLookPicker() {
  val labels = listOf(NoticeLook.MAIN to R.string.design_notice_main, NoticeLook.FILLED to R.string.design_notice_a, NoticeLook.BAR to R.string.design_notice_b, NoticeLook.GRAY to R.string.design_notice_c)
  SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    labels.forEachIndexed { i, (look, label) ->
      SegmentedButton(selected = NoticeLooks.look == look, onClick = { NoticeLooks.look = look }, shape = SegmentedButtonDefaults.itemShape(i, labels.size, Corners.inset)) { Text(stringResource(label)) }
    }
  }
}

/** Design branch only (#164): every footprint and tone a notice takes, with made-up failures, under the picker. */
fun LazyListScope.noticeGallery() {
  item { NoticeLookPicker() }
  item { Text(stringResource(R.string.design_notice_gallery), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  item {
    val now = remember { Instant.now() }
    val fixes = remember { Fix.entries.associateWith { {} } }
    val samples = remember(now) { samples(now) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      samples.forEach { NoticeView(it, fixes = fixes, now = now) }
      // A chart's failure stays in the chart's card.
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.design_notice_sample_chart), style = MaterialTheme.typography.titleSmall)
          NoticeView(ReadFailure.of(SocketTimeoutException("timeout")).toNotice(Scope.SECTION), fixes = fixes, now = now)
        }
      }
      NoticeView(Notice(Cause.SUCCESS, txt(R.string.design_notice_sample_done), scope = Scope.SECTION), now = now)
      EmptyNote(stringResource(R.string.events_none))
    }
  }
}

private fun samples(now: Instant): List<Notice> {
  val refused = ReadFailure.of(ConnectException("Failed to connect to /10.7.0.10:6443"))
  val argoError =
    ArgoCondition(
      "ComparisonError",
      "Failed to load target state: failed to generate manifest for source 1 of 1: rpc error: code = Unknown desc = Manifest generation error (cached): kustomize build failed: accumulating resources: accumulation err='accumulating resources from 'overlays/home': evalsymlink failure",
      now.minus(Duration.ofMinutes(5)).toString(),
    )
  val argoWarning = ArgoCondition("SharedResourceWarning", "ConfigMap media/jellyfin-config is part of applications argocd/media and home", now.minus(Duration.ofHours(2)).toString())
  return listOf(
    // A page that keeps what it showed: the strip, amber then red.
    refused.toNotice().stale(now.minus(Duration.ofMinutes(14))),
    ReadFailure.of(KubeApiException(401, "Unauthorized")).toNotice().stale(now.minus(Duration.ofHours(3))),
    // A page with nothing to show: the card, in each tone.
    ReadFailure.of(SocketTimeoutException("timeout")).toNotice(),
    ReadFailure.of(KubeApiException(401, "Unauthorized")).toNotice(),
    ReadFailure.of(KubeApiException(403, "pods is forbidden: User \"viewer\" cannot list resource \"pods\" in API group \"\" in the namespace \"media\"")).toNotice(),
    // What the cluster tells about the whole page, then a warning in the page's flow.
    ArgoConditions.notice(argoError, now),
    ArgoConditions.notice(argoWarning, now),
    // A change a sheet sent.
    Notice(Cause.REJECTED, txt(R.string.design_notice_sample_sheet), txt(R.string.design_notice_sample_sheet_body), raw("admission webhook \"validate.kyverno.svc\" denied the request: require-requests: CPU and memory requests are required"), scope = Scope.OPERATION),
    FailureKind.FORBIDDEN.toNotice().copy(scope = Scope.SECTION),
  )
}
