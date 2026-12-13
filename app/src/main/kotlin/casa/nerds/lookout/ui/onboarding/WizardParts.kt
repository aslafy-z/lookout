package casa.nerds.lookout.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.store.ClusterColor
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.cloud.short
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.colorName
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.FirstRun
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** The steps a wizard can show; each flow takes some of them. */
enum class Step { SOURCE, SETUP, LOOK, SAFETY, SIGN_IN, READY }

/** Where a wizard opens: the first run, which ends on the device's own choices, or the switcher's "Add a cluster". */
enum class WizardMode { FIRST_RUN, SWITCHER }

/** What the wizard holds for one context of the config before it is added: what it is called, its color, the read-only switch, and the sign-in details read from it. */
@Stable
class Draft(val line: ConfigPreview.Line, val auth: Auth?) {
  var name by mutableStateOf(proposedName(line.name))
  var color by mutableStateOf<ClusterColor?>(null)
  var readOnly by mutableStateOf(true)
  var open by mutableStateOf(false)
  var actAsUser by mutableStateOf("")
  var actAsGroups by mutableStateOf("")
  private val oidc = (auth as? Auth.Oidc)?.config
  var issuer by mutableStateOf(oidc?.issuer.orEmpty())
  var clientId by mutableStateOf(oidc?.clientId.orEmpty())
  var scopes by mutableStateOf(oidc?.extraScopes?.joinToString(" ").orEmpty())
  var extra by mutableStateOf("")
  private val eks = ((auth as? Auth.Cloud)?.plugin as? CloudPlugin.Eks)
  var region by mutableStateOf(eks?.region.orEmpty())
  var role by mutableStateOf(eks?.roleArn.orEmpty())
  var profile by mutableStateOf(eks?.profile.orEmpty())

  val signsIn: Boolean
    get() = auth is Auth.Oidc || auth is Auth.Cloud
}

/** A name to start from: an EKS ARN, a GKE context and a `user@cluster` context go by the cluster's own name, any other context by itself. */
fun proposedName(context: String): String =
  when {
    context.startsWith("arn:aws:eks:") && "cluster/" in context -> context.substringAfterLast("cluster/")
    context.startsWith("gke_") && context.count { it == '_' } >= 3 -> context.substringAfterLast('_')
    context.count { it == '@' } == 1 && !context.endsWith('@') -> context.substringAfter('@')
    else -> context
  }

/** The wizard's state, held by whoever shows it: the step, the config read and one [Draft] per context, then the keys of what was added. */
@Stable
class WizardState {
  var step by mutableStateOf(Step.SOURCE)
  var drafts by mutableStateOf<List<Draft>>(emptyList())
  var added by mutableStateOf<List<String>>(emptyList())
  /** The context the guided flow's "Make it yours" shows. */
  var page by mutableIntStateOf(0)
  var busy by mutableStateOf(false)
  var failure by mutableStateOf<Txt?>(null)
  var notice by mutableStateOf<String?>(null)
  private var text: String? = null

  fun load(preview: ConfigPreview.Kube) {
    val config = runCatching { Kubeconfig.parse(preview.text) }.getOrNull()
    text = preview.text
    drafts = preview.contexts.map { line -> Draft(line, config?.let { c -> runCatching { c.resolve(line.name).auth }.getOrNull() }) }
    drafts.firstOrNull()?.open = true
    page = 0
    failure = null
  }

  fun reset() {
    step = Step.SOURCE
    drafts = emptyList()
    text = null
  }

  /**
   * Stores the config, then gives each new cluster its name, color and read-only switch, and puts
   * the first that opens in use. [askNow] leaves the cloud sign-ins to the sheets that ask after an
   * import; without it the wizard's own last step asks.
   */
  suspend fun add(app: LookoutApplication, askNow: Boolean = false) {
    val config = text ?: return
    busy = true
    failure = null
    try {
      val before = app.clusters.clusters.value.map { it.key }.toSet()
      val names = app.importKubeconfig(config)
      val stored = app.clusters.clusters.value.filter { it.context in names }
      val fresh = stored.filter { it.key !in before }.ifEmpty { stored }
      fresh.forEach { c ->
        drafts.firstOrNull { it.line.name == c.context }?.let { d ->
          app.clusters.setName(c.key, d.name)
          app.clusters.setColor(c.key, d.color)
          app.clusters.setReadOnly(c.key, d.readOnly)
        }
      }
      if (!askNow) app.cloudToAsk.value = app.cloudToAsk.value - fresh.map { it.key }.toSet()
      fresh.firstOrNull { it.problem == null }?.let { app.clusters.select(it) }
      added = fresh.map { it.key }
    } catch (e: Exception) {
      failure = e.txt()
    }
    busy = false
  }
}

