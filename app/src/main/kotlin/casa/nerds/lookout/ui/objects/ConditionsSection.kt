package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ConditionReading
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Verdict
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant

/** What a condition leads to: the words of its button and what a tap does. */
class ConditionWay(val label: Txt, val open: () -> Unit)

/**
 * The Conditions section of a page: a card with a row for each of [readings] that asks for a
 * person, and one last row that folds the others, those as expected and those the page tells
 * above ([told], by type). [ways] are the conditions that lead somewhere, by type. [key] tells
 * the sections of a page apart.
 */
fun LazyListScope.conditionsSection(key: String, title: Txt, readings: List<ConditionReading>, told: Set<String> = emptySet(), ways: Map<String, ConditionWay> = emptyMap()) {
  if (readings.isEmpty()) return
  item(key = "$key-title") { SectionTitle(title.text()) }
  item(key = "$key-card") { ConditionsCard(key, readings, told, ways) }
}

@Composable
private fun ConditionsCard(key: String, readings: List<ConditionReading>, told: Set<String>, ways: Map<String, ConditionWay>) {
  val now = Instant.now()
  val (folded, asking) = readings.partition { it.verdict == Verdict.FINE || it.type in told }
  var open by rememberSaveable("$key-open") { mutableStateOf(false) }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 12.dp)) {
      asking.forEachIndexed { i, r ->
        if (i > 0) Hairline()
        ConditionRow(r, now, "$key-${r.type}", ways[r.type])
      }
      if (folded.isNotEmpty()) {
        if (asking.isNotEmpty()) Hairline()
        FoldedRow(folded, open) { open = !open }
        if (open) folded.forEach { r ->
          Hairline()
          ConditionRow(r, now, "$key-${r.type}", ways[r.type])
        }
      }
    }
  }
}

private val Verdict.health: Health
  get() =
    when (this) {
      Verdict.BROKEN -> Health.FAIL
      Verdict.LOOK -> Health.WARN
      Verdict.WAITING -> Health.PENDING
      Verdict.FINE -> Health.OK
    }

/** What the condition means and for how long, then its type as the cluster writes it with its reason, then its message. */
@Composable
private fun ConditionRow(r: ConditionReading, now: Instant, key: String, way: ConditionWay?) {
  Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(r.verdict.health, Modifier.padding(top = 4.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Selectable(Modifier.weight(1f)) { Text(r.words?.text() ?: r.written, style = MaterialTheme.typography.bodyMedium, fontFamily = if (r.words == null) Mono else null) }
        r.since?.let { Text(ObjectFacts.age(Duration.between(it, now).coerceAtLeast(Duration.ZERO)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      val raw = listOfNotNull(r.written.takeIf { r.words != null }, r.reason).joinToString(" · ")
      if (raw.isNotEmpty()) Selectable { Text(raw, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      r.message?.let { ConditionMessage(it, key) }
      way?.let { w -> TextButton(onClick = w.open, modifier = Modifier.heightIn(min = 48.dp)) { Text(w.label.text()) } }
    }
  }
}

/** The message, cut to [MESSAGE_LINES] lines until a tap. */
@Composable
private fun ConditionMessage(message: String, key: String) {
  var whole by rememberSaveable("$key-whole") { mutableStateOf(false) }
  var cut by rememberSaveable("$key-cut") { mutableStateOf(false) }
  Selectable {
    Text(
      message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = if (whole) Int.MAX_VALUE else MESSAGE_LINES,
      overflow = TextOverflow.Ellipsis,
      onTextLayout = { if (!whole) cut = it.hasVisualOverflow },
      modifier = Modifier.clickable(enabled = cut || whole) { whole = !whole },
    )
  }
}

/** What asks for nothing more: how many are as expected, how many the page tells above, and their types. Its glyph is that of the worst of them. */
@Composable
private fun FoldedRow(folded: List<ConditionReading>, open: Boolean, onToggle: () -> Unit) {
  val (fine, above) = folded.partition { it.verdict == Verdict.FINE }
  Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(folded.minOf { it.verdict }.health)
    Column(Modifier.weight(1f)) {
      val counts =
        listOfNotNull(
          above.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.cond_told, it, it) },
          fine.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.cond_fine, it, it) },
        )
      Text(counts.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
      if (!open) Text((above + fine).joinToString(", ") { it.type }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    FoldChevron(open)
  }
}

private const val MESSAGE_LINES = 3
