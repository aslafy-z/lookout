package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ServerAddress
import casa.nerds.lookout.ui.theme.Mono

/** The field for the address of an API server, which says when [value] is none ([ServerAddress.typed]). */
@Composable
fun AddressField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, onDone: () -> Unit) {
  val bad = ServerAddress.typed(value) == null
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(stringResource(R.string.cluster_address)) },
    isError = bad,
    supportingText = if (bad) ({ Text(stringResource(R.string.cluster_address_bad)) }) else null,
    singleLine = true,
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
    modifier = modifier.fillMaxWidth(),
  )
}
