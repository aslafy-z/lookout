package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import casa.nerds.lookout.kube.SchemaSkeleton.Hint
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlGhostsTest {

  private val ghosts = YamlGhosts(mapOf("  name:" to Hint("name", "<name>"), "    - image:" to Hint("image", "<image>"), "    -" to Hint("args", "<args>")))

  // Line 2 is "  name: ", line 4 "    - image: ", line 6 "    - ".
  private val text = "metadata:\n  name: \nspec:\n    - image: \n  args:\n    - \n"

  @Test
  fun aHintShowsAfterAnEmptyValueOnly() {
    val shown = ghosts.of(text)
    assertEquals(listOf(2, 4, 6), shown.map { it.line })
    assertEquals(text.indexOf("  name: ") + "  name: ".length, shown[0].offset)
    assertTrue(ghosts.of(text.replace("  name: ", "  name: web")).none { it.field == "name" })
  }

  @Test
  fun aKeyWithLinesUnderItShowsNoHint() {
    assertTrue(ghosts.of("metadata:\n  name: \n    first: a\n").isEmpty())
  }

  @Test
  fun theDrawnTextMapsBackToTheText() {
    val shown = ghosts.of(text)
    val drawn = ghosts.drawn(AnnotatedString(text), shown, SpanStyle()).text
    assertEquals("metadata:\n  name: <name>\nspec:\n    - image: <image>\n  args:\n    - <args>\n", drawn)
    val mapping = ghosts.mapping(text, shown)
    val end = shown[0].offset
    // Up to the end of the line, positions are the same; after a hint, they move by its length.
    assertEquals(end, mapping.originalToTransformed(end))
    assertEquals(end + 1 + "<name>".length, mapping.originalToTransformed(end + 1))
    // A position inside a hint, or right after it, is the end of its line.
    assertEquals(end, mapping.transformedToOriginal(end + 3))
    assertEquals(end, mapping.transformedToOriginal(end + "<name>".length))
    assertEquals(end + 1, mapping.transformedToOriginal(end + "<name>".length + 1))
    for (o in 0..text.length) assertEquals(o, mapping.transformedToOriginal(mapping.originalToTransformed(o)))
  }

  @Test
  fun aTapOnALineWithAHintPutsTheCursorAfterTheKey() {
    val now = TextFieldValue(text, TextRange(0))
    val onKey = ghosts.snap(now, TextFieldValue(text, TextRange(text.indexOf("name"))))
    assertEquals(TextRange(ghosts.of(text)[0].offset), onKey.selection)
    // A selection, and a line without a hint, are left as they are.
    val selected = TextFieldValue(text, TextRange(text.indexOf("name"), text.indexOf("name") + 4))
    assertEquals(selected, ghosts.snap(now, selected))
    val elsewhere = TextFieldValue(text, TextRange(text.indexOf("spec")))
    assertEquals(elsewhere, ghosts.snap(now, elsewhere))
  }

  @Test
  fun goingToALineWithAHintPutsTheCursorAfterTheKey() {
    val draft = YamlDraft(JsonObject(emptyMap()), text, ghosts)
    draft.goTo(2)
    assertEquals(TextRange(ghosts.of(text)[0].offset), draft.value.selection)
    draft.goTo(3)
    assertEquals(TextRange(text.indexOf("spec")), draft.value.selection)
  }

  @Test
  fun typingHidesTheHintAndDeletingBackShowsIt() {
    val draft = YamlDraft(JsonObject(emptyMap()), text, ghosts)
    val end = ghosts.of(text)[0].offset
    draft.type(TextFieldValue(text, TextRange(text.indexOf("name"))))
    assertEquals(TextRange(end), draft.value.selection)
    val typed = text.substring(0, end) + "w" + text.substring(end)
    draft.type(TextFieldValue(typed, TextRange(end + 1)))
    assertTrue(ghosts.of(draft.value.text).none { it.field == "name" })
    draft.type(TextFieldValue(text, TextRange(end)))
    assertEquals("name", ghosts.of(draft.value.text).first().field)
    // Undo walks the text alone: no hint is ever in it.
    while (draft.canUndo) {
      draft.undo()
      assertTrue("<name>" !in draft.value.text)
    }
    assertEquals(text, draft.value.text)
  }
}
