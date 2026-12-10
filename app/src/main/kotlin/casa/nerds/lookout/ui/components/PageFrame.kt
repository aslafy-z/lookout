package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.data.Resource
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The reads of the page being composed, null outside a [PageFrame]. */
val LocalPageReads = staticCompositionLocalOf<PageReads?> { null }

/** Keeps a page's [PageReads] as long as its view models: a page turned with the phone still counts what they read. */
class PageHolder : ViewModel() {
  val reads = PageReads()
}

/**
 * A page: [content] with its reads ([LocalPageReads]) and, along its top edge under the status
 * bar, the line that says the page is being brought up to date ([LoadLine]). [name] tells apart
 * the pages that share one entry of the back stack (the tabs).
 */
@Composable
fun PageFrame(name: String = "page", content: @Composable () -> Unit) {
  val page = viewModel<PageHolder>(key = "casa.nerds.lookout.page.$name").reads
  CompositionLocalProvider(LocalPageReads provides page) {
    Box(Modifier.fillMaxSize()) {
      content()
      LoadLine(page, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
    }
  }
}

/** The metadata of an entry that frames its pages itself ([PageFrame]), as the tabs do. */
val OWN_PAGE_FRAMES: Map<String, Any> = mapOf(OWN_FRAMES to true)

private const val OWN_FRAMES = "casa.nerds.lookout.ownPageFrames"

/** Puts every screen of the back stack in a [PageFrame], so each gets the line without doing anything. */
val PageFrames = NavEntryDecorator<NavKey>(decorate = { entry -> if (entry.metadata[OWN_FRAMES] == true) entry.Content() else PageFrame { entry.Content() } })

/**
 * The scope of a view model of the page that owns [page]: what the view model collects and the
 * calls it makes count among the page's reads.
 */
fun pageScope(page: PageReads?): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + (page ?: EmptyCoroutineContext))

/** [Resource.state] collected by a composable, counted among the reads of its page. */
@Composable
fun <T> Resource<T>.collectOnPage(): State<Loaded<T>> = state.collectAsStateWithLifecycle(context = LocalPageReads.current ?: EmptyCoroutineContext)
