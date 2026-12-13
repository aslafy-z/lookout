package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoCondition
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.ConditionReading
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Verdict
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant

/** The looks of the Conditions section on this design branch: main's list, and the three options. */
enum class ConditionsLook(val label: Int) {
  MAIN(R.string.design_conditions_main),
  TABLE(R.string.design_conditions_a),
  CARDS(R.string.design_conditions_b),
  TIMELINE(R.string.design_conditions_c),
}

/** The look every Conditions section shows, picked on any of them: one switch for the whole app while it runs. */
object ConditionsDesign {
  var look by mutableStateOf(ConditionsLook.TABLE)

  fun of(name: String?): ConditionsLook? =
    when (name?.lowercase()) {
      "main" -> ConditionsLook.MAIN
      "a", "table" -> ConditionsLook.TABLE
      "b", "cards" -> ConditionsLook.CARDS
      "c", "timeline" -> ConditionsLook.TIMELINE
      else -> null
    }
}

@Composable
private fun LookPicker() {
  val looks = ConditionsLook.entries
  SingleChoiceSegmentedButtonRow(Modifier.width(208.dp).height(36.dp)) {
    looks.forEachIndexed { i, look ->
      SegmentedButton(selected = ConditionsDesign.look == look, onClick = { ConditionsDesign.look = look }, shape = SegmentedButtonDefaults.itemShape(i, looks.size, Corners.inset), icon = {}) {
        Text(stringResource(look.label), style = MaterialTheme.typography.labelMedium, maxLines = 1)
      }
    }
  }
}

/**
 * The Conditions section of an object's page: its title with the design picker, then the
 * conditions in the look picked. A condition in [told] is told above it (the headline's problem,
 * the rollout's notice): its row keeps its state and leaves out its message.
 */
fun LazyListScope.conditionsSection(key: String, title: Txt, conditions: List<Condition>, told: Set<String>, problem: Txt?) {
  item(key = "$key-title") { SectionTitle(title.text()) { LookPicker() } }
  item(key = "$key-body") {
    when (ConditionsDesign.look) {
      ConditionsLook.MAIN -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { conditions.forEach { ConditionRow(it, problem) } }
      else -> ConditionsBody(remember(conditions) { ConditionReadings.of(conditions) }, told, key)
    }
  }
}

/** The conditions of an Argo CD app in the same look as every other kind's; main's look keeps a notice each. */
fun LazyListScope.argoConditionsSection(conditions: List<ArgoCondition>, now: Instant) {
  if (conditions.isEmpty()) return
  item(key = "argo-c-title") { SectionTitle(stringResource(R.string.object_conditions)) { LookPicker() } }
  item(key = "argo-c-body") {
    when (ConditionsDesign.look) {
      ConditionsLook.MAIN -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { conditions.forEach { NoticeView(ArgoConditions.notice(it, now)) } }
      else -> ConditionsBody(remember(conditions) { conditions.map(ArgoConditions::reading).sortedBy { it.verdict.ordinal } }, emptySet(), "argo")
    }
  }
}

@Composable
private fun ConditionsBody(readings: List<ConditionReading>, told: Set<String>, key: String) {
  val now = remember(readings) { Instant.now() }
  when (ConditionsDesign.look) {
    ConditionsLook.TABLE -> TableLook(readings, told, now, key)
    ConditionsLook.CARDS -> CardsLook(readings, told, now, key)
    else -> TimelineLook(readings, told, now, key)
  }
}

private val Verdict.health: Health
  get() =
    when (this) {
      Verdict.BROKEN -> Health.FAIL
      Verdict.LOOK -> Health.WARN
      Verdict.WAITING -> Health.PENDING
      else -> Health.OK
    }

private fun ageOf(since: Instant?, now: Instant): String? = since?.let { ObjectFacts.age(Duration.between(it, now).coerceAtLeast(Duration.ZERO)) }

