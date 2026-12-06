package casa.nerds.lookout.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.BuildConfig
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.LicensesKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.copyToClipboard
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.ui.theme.Mono
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** A dependency and the licenses it comes under, as the build listed them. */
data class Library(val name: String, val coordinates: String, val licenses: List<String>, val website: String?)

object About {
  const val REPOSITORY = "https://github.com/aslafy-z/lookout"

  /** A URL longer than this may be cut by a browser or by GitHub. */
  private const val MAX_URL = 2000

  /** The versions as one block of `label: value` lines, to paste into an issue. */
  fun block(versions: List<Pair<String, String>>): String = versions.joinToString("\n") { (label, value) -> "$label: $value" }

  /**
   * A new issue with [block] as the start of its body, or an empty one when the address would be
   * too long. [block] must hold versions only: the address goes through the browser to GitHub.
   */
  fun issueUrl(block: String): String {
    val url = "$REPOSITORY/issues/new?body=" + URLEncoder.encode("$block\n\n", "UTF-8").replace("+", "%20")
    return if (url.length <= MAX_URL) url else "$REPOSITORY/issues/new"
  }

  /** The libraries of the file the AboutLibraries plugin writes at build time, by name. */
  fun libraries(json: String): List<Library> {
    val root = Json.parseToJsonElement(json).jsonObject
    val names = (root["licenses"] as? JsonObject).orEmpty().mapValues { (it.value as? JsonObject)?.get("name").text() }
    return (root["libraries"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
      .map { lib ->
        val id = lib["uniqueId"].text().orEmpty()
        Library(
          name = lib["name"].text()?.takeIf { it.isNotBlank() && !it.startsWith("\${") } ?: id.substringAfter(':'),
          coordinates = listOfNotNull(id, lib["artifactVersion"].text()).joinToString(":"),
          licenses = (lib["licenses"] as? JsonArray).orEmpty().mapNotNull { key -> key.text()?.let { names[it] ?: it } },
          website = lib["website"].text()?.takeIf { it.startsWith("https://") },
        )
      }
      .sortedBy { it.name.lowercase() }
  }

  private fun kotlinx.serialization.json.JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

  fun readLibraries(context: Context): List<Library> = libraries(context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() })
}

/** The versions of the app: its build, channel and commit. */
@Composable
private fun appVersions(): List<Pair<String, String>> {
  val build = (LocalContext.current.applicationContext as LookoutApplication).updates.installed
  return listOf(
    stringResource(R.string.about_version) to "${build.versionName} (${build.versionCode})",
    stringResource(R.string.about_channel) to (build.channel?.id ?: stringResource(R.string.about_channel_local)),
    stringResource(R.string.about_commit) to BuildConfig.COMMIT,
  )
}

/**
 * The versions of the cluster in use: Kubernetes, and Talos on a control plane when a
 * talosconfig reaches one. Nothing that names the cluster.
 */
@Composable
internal fun clusterVersions(): List<Pair<String, String>> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster by app.clusters.selected.collectAsStateWithLifecycle()
  val data = cluster?.let(app::data)
  val kubernetes = data?.version?.state?.collectAsStateWithLifecycle()?.value?.value
  // Where etcd opens is a control plane reached with the paired talosconfig.
  val controlPlane = rememberViews().firstNotNullOfOrNull { it.key as? EtcdKey }
  val talos = if (data != null && controlPlane != null) data.talosNode(controlPlane.node).state.collectAsStateWithLifecycle().value.value?.version else null
  return listOfNotNull(kubernetes?.let { "Kubernetes" to it }, talos?.let { "Talos" to it })
}

/** Label and value rows, each value with its copy button. */
@Composable
internal fun VersionRows(versions: List<Pair<String, String>>) {
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp)) {
      versions.forEach { (label, value) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
          Selectable { Text(value, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
          CopyButton(label, Modifier.size(40.dp)) { value }
        }
      }
    }
  }
}

/** The end of Settings: the introduction, versions to copy, where to report a problem, credits. */
internal fun LazyListScope.about(navigate: (NavKey) -> Unit) {
  item { Section(stringResource(R.string.settings_about)) }
  item {
    val app = LocalContext.current.applicationContext as LookoutApplication
    NavRow(stringResource(R.string.settings_introduction), stringResource(R.string.settings_replay_onboarding), onClick = app.onboarding::replay)
  }
  item {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val versions = appVersions()
    // A report also carries the versions of the cluster in use, shown on its own page.
    val report = About.block(versions + clusterVersions())
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f)) { Section(stringResource(R.string.about_versions)) }
        TextButton(onClick = { copyToClipboard(context, context.getString(R.string.about_versions), About.block(versions)) }) { Text(stringResource(R.string.about_copy_all)) }
      }
      VersionRows(versions)
      NavRow(stringResource(R.string.about_report), stringResource(R.string.about_report_text)) { uri.openUri(About.issueUrl(report)) }
    }
  }
  item { Section(stringResource(R.string.about_credits)) }
  item {
    val uri = LocalUriHandler.current
    NavRow(stringResource(R.string.about_made_by), About.REPOSITORY.removePrefix("https://")) { uri.openUri(About.REPOSITORY) }
  }
  item {
    val context = LocalContext.current
    val count by produceState<Int?>(null) { value = withContext(Dispatchers.IO) { runCatching { About.readLibraries(context).size }.getOrNull() } }
    NavRow(stringResource(R.string.about_licenses), count?.let { pluralStringResource(R.plurals.about_libraries, it, it) } ?: "") { navigate(LicensesKey) }
  }
  item { Text(stringResource(R.string.about_built_on), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
  item { Text(stringResource(R.string.settings_about_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
}

/** Every dependency of the build with its licenses; a row opens the library's site when it has one. */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val uri = LocalUriHandler.current
  val libraries by produceState<List<Library>?>(null) { value = withContext(Dispatchers.IO) { runCatching { About.readLibraries(context) }.getOrDefault(emptyList()) } }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val list = libraries.orEmpty()
    ScreenHeader(stringResource(R.string.about_licenses), libraries?.let { pluralStringResource(R.plurals.about_libraries, it.size, it.size) }, onBack)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      items(list, key = { it.coordinates }) { lib ->
        val site = lib.website
        Surface(onClick = { site?.let(uri::openUri) }, enabled = site != null, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(lib.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
              Text(lib.licenses.joinToString().ifEmpty { stringResource(R.string.about_license_unknown) }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Text(lib.coordinates, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
          }
        }
      }
    }
  }
}
