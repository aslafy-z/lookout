package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.SectionTitle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import casa.nerds.lookout.ui.components.PaneDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.readableWidth
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.UnreadableFile
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ColorDot
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.cloud.CloudSignInSheet
import casa.nerds.lookout.ui.cloud.rememberSignInStatus
import casa.nerds.lookout.ui.cloud.short
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.oidc.SignInSheet
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.components.actAsLabel
import casa.nerds.lookout.ui.components.rememberActAs
import java.time.Instant
import kotlinx.coroutines.launch

/** The stored clusters (add one, open the page of one) and the settings of the app itself. */
@Composable
fun SettingsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val awsProfiles by app.awsProfiles.config.collectAsStateWithLifecycle()
  val unreadable by app.clusters.unreadable.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  var removing by remember { mutableStateOf<UnreadableFile?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }
  val scope = rememberCoroutineScope()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.settings_title), null, onBack)
    LazyColumn(Modifier.readableWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      item { Section(stringResource(R.string.settings_clusters)) }
      if (clusters.isEmpty()) item { EmptyNote(stringResource(R.string.fleet_empty)) }
      item {
        // The rows of a section share the page: a hairline between two, no card around any.
        Column {
          FlatRows(clusters + unreadable) { row ->
            when (row) {
              is StoredCluster -> ClusterRow(row, inUse = row == selected, onUse = { app.clusters.select(row) }) { navigate(ClusterKey(row.key)) }
              is UnreadableFile -> UnreadableRow(row) { removing = row }
            }
          }
          if (clusters.isNotEmpty() || unreadable.isNotEmpty()) Hairline()
          AddConfigRow(stringResource(R.string.config_add_kube), stringResource(R.string.settings_add_text), onFile = { imports.pick(null) }, onPaste = { imports.paste(null) }, onScan = { imports.scan(null) }, primary = clusters.isEmpty())
          awsProfiles?.let { config ->
            Hairline()
            AwsProfilesRow(config.names.size, config.withKeys.size) { scope.launch { app.awsProfiles.forget() } }
          }
          if (clusters.none { it.demo }) {
            Hairline()
            DemoOfferRow { scope.launch { app.clusters.addDemo() } }
          }
        }
      }
      notice?.let { item { ImportNotice(it) } }

      item { Section(stringResource(R.string.theme_section)) }
      item { ThemeSettings() }

      item { Section(stringResource(R.string.lock_section)) }
      item { LockSettings() }
      item { ScreenshotSetting() }

      if (app.updates.sideloaded) {
        item { Section(stringResource(R.string.updates_section)) }
        item { UpdatesSettings() }
      }

      about(navigate)
    }
  }

  removing?.let { file ->
    PaneDialog(
      onDismissRequest = { removing = null },
      title = { Text(stringResource(R.string.cluster_unreadable_remove_title)) },
      text = { Text(stringResource(R.string.cluster_unreadable_remove_text)) },
      confirmButton = {
        TextButton(onClick = {
          removing = null
          app.appScope.launch { app.removeKubeconfig(file.fileId) }
        }) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }
}

/** Whether the pages that show credentials can be in a screenshot ([casa.nerds.lookout.store.Screenshots]). */
@Composable
private fun ScreenshotSetting() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val always by app.screenshots.always.collectAsStateWithLifecycle()
  SwitchRow(stringResource(R.string.screenshots_setting), always, app.screenshots::setAlways, supporting = stringResource(R.string.screenshots_setting_text))
}