/** The reason in the cluster's words, and "see above" for a condition the page told already. */
@Composable
private fun ReasonLine(r: ConditionReading, told: Boolean, modifier: Modifier = Modifier) {
  val parts = listOfNotNull(r.reason, stringResource(R.string.conditions_see_above).takeIf { told })
  if (parts.isEmpty()) return
  Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelSmall, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** The message, cut to three lines until tapped. */
@Composable
private fun Message(message: String, key: String) {
  var open by rememberSaveable(key) { mutableStateOf(false) }
  Selectable {
    Text(
      message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = if (open) Int.MAX_VALUE else 3,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.clickable { open = !open },
    )
  }
}

/** The row that holds what is fine, folded: "4 more fine", their names after it. */
@Composable
private fun FineRow(quiet: List<ConditionReading>, all: Boolean, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(Health.OK)
    Column(Modifier.weight(1f)) {
      val count = quiet.size
      Text(if (all) pluralStringResource(R.plurals.conditions_all_fine, count, count) else pluralStringResource(R.plurals.conditions_more_fine, count, count), style = MaterialTheme.typography.bodyMedium)
      if (!open) Text(quiet.joinToString(", ") { ConditionReadings.humanize(it.type) }, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp).rotate(if (open) 270f else 90f))
  }
}

// Option A: one table, a row a condition; what is fine folds into its last row.

@Composable
private fun TableLook(readings: List<ConditionReading>, told: Set<String>, now: Instant, key: String) {
  val loud = readings.filter { !it.verdict.quiet }
  val quiet = readings.filter { it.verdict.quiet }
  var open by rememberSaveable("$key-fine") { mutableStateOf(false) }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column {
      loud.forEachIndexed { i, r ->
        if (i > 0) Hairline(Modifier.padding(start = INSET))
        TableRow(r, r.type in told, now, "$key-${r.type}")
      }
      if (quiet.isNotEmpty()) {
        if (loud.isNotEmpty()) Hairline(Modifier.padding(start = INSET))
        FineRow(quiet, all = loud.isEmpty(), open = open, onToggle = { open = !open })
        if (open) quiet.forEach { r ->
          Hairline(Modifier.padding(start = INSET))
          TableRow(r, r.type in told, now, "$key-${r.type}")
        }
      }
    }
  }
}

@Composable
private fun TableRow(r: ConditionReading, told: Boolean, now: Instant, key: String) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(r.verdict.health, Modifier.padding(top = 4.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(r.state.text(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        ageOf(r.since, now)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(start = 8.dp)) }
      }
      ReasonLine(r, told)
      if (!told && !r.verdict.quiet) r.message?.let { Message(it, key) }
    }
  }
}

// Option B: a card for each condition that asks for a person, one line for what is fine.

@Composable
private fun CardsLook(readings: List<ConditionReading>, told: Set<String>, now: Instant, key: String) {
  val cards = readings.filter { !it.verdict.quiet && it.type !in told }
  val toldRows = readings.filter { !it.verdict.quiet && it.type in told }
  val quiet = readings.filter { it.verdict.quiet }
  var open by rememberSaveable("$key-fine") { mutableStateOf(false) }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    cards.forEach { r -> ConditionCard(r, now, "$key-${r.type}") }
    toldRows.forEach { r -> CompactRow(r, told = true, now) }
    if (quiet.isNotEmpty()) {
      Column {
        FineRow(quiet, all = cards.isEmpty() && toldRows.isEmpty(), open = open, onToggle = { open = !open }, modifier = Modifier.padding(horizontal = 0.dp))
        if (open) quiet.forEach { r -> CompactRow(r, told = r.type in told, now) }
      }
    }
  }
}

