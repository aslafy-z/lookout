package casa.nerds.lookout.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Impersonation
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.theme.Mono

/** Who [cluster]'s calls act as now: the person's setting, else the kubeconfig's `as` fields. */
@Composable
fun rememberActAs(cluster: StoredCluster?): Impersonation {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val set by app.clusters.actAs.collectAsStateWithLifecycle()
  return cluster?.let { set[it.key] ?: it.kubeconfigActAs } ?: Impersonation.NONE
}

/** "as alice" where a cluster is named, or null while it acts as its credentials. */
@Composable
fun actAsLabel(impersonation: Impersonation): String? = impersonation.user?.let { stringResource(R.string.act_as_short, it) }

/** [actAsLabel] where no composition is at hand: the unlock prompt. */
fun actAsLabel(context: Context, impersonation: Impersonation): String? = impersonation.user?.let { context.getString(R.string.act_as_short, it) }

/** What is typed in [ActAsFields], kept across a turn of the device; [value] is what it would save. */
@Stable
class ActAsDraft(user: String, groups: String, uid: String, extra: String) {
  var user by mutableStateOf(user)
  var groups by mutableStateOf(groups)
  var uid by mutableStateOf(uid)
  var extra by mutableStateOf(extra)

  val value: Impersonation
    get() = Impersonation.typed(user, groups, uid, extra)

  companion object {
    val Saver: Saver<ActAsDraft, List<String>> = Saver(save = { listOf(it.user, it.groups, it.uid, it.extra) }, restore = { ActAsDraft(it[0], it[1], it[2], it[3]) })
  }
}

/** A draft of [initial], typed over from there. */
@Composable
fun rememberActAsDraft(initial: Impersonation, key: Any? = null): ActAsDraft =
  rememberSaveable(key, saver = ActAsDraft.Saver) { ActAsDraft(initial.user.orEmpty(), initial.groupsText, initial.uid.orEmpty(), initial.extraText) }

/**
 * The fields of who a cluster acts as, as `kubectl --as` and `--as-group`: the user and its
 * groups, then its UID and extra fields folded under Details. The cluster's page and the
 * add-cluster wizard both ask with it. Says what the API server would refuse ([Impersonation.problem]).
 */
@Composable
fun ActAsFields(draft: ActAsDraft, modifier: Modifier = Modifier) {
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    ActAsField(draft.user, { draft.user = it }, stringResource(R.string.act_as_user))
    ActAsField(draft.groups, { draft.groups = it }, stringResource(R.string.act_as_groups), hint = stringResource(R.string.act_as_groups_hint))
    Details {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ActAsField(draft.uid, { draft.uid = it }, stringResource(R.string.act_as_uid))
        ActAsField(draft.extra, { draft.extra = it }, stringResource(R.string.act_as_extra), hint = stringResource(R.string.act_as_extra_hint), lines = true)
      }
    }
    draft.value.problem?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
  }
}

@Composable
private fun ActAsField(value: String, onChange: (String) -> Unit, label: String, hint: String? = null, lines: Boolean = false) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    supportingText = hint?.let { { Text(it) } },
    singleLine = !lines,
    minLines = if (lines) 2 else 1,
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
    modifier = Modifier.fillMaxWidth(),
  )
}