/** A stored kubeconfig that cannot be opened: when it was stored, why it cannot be opened, and Remove. */
@Composable
private fun UnreadableRow(file: UnreadableFile, onRemove: () -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.cluster_unreadable_title), style = MaterialTheme.typography.titleMedium)
      Text(stringResource(R.string.cluster_unreadable_stored, agoPhrase(Instant.ofEpochMilli(file.stored), Instant.now())), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(file.why.reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/**
 * The AWS profiles imported from `~/.aws`, which the sign-in of an EKS cluster starts from:
 * how many, how many hold an access key, and Remove, which deletes them from the phone. The
 * credentials of clusters already signed in stay until their own Sign out.
 */
@Composable
private fun AwsProfilesRow(profiles: Int, keys: Int, onRemove: () -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.settings_aws_title), style = MaterialTheme.typography.titleMedium)
      Text(pluralStringResource(R.plurals.settings_aws_text, profiles, profiles), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (keys > 0) Text(pluralStringResource(R.plurals.settings_aws_keys, keys, keys), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.fleet_remove)) }
  }
}

/** A section title of the Settings pages, on the 4 dp their rows keep for a pressed shape. */
@Composable
internal fun Section(title: String) {
  SectionTitle(title, Modifier.padding(horizontal = 4.dp))
}

/**
 * A stored context: its radio puts it in use, the rest of the row opens its page (sign in,
 * remove, its settings). A context that cannot be read cannot be put in use.
 */
@Composable
private fun ClusterRow(cluster: StoredCluster, inUse: Boolean, onUse: () -> Unit, onOpen: () -> Unit) {
  val status = ContextStatus.of(cluster, rememberSignInStatus(cluster), System.currentTimeMillis() / 1000)
  val name = clusterName(cluster)
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    // Its own 48 dp target, apart from the row that opens the page.
    RadioButton(
      selected = inUse,
      onClick = onUse,
      enabled = cluster.problem == null,
      modifier = Modifier.semantics { contentDescription = name },
    )
    Row(Modifier.weight(1f).clip(Corners.inset).clickable(onClick = onOpen).heightIn(min = 56.dp).padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        ClusterName(cluster)
        ContextLine(cluster, status)
      }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

/**
 * A cluster to put in use: its name and what stands in the way, the one in use marked. One that
 * waits for a sign-in has its Sign in button; one that cannot be read says why and cannot be
 * picked. Without [radio] the row only tells, for a list where nothing is to choose. With
 * [onEdit] it ends with a pencil, which opens the page of the cluster, one that cannot be picked too.
 * [answer] is what the cluster said when it was tried, in place of its server.
 */
@Composable
internal fun ClusterPickRow(cluster: StoredCluster, isSelected: Boolean, radio: Boolean = true, onEdit: (() -> Unit)? = null, answer: ClusterAnswer? = null, onSelect: () -> Unit) {
  val usable = cluster.problem == null
  val status = ContextStatus.of(cluster, rememberSignInStatus(cluster), System.currentTimeMillis() / 1000)
  var signingIn by rememberSaveable(cluster.key) { mutableStateOf(false) }
  val pick = if (radio) Modifier.selectable(selected = isSelected, enabled = usable, role = Role.RadioButton, onClick = onSelect) else Modifier
  Row(Modifier.fillMaxWidth().clip(Corners.inset).then(pick).heightIn(min = 56.dp).padding(start = if (radio) 0.dp else 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    if (radio) RadioButton(selected = isSelected, onClick = null, enabled = usable, modifier = Modifier.padding(horizontal = 12.dp))
    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
      ClusterName(cluster)
      if (status == ContextStatus.Ready && answer != null) AnswerLine(answer) else ContextLine(cluster, status)
      when (status) {
        is ContextStatus.UnknownPlugin -> Details(listOf(status.detail.text()))
        is ContextStatus.Broken -> status.fix?.let { Details(listOf(it.text())) }
        else -> Unit
      }
    }
    // Its color, as the status bar shows it while it is in use.
    val colors by (LocalContext.current.applicationContext as LookoutApplication).clusters.colors.collectAsStateWithLifecycle()
    colors[cluster.key]?.let { ColorDot(it, Modifier.padding(end = 12.dp)) }
    if (status is ContextStatus.CloudSignIn || status is ContextStatus.OidcSignIn) {
      FilledTonalButton(onClick = { signingIn = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.oidc_sign_in)) }
    }
    if (onEdit != null) IconButton(onClick = onEdit) { Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.cluster_edit, clusterName(cluster)), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
  }
  if (signingIn) {
    if (cluster.cloud != null) CloudSignInSheet(cluster) { signingIn = false } else SignInSheet(cluster) { signingIn = false }
  }
}