/** True inside a sheet, whose surface is a container already: tiles and cards take a step higher to show. */
val LocalOnSheet = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Marks the app as covered while this is shown: the status bar then takes the page's color, not a cluster's. */
@Composable
fun CoversApp() {
  androidx.compose.runtime.DisposableEffect(Unit) {
    OnboardingDesign.covering.value++
    onDispose { OnboardingDesign.covering.value-- }
  }
}

/** A way in of the source step: an icon on a tonal disc, what it is and where it comes from, on a large tile. */
@Composable
fun SourceTile(icon: Int, title: String, text: String, onClick: () -> Unit) {
  val color = if (LocalOnSheet.current) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer
  Surface(onClick = onClick, shape = FirstRun.tile, color = color, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 72.dp).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, Corners.pill), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

/** The swatch of a cluster's color, or a hollow ring for none. */
@Composable
fun Swatch(color: ClusterColor?, modifier: Modifier = Modifier) {
  if (color == null) Box(modifier.border(1.dp, MaterialTheme.colorScheme.outline, Corners.pill)) else Box(modifier.background(LookoutTheme.colors.fill(color), Corners.pill))
}

/** None and the six colors, the picked one ringed: the choice of the cluster settings, at the wizard's size. */
@Composable
fun ColorChoice(picked: ClusterColor?, onPick: (ClusterColor?) -> Unit, large: Boolean = false) {
  val size = if (large) FirstRun.swatch else 32.dp
  FlowRow(horizontalArrangement = Arrangement.spacedBy(if (large) 4.dp else 0.dp)) {
    (listOf<ClusterColor?>(null) + ClusterColor.entries).forEach { option ->
      val label = stringResource(option?.let(::colorName) ?: R.string.cluster_color_none)
      Box(
        Modifier.size(48.dp).clip(Corners.pill).semantics {
          contentDescription = label
          selected = option == picked
        }.clickable(role = Role.RadioButton) { onPick(option) },
        contentAlignment = Alignment.Center,
      ) {
        val ring = if (option == picked) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, Corners.pill).padding(4.dp) else Modifier.padding(4.dp)
        Swatch(option, ring.size(size))
      }
    }
  }
}

/** One line of text for the wizard, with its label and a line under it when given. */
@Composable
fun WizardField(value: String, onValue: (String) -> Unit, label: String, supporting: String? = null, placeholder: String? = null, mono: Boolean = true) {
  OutlinedTextField(
    value = value,
    onValueChange = onValue,
    label = { Text(label) },
    placeholder = placeholder?.let { { Text(it) } },
    supportingText = supporting?.let { { Text(it) } },
    singleLine = true,
    textStyle = if (mono) MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono) else MaterialTheme.typography.bodyLarge,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    modifier = Modifier.fillMaxWidth(),
  )
}

/** A fold with its own words: folded until tapped, as `Details` is. */
@Composable
fun Fold(label: String, content: @Composable ColumnScope.() -> Unit) {
  var open by rememberSaveable(label) { mutableStateOf(false) }
  Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clip(Corners.inset).clickable { open = !open }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
      FoldChevron(open, Modifier.padding(end = 8.dp))
      Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
  }
}

/** How the context signs in, in a few words, for a card's folded line; null when it needs nothing. */
@Composable
fun signInWords(d: Draft): String? =
  when (val auth = d.auth) {
    is Auth.Oidc -> stringResource(R.string.aw_sign_in_oidc_short)
    is Auth.Cloud -> stringResource(R.string.aw_sign_in_cloud_short, auth.plugin.provider.short())
    else -> null
  }

