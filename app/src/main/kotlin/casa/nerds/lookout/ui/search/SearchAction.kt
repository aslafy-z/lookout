package casa.nerds.lookout.ui.search

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R

/** Opens the Browse tab ready to type: its field focused, the keyboard up. */
val LocalOpenSearch = staticCompositionLocalOf<() -> Unit> { {} }

/** The magnifier at the top right of a tab, where people look for it; with a rail it stands there once, under the cluster. */
@Composable
fun SearchAction(modifier: Modifier = Modifier) {
  IconButton(onClick = LocalOpenSearch.current, modifier = modifier) { Icon(painterResource(R.drawable.ic_search), contentDescription = stringResource(R.string.search_open)) }
}
