package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.LiveEdit
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
  fun aChangeOnAnObjectAnOperatorMadeNamesItsMaker() {
    fun caution(owner: String) = makerCaution(Json.parseToJsonElement("""{"metadata":{"name":"keda-hpa-web","ownerReferences":[$owner]}}""").jsonObject)
    val said = caution("""{"apiVersion":"keda.sh/v1alpha1","kind":"ScaledObject","name":"web","controller":true}""")
    assertEquals("ScaledObject web may undo this", said?.title?.en())
    assertEquals("It made this object and keeps it as its own spec says. Make the change there to keep it.", said?.body?.en())
    assertEquals(Tone.CAUTION, said?.tone)
    assertNull("a CronJob leaves its Jobs as they are", caution("""{"apiVersion":"batch/v1","kind":"CronJob","name":"web","controller":true}"""))
    assertNull("a Node and its static pod", caution("""{"apiVersion":"v1","kind":"Node","name":"n1","controller":true}"""))
    assertNull("an owner that does not control it", caution("""{"apiVersion":"example.com/v1","kind":"Shop","name":"web"}"""))
    assertNull(caution(""))
  }

  @Test
  fun onlyAChangeGitHoldsIsCautioned() {
    assertEquals(true, heldInGit(WriteAction.Scale("Deployment", "shop", "web", 2, 3)))
    assertEquals(false, heldInGit(WriteAction.Restart("Deployment", "shop", "web")))
    assertEquals(false, heldInGit(WriteAction.RunCronJob("shop", "backup", "backup-manual-1")))
  }
}