@Composable
private fun ConditionCard(r: ConditionReading, now: Instant, key: String) {
  val colors = LookoutTheme.colors
  val tone =
    when (r.verdict) {
      Verdict.BROKEN -> colors.noticeCritical
      Verdict.LOOK -> colors.noticeCaution
      else -> colors.noticeNeutral
    }
  Surface(shape = Corners.card, color = tone.wash, border = BorderStroke(1.dp, tone.edge), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(r.verdict.health, size = 16.dp)
        Text(r.state.text(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        ageOf(r.since, now)?.let { Text(stringResource(R.string.conditions_since, it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      r.message?.let { Box(Modifier.padding(start = CARD_INSET)) { Message(it, key) } }
      ReasonLine(r, told = false, Modifier.padding(start = CARD_INSET))
    }
  }
}

@Composable
private fun CompactRow(r: ConditionReading, told: Boolean, now: Instant) {
  Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(r.verdict.health)
    Column(Modifier.weight(1f)) {
      Text(r.state.text(), style = MaterialTheme.typography.bodyMedium)
      ReasonLine(r, told)
    }
    ageOf(r.since, now)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary) }
  }
}

// Option C: a timeline of what changed, newest first; what has been fine for long folds at its foot.

@Composable
private fun TimelineLook(readings: List<ConditionReading>, told: Set<String>, now: Instant, key: String) {
  val recent = { r: ConditionReading -> r.since != null && Duration.between(r.since, now) < RECENT }
  val shown = readings.filter { !it.verdict.quiet || recent(it) }.sortedByDescending { it.since ?: Instant.EPOCH }
  val rest = readings.filter { it !in shown }
  var open by rememberSaveable("$key-fine") { mutableStateOf(false) }
  val entries = shown + if (open) rest.sortedByDescending { it.since ?: Instant.EPOCH } else emptyList()
  Column {
    entries.forEachIndexed { i, r -> TimelineEntry(r, r.type in told, now, last = i == entries.lastIndex && rest.isEmpty(), "$key-${r.type}") }
    if (rest.isNotEmpty()) {
      val newest = rest.mapNotNull { it.since }.maxOrNull()
      Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(INSET), contentAlignment = Alignment.Center) { HealthGlyph(Health.OK) }
        Column(Modifier.weight(1f)) {
          val count = rest.size
          Text(if (shown.isEmpty()) pluralStringResource(R.plurals.conditions_all_fine, count, count) else pluralStringResource(R.plurals.conditions_more_fine, count, count), style = MaterialTheme.typography.bodyMedium)
          val names = rest.joinToString(", ") { ConditionReadings.humanize(it.type) }
          val unchanged = ageOf(newest, now)?.let { stringResource(R.string.conditions_unchanged, it) }
          Text(listOfNotNull(unchanged, names.takeIf { !open }).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp).size(20.dp).rotate(if (open) 270f else 90f))
      }
    }
  }
}

@Composable
private fun TimelineEntry(r: ConditionReading, told: Boolean, now: Instant, last: Boolean, key: String) {
  val line = MaterialTheme.colorScheme.outlineVariant
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
    Box(
      Modifier.width(INSET).fillMaxHeight().drawBehind {
        val x = size.width / 2
        val top = 22.dp.toPx()
        // The spine runs from this entry's glyph to the next one.
        if (!last) drawLine(line, Offset(x, top + 8.dp.toPx()), Offset(x, size.height), strokeWidth = 1.dp.toPx())
      },
      contentAlignment = Alignment.TopCenter,
    ) {
      HealthGlyph(r.verdict.health, Modifier.padding(top = 16.dp))
    }
    Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 12.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(r.since?.let { stringResource(R.string.time_ago, ageOf(it, now)!!) } ?: stringResource(R.string.conditions_time_unknown), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
      Text(r.state.text(), style = MaterialTheme.typography.bodyMedium)
      ReasonLine(r, told)
      if (!told && !r.verdict.quiet) r.message?.let { Message(it, key) }
    }
  }
}

/** A fine condition that changed within this long still shows on the timeline: a recovery is news. */
private val RECENT: Duration = Duration.ofHours(24)


/** Where the words of a row start: its padding, the glyph and the gap after it. */
private val INSET = 12.dp * 3

/** Where the words of a card start under its title: the larger glyph and its gap. */
private val CARD_INSET = 16.dp + 12.dp
