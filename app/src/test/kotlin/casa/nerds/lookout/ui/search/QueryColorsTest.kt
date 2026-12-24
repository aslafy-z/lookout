package casa.nerds.lookout.ui.search

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class QueryColorsTest {
  @Test
  fun onlyWhatIsReadOrLeftOutTakesAColor() {
    val drawn = QueryColors(Color.Blue, Color.Gray).filter(AnnotatedString("ns:shop web --context prod")).text
    assertEquals("ns:shop web --context prod", drawn.text)
    assertEquals(listOf("ns:shop" to Color.Blue, "--context" to Color.Gray, "prod" to Color.Gray), drawn.spanStyles.map { drawn.text.substring(it.start, it.end) to it.item.color })
  }

  @Test
  fun severalWordsAtOnceAreAPaste() {
    assertTrue(isPaste("", "kubectl get pods"))
    assertTrue(isPaste("old query", "kubectl get pods"))
    assertFalse(isPaste("", "kubectl"))
    // A keyboard ends the word it suggests with a space.
    assertFalse(isPaste("kubectl g", "kubectl get "))
    assertFalse(isPaste("kubectl get pods", "kubectl get"))
    assertFalse(isPaste("web web", "web web web"))
  }
}
