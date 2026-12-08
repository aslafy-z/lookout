package casa.nerds.lookout.data

import casa.nerds.lookout.text.MainSources
import org.junit.Assert.assertEquals
import org.junit.Test

/** Only the device unlock makes the proof every change is sent with: no other source may build one. */
class UnlockSourceTest {

  @Test
  fun onlyTheUnlockPromptMakesAProof() {
    val making = Regex("""(?<![A-Za-z.])Unlocked\(""")
    val makers = MainSources.kotlin.filterValues { making.containsMatchIn(it) }.keys.sorted()
    assertEquals(listOf("casa/nerds/lookout/ui/components/Unlock.kt"), makers)
  }
}