/** What the context needs to sign in, and the details read from the kubeconfig under a fold. Shown only for a context that signs in. */
@Composable
fun SignInPart(d: Draft) {
  when (val auth = d.auth) {
    is Auth.Oidc -> {
      Text(stringResource(R.string.aw_sign_in_oidc, auth.config.issuer.removePrefix("https://").substringBefore('/')), style = MaterialTheme.typography.bodyMedium)
      Fold(stringResource(R.string.aw_sign_in_details)) {
        WizardField(d.issuer, { d.issuer = it }, stringResource(R.string.aw_oidc_issuer))
        WizardField(d.clientId, { d.clientId = it }, stringResource(R.string.aw_oidc_client))
        WizardField(d.scopes, { d.scopes = it }, stringResource(R.string.aw_oidc_scopes), supporting = stringResource(R.string.aw_oidc_scopes_text))
        WizardField(d.extra, { d.extra = it }, stringResource(R.string.aw_oidc_extra), placeholder = stringResource(R.string.aw_oidc_extra_hint))
      }
    }
    is Auth.Cloud -> {
      val plugin = auth.plugin
      if (plugin is CloudPlugin.Eks) {
        Text(stringResource(R.string.aw_sign_in_aws), style = MaterialTheme.typography.bodyMedium)
        Fold(stringResource(R.string.aw_sign_in_details)) {
          WizardField(d.region, { d.region = it }, stringResource(R.string.aw_aws_region))
          WizardField(d.role, { d.role = it }, stringResource(R.string.aw_aws_role), supporting = stringResource(R.string.aw_aws_role_text))
          WizardField(d.profile, { d.profile = it }, stringResource(R.string.aw_aws_profile))
        }
      } else Text(stringResource(R.string.aw_sign_in_cloud, plugin.provider.short()), style = MaterialTheme.typography.bodyMedium)
    }
    else -> Unit
  }
}

/** Kubernetes impersonation, folded: the user and groups to act as. */
@Composable
fun ActAsFold(d: Draft) {
  Fold(stringResource(R.string.aw_act_as)) {
    Text(stringResource(R.string.aw_act_as_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    WizardField(d.actAsUser, { d.actAsUser = it }, stringResource(R.string.aw_act_as_user))
    WizardField(d.actAsGroups, { d.actAsGroups = it }, stringResource(R.string.aw_act_as_groups), supporting = stringResource(R.string.aw_act_as_groups_text))
  }
}

/** The problem of a context that cannot open, and its fix. */
@Composable
fun DraftProblem(d: Draft) {
  d.line.problem?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
  d.line.fix?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/**
 * One context of the config to set up, on a card: its color and name in its head, then (unfolded,
 * or always when it is the only one) its name, color, read-only switch, sign-in and "Act as".
 */
@Composable
fun SetupCard(d: Draft, foldable: Boolean) {
  val color = if (LocalOnSheet.current) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow
  Surface(shape = FirstRun.tile, color = color, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val head = if (foldable) Modifier.clip(Corners.inset).clickable { d.open = !d.open } else Modifier
      Row(head.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Swatch(d.color, Modifier.size(32.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(d.name.ifBlank { d.line.name }, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
          val summary =
            if (d.line.problem != null) stringResource(R.string.aw_cannot_open)
            else listOfNotNull(stringResource(if (d.readOnly) R.string.cluster_read_only else R.string.aw_changes_allowed), signInWords(d)).joinToString(" · ")
          Text(summary, style = MaterialTheme.typography.bodySmall, color = if (d.line.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (foldable) FoldChevron(d.open)
      }
      if (!foldable || d.open) {
        DraftProblem(d)
        WizardField(d.name, { d.name = it }, stringResource(R.string.cluster_rename_name), supporting = if (d.name != d.line.name) stringResource(R.string.aw_context, d.line.name) else stringResource(R.string.aw_name_text))
        Text(stringResource(R.string.cluster_color), style = MaterialTheme.typography.titleSmall)
        ColorChoice(d.color, { d.color = it })
        SwitchRow(stringResource(R.string.cluster_read_only), d.readOnly, { d.readOnly = it }, supporting = stringResource(R.string.aw_read_only_text), inset = false)
        SignInPart(d)
        ActAsFold(d)
      }
    }
  }
}

/**
 * What a color does, shown before it is picked: a strip for the status bar in the cluster's fill,
 * the cluster pill with its dot and name, and the line the tabs take at the foot.
 */
@Composable
fun LivePreview(d: Draft) {
  val fill = d.color?.let { LookoutTheme.colors.fill(it) }
  Surface(shape = FirstRun.hero, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column {
      Box(Modifier.fillMaxWidth().height(32.dp).background(fill ?: MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 24.dp), contentAlignment = Alignment.CenterStart) {
        Text(stringResource(R.string.aw_preview_clock), style = MaterialTheme.typography.labelMedium, color = if (fill != null) LookoutTheme.colors.onClusterFill else MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = Corners.pill, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
          Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            d.color?.let { Swatch(it, Modifier.size(12.dp)) }
            Text(d.name.ifBlank { d.line.name }, fontFamily = Mono, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
          }
        }
        Text(stringResource(R.string.aw_preview_headline), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.aw_preview_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Box(Modifier.fillMaxWidth().height(4.dp).background(fill ?: MaterialTheme.colorScheme.surfaceContainer))
    }
  }
}
