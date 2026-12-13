package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.components.text

/*
 * The placements of an object's admission checks that the design study of #212 compares: a
 * compact Overview section, a tab, a row of Details, each opening the same list.
 */

/**
 * The compact Admission section of an Overview: the checks that are down or not known, each a
 * row, then, when [summary], one row that counts every check and opens them all ([onOpen]).
 * Without [summary] (the Details row opens the list) nothing shows while every check answers.
 */
internal fun LazyListScope.admissionCompact(view: AdmissionView, summary: Boolean, onOpen: () -> Unit, navigate: (NavKey) -> Unit) {
  val attention = view.attention
  if (attention.isEmpty() && !summary) return
  item(key = "admission") { SectionTitle(stringResource(R.string.adm_section)) }
  rowList("admission-rows", attention) { r -> AdmissionRowView(r, navigate) }
  if (summary) {
    item(key = "admission-all") {
      Column(Modifier.fillMaxWidth()) {
        if (attention.isNotEmpty()) Hairline()
        ListRow(onClick = onOpen, modifier = Modifier.bleed(), edge = 8.dp) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(AdmissionPages.applying(view).text(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
          }
        }
      }
    }
  }
  if (view.unread.isNotEmpty()) item(key = "admission-unread") { EmptyNote(stringResource(R.string.adm_unread)) }
}

/** Every check of an object in a sheet: what the API server runs on its writes, each row opening its configuration or policy. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdmissionSheet(view: AdmissionView, navigate: (NavKey) -> Unit, onDismiss: () -> Unit) {
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(stringResource(R.string.adm_section), style = MaterialTheme.typography.headlineSmall)
      Text(stringResource(R.string.adm_sheet_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
      view.rows.forEachIndexed { i, r ->
        if (i > 0) Hairline()
        AdmissionRowView(r) { key ->
          onDismiss()
          navigate(key)
        }
      }
      if (view.unread.isNotEmpty()) EmptyNote(stringResource(R.string.adm_unread))
    }
  }
}

/** The Admission tab: every check of the object, those that stop writes first. */
@Composable
internal fun AdmissionTab(view: AdmissionView, navigate: (NavKey) -> Unit) {
  LazyColumn(contentPadding = PaddingValues(16.dp)) {
    item(key = "line") { Text(stringResource(R.string.adm_sheet_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)) }
    rowList("admission-tab", view.rows) { r -> AdmissionRowView(r, navigate) }
    if (view.unread.isNotEmpty()) item(key = "unread") { EmptyNote(stringResource(R.string.adm_unread)) }
  }
}
