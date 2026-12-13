package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.R
import casa.nerds.lookout.store.AdmissionDesign
import casa.nerds.lookout.store.AdmissionPlacement
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.theme.Corners

/** The design-study switch of #212: where an object's admission checks show, and whether the demo's webhook is down. */
@Composable
fun AdmissionDesignSettings() {
  val placement by AdmissionDesign.placement.collectAsStateWithLifecycle()
  val down by AdmissionDesign.demoDown.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(stringResource(R.string.adm_design_setting), style = MaterialTheme.typography.titleMedium)
    val labels = listOf(AdmissionPlacement.SECTION to R.string.adm_design_section, AdmissionPlacement.TAB to R.string.adm_design_tab, AdmissionPlacement.DETAILS to R.string.adm_design_details, AdmissionPlacement.MIX to R.string.adm_design_mix)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
      labels.forEachIndexed { i, (choice, label) ->
        SegmentedButton(selected = placement == choice, onClick = { AdmissionDesign.set(choice) }, shape = SegmentedButtonDefaults.itemShape(i, labels.size, Corners.inset), icon = {}) { Text(stringResource(label)) }
      }
    }
  }
  SwitchRow(stringResource(R.string.adm_design_demo_down), down, AdmissionDesign::setDemoDown, supporting = stringResource(R.string.adm_design_demo_down_line))
}
