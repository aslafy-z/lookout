package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Load<out T> {
  data object Loading : Load<Nothing>

  data class Failed(val message: String) : Load<Nothing>

  data class Ready<T>(val value: T) : Load<T>
}

/** Runs one suspending read, keeps its result across recompositions, and can run it again. */
class LoadViewModel<T>(private val block: suspend () -> T) : ViewModel() {
  private val _state = MutableStateFlow<Load<T>>(Load.Loading)
  val state: StateFlow<Load<T>> = _state.asStateFlow()

  init {
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      _state.value =
        try {
          Load.Ready(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          Load.Failed(e.message ?: e::class.simpleName.orEmpty())
        }
    }
  }
}

@Composable
fun <T> rememberLoad(key: String, block: suspend () -> T): LoadViewModel<T> = viewModel(key = key) { LoadViewModel(block) }

/** Shows a spinner, the error, or [content] for a loaded value. */
@Composable
fun <T> LoadContent(vm: LoadViewModel<T>, content: @Composable (T) -> Unit) {
  val state by vm.state.collectAsStateWithLifecycle()
  when (val s = state) {
    Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    is Load.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
    is Load.Ready -> content(s.value)
  }
}
