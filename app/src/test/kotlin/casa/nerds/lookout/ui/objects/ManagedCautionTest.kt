package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.LiveEdit
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class ManagedCautionTest {

  @Test
  fun theSheetOfAChangeCautionsWithTheWordsOfTheOwner() {
    val caution = managedCaution(LiveEdit(raw("the banner"), raw("undone"), raw("change it in Git")))
    assertEquals("undone", caution.title.en())
    assertEquals("change it in Git", caution.body?.en())
    assertEquals(Tone.CAUTION, caution.tone)
    assertEquals(Presentation.INLINE, caution.presentation)
  }

  @Test
  fun onlyAChangeGitHoldsIsCautioned() {
    assertEquals(true, heldInGit(WriteAction.Scale("Deployment", "shop", "web", 2, 3)))
    assertEquals(false, heldInGit(WriteAction.Restart("Deployment", "shop", "web")))
    assertEquals(false, heldInGit(WriteAction.RunCronJob("shop", "backup", "backup-manual-1")))
  }
}