/** What a cluster said when it was tried. */
sealed interface ClusterAnswer {
  data object Trying : ClusterAnswer

  data class Answers(val words: String) : ClusterAnswer

  data class Fails(val why: String) : ClusterAnswer
}

@Composable
private fun AnswerLine(answer: ClusterAnswer) {
  val secondary = MaterialTheme.colorScheme.onSurfaceVariant
  when (answer) {
    ClusterAnswer.Trying -> Text(stringResource(R.string.first_run_trying), style = MaterialTheme.typography.bodySmall, color = secondary)
    is ClusterAnswer.Answers ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        HealthGlyph(Health.OK, describe = false)
        Text(answer.words, style = MaterialTheme.typography.bodySmall, color = secondary)
      }
    is ClusterAnswer.Fails -> Text(answer.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
  }
}

/** The name of a cluster in a row, with the demo's tag. */
@Composable
private fun ClusterName(cluster: StoredCluster) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(clusterName(cluster), style = MaterialTheme.typography.titleMedium)
    if (cluster.demo) DemoTag()
  }
}

/** The second line of a context: its server when it opens, else what stands in the way, in a few plain words. */
@Composable
private fun ContextLine(cluster: StoredCluster, status: ContextStatus) {
  val secondary = MaterialTheme.colorScheme.onSurfaceVariant
  when (status) {
    ContextStatus.Ready ->
      if (cluster.demo) Text(stringResource(R.string.demo_where), style = MaterialTheme.typography.bodySmall, color = secondary)
      else Text(listOfNotNull(actAsLabel(rememberActAs(cluster)), cluster.server).joinToString(" · "), style = MaterialTheme.typography.bodySmall, fontFamily = Mono, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    is ContextStatus.CloudSignIn -> Text(stringResource(R.string.context_cloud_sign_in, status.provider.short()), style = MaterialTheme.typography.bodySmall, color = secondary)
    ContextStatus.OidcSignIn -> Text(stringResource(R.string.context_sign_in), style = MaterialTheme.typography.bodySmall, color = secondary)
    is ContextStatus.UnknownPlugin -> Text(stringResource(R.string.context_unknown_plugin, status.program), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    // Its fix is under Details where the row offers them, on the cluster's page otherwise.
    is ContextStatus.Broken -> Text(status.problem.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
  }
}

/**
 * What a cluster page says of an exec plugin Lookout does not know: the program in a few words,
 * the whole sentence under Details, and the way round it, an identity of the phone's own.
 */
@Composable
internal fun UnknownPluginNote(status: ContextStatus.UnknownPlugin) {
  Column(Modifier.padding(horizontal = 4.dp)) {
    Text(stringResource(R.string.context_unknown_plugin, status.program), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    Details { Selectable { Text(status.detail.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    PhoneIdentityLink()
  }
}

/** The guide's recipe for a read-only identity of the phone's own, with its token in the kubeconfig. */
private const val PHONE_IDENTITY_GUIDE = About.REPOSITORY + "/blob/main/docs/reaching-a-cluster.md#an-identity-for-the-device"

/** Opens [PHONE_IDENTITY_GUIDE] in the browser, for a cluster whose user runs an exec plugin a phone cannot run. */
@Composable
internal fun PhoneIdentityLink(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  TextButton(onClick = { openBrowser(context, PHONE_IDENTITY_GUIDE) }, modifier = modifier) { Text(stringResource(R.string.cluster_phone_identity)) }
}

/** A row that opens something, behind a chevron: flat on its page, with a [Hairline] between two of them. */
@Composable
internal fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clip(Corners.inset).clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
  }
}
