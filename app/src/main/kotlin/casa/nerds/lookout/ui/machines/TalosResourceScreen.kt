package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.Ref
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.TalosFound
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.talos.TalosType
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.talos.CosiResource
import casa.nerds.lookout.talos.TalosPage
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.objects.PageBody
import casa.nerds.lookout.ui.objects.PageTab
import casa.nerds.lookout.ui.objects.PageHeader
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.ui.components.NoticeView

/**
 * One resource of a machine, on the page every object has ([PageBody]): its metadata as
 * details, its labels, the top-level fields of its spec and its YAML, from [TalosPage]. A watch
 * keeps it current where the machine allows one, and the header says which. The type passes
 * [TalosGate] before anything is asked, and the values of a type it masks stay hidden until
 * shown. A type that holds secrets is read once, after the device unlock asked when the page
 * opens, held by this page only and shown behind [SecureWindow].
 */
@Composable
fun TalosResourceScreen(key: TalosResourceKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val catalog = data?.talosCatalog
  val type = loaded(catalog).value?.find(key.type)
  val locked = type?.let(TalosGate::locked)
  if (data != null && type != null && locked != null) {
    LockedResource(data, key, type, locked, onBack)
    return
  }
  val node = rememberMachineAddress(key.machine, key.node)
  val read = remember(data, node, type, key.id) { if (data == null || type == null) null else data.talosResource(node, type, key.id) }
  val pull = rememberPull(read)
  // What the resource last held stays on the page when it goes away while shown.
  val last = remember(read) { Ref<CosiResource>() }
  val found = loaded(read).value
  found?.resource?.let { last.value = it }
  val shown = found?.resource ?: last.value
  val model by produceState<PageModel?>(null, type, shown) { value = if (type == null || shown == null) null else withContext(Dispatchers.Default) { TalosPage.of(type, shown, key.machine) } }

  // The tab shown, kept here so a read that fails between two that answer does not lose it.
  var tab by rememberSaveable { mutableStateOf(PageTab.OVERVIEW) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val page = model
    PageHeader(
      page?.title ?: key.id,
      page?.subtitle ?: "${key.machine} · ${key.type.substringBefore('.')}",
      page?.copies ?: listOf(PageCopy(txt(R.string.copy_id), key.id), PageCopy(txt(R.string.copy_type), key.type)),
      onBack,
    ) {
      if (read != null) LiveMarker(loaded(read))
    }
    Box(Modifier.weight(1f)) {
      if (type == null) {
        // The catalog is still being read, could not be, or does not hold this type.
        LoadContent(catalog, navigate, talos = true) { NoticeView(Notice(Cause.INFO, txt(R.string.talos_type_refused), freshness = Freshness.Missing), Modifier.padding(16.dp)) }
      } else {
        LoadContent(read, navigate, talos = true) { now ->
          when {
            page != null ->
              PageBody(
                page,
                tab,
                { tab = it },
                Modifier.fillMaxSize(),
                banners = { if (now.resource == null) Text(stringResource(R.string.talos_resource_gone), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn) },
              )
            shown == null -> EmptyNote(stringResource(R.string.talos_resource_none, type.name), Modifier.padding(16.dp))
          }
        }
      }
    }
    ActionBar(listOf(PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, enabled = read != null, onClick = pull)))
  }
}

/** The page of a resource whose type holds secrets: the unlock, one read, and the page while this screen lives. */
@Composable
private fun LockedResource(data: ClusterData, key: TalosResourceKey, type: TalosType, why: Txt, onBack: () -> Unit) {
  val node = rememberMachineAddress(key.machine, key.node)
  val read = rememberLockedRead(key, type, key.machine, data.demo, data::failure) { unlock -> data.talosReveal(node, type, key.id, unlock).firstOrNull()?.let { TalosFound(it) } ?: TalosFound(null) }
  val found = read.value
  val model by produceState<PageModel?>(null, found) { value = found?.resource?.let { withContext(Dispatchers.Default) { TalosPage.of(type, it, key.machine) } } }
  var tab by rememberSaveable { mutableStateOf(PageTab.OVERVIEW) }

  // The header copies the resource's name, which comes from its spec: flagged as the rest is.
  SensitiveCopies {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
      val page = model
      PageHeader(
        page?.title ?: key.id,
        page?.subtitle ?: "${key.machine} · ${type.name}",
        page?.copies ?: listOf(PageCopy(txt(R.string.copy_id), key.id), PageCopy(txt(R.string.copy_type), key.type)),
        onBack,
      )
      Box(Modifier.weight(1f)) {
        when {
          found == null -> LockedType(why, data.demo, read, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
          found.resource == null -> EmptyNote(stringResource(R.string.talos_resource_none, type.name), Modifier.padding(16.dp))
          page != null -> PageBody(page, tab, { tab = it }, Modifier.fillMaxSize(), banners = { if (found.resource.redacted) Text(stringResource(R.string.talos_resource_redacted), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) else CredentialsMark(why) })
        }
      }
      LockedActions(read)
    }
  }
}
