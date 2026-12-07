package casa.nerds.lookout.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.settings.ClusterPickRow
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * The setup of one widget: which cluster it shows, and whether names show on the home screen
 * while the app lock is on. A FragmentActivity because turning names on asks for the unlock.
 */
class WidgetSetupActivity : FragmentActivity() {
  private val app
    get() = application as LookoutApplication

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
    // Leaving without Done adds no widget, or leaves one that is set again as it was.
    setResult(RESULT_CANCELED, result(id))
    enableEdgeToEdge()
    setContent {
      val mode by app.theme.mode.collectAsStateWithLifecycle()
      LookoutTheme(mode.isDark(isSystemInDarkTheme())) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
          WidgetSetup(id, onBack = ::finish) {
            setResult(RESULT_OK, result(id))
            finish()
          }
        }
      }
    }
  }

  private fun result(id: Int) = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
}

@Composable
private fun WidgetSetup(id: Int, onBack: () -> Unit, onDone: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val settings = remember { WidgetSettings(app) }
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val inUse by app.clusters.selected.collectAsStateWithLifecycle()
  val lockOn by app.lock.enabled.collectAsStateWithLifecycle()
  var cluster by rememberSaveable { mutableStateOf(settings.cluster(id)) }
  var names by rememberSaveable { mutableStateOf(settings.namesWhenLocked(id)) }
  val scope = rememberCoroutineScope()
  val confirm = stringResource(R.string.lock_confirm)
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
    ScreenHeader(stringResource(R.string.widget_setup_title), null, onBack)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
      SectionTitle(stringResource(R.string.widget_setup_cluster), Modifier.padding(horizontal = 4.dp))
      InUseRow(inUse, cluster == null) { cluster = null }
      clusters.forEach { c -> ClusterPickRow(c, cluster == c.key) { cluster = c.key } }
      SectionTitle(stringResource(R.string.lock_section), Modifier.padding(horizontal = 4.dp))
      // Names on a home screen are seen without the unlock: turning them on asks for it.
      SwitchRow(
        stringResource(R.string.widget_setup_names),
        checked = names || !lockOn,
        onCheckedChange = { on -> if (!on) names = false else scope.launch { if (authenticate(context, confirm, null)) names = true } },
        supporting =
          stringResource(
            when {
              !lockOn -> R.string.widget_setup_names_lock_off
              names -> R.string.widget_setup_names_shown
              else -> R.string.widget_setup_names_hidden
            }
          ),
        enabled = lockOn,
      )
    }
    ActionBar(
      listOf(
        PageAction(stringResource(R.string.widget_setup_done), ActionRole.CHANGE, primary = true) {
          settings.set(id, cluster, names)
          // Drawn by the app: the launcher sends no first update to a widget it set up through here.
          app.appScope.launch { NowWidgets.draw(app, intArrayOf(id)) }
          onDone()
        }
      )
    )
  }
}

/** Follows the cluster put in use in the app, whichever it is: [inUse] now. */
@Composable
private fun InUseRow(inUse: StoredCluster?, selected: Boolean, onSelect: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clip(Corners.inset).selectable(selected = selected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 56.dp).padding(end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.widget_setup_in_use), style = MaterialTheme.typography.titleMedium)
      if (inUse != null) Text(inUse.context, style = MaterialTheme.typography.bodySmall, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
