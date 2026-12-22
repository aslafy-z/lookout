package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import casa.nerds.lookout.data.Resource
import kotlinx.coroutines.delay

/** While the page of [viewModel] is on screen it reads its object again now and then, as the shared lists poll, and at once when it comes back to one read a while ago. */
@Composable
fun PollWhileShown(viewModel: ObjectViewModel) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(viewModel) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      viewModel.shownAgain()
      while (true) {
        delay(Resource.POLL)
        viewModel.poll()
      }
    }
  }
}
