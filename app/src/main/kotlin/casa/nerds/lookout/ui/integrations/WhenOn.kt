package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind

/**
 * [content] unless the cluster's integration of [kind] is found and turned off: then a line says
 * so, and nothing of it is read.
 */
@Composable
fun WhenOn(kind: IntegrationKind, content: @Composable () -> Unit) {
  if (integrationOn(kind)) content()
  else Text(stringResource(R.string.integration_off, kind.title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
}

/** False once the cluster's integration of [kind] is found and every one of it is turned off. */
@Composable
fun integrationOn(kind: IntegrationKind): Boolean {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  val ofKind = found.orEmpty().filter { it.kind == kind }
  return ofKind.isEmpty() || ofKind.any { it.id !in disabled }
}
