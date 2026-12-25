package casa.nerds.lookout.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** What a screen reader calls a button that every row of a list has: its [word], then what its row is about ([of]). */
fun Modifier.saidOf(word: String, of: String): Modifier = semantics { contentDescription = "$word $of" }
