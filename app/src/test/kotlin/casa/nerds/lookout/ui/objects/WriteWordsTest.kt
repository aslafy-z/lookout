package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.text.MainSources
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WriteWordsTest {
  private fun said(a: WriteAction): Pair<String, String> = titleOf(a).en() to doneOf(a).en()

  private fun edit(edit: ObjectEdit) = said(WriteAction.Edit("/apis/apps/v1/namespaces/shop/deployments/web", "shop", "web", "", edit))

  @Test
  fun aSheetIsNamedAfterItsObjectAndThePageThenSaysWhatChanged() {
    assertEquals("Scale web" to "Scaled 1 → 3", said(WriteAction.Scale("Deployment", "shop", "web", 1, 3)))
    assertEquals("Restart web" to "Restart asked", said(WriteAction.Restart("Deployment", "shop", "web")))
    assertEquals("Cordon worker-1" to "Cordoned", said(WriteAction.Cordon("worker-1", cordon = true)))
    assertEquals("Suspend backup" to "Suspended", said(WriteAction.CronSuspend("shop", "backup", suspend = true)))
    assertEquals("Roll back web" to "Rollback to revision 4 asked", said(WriteAction.Rollback("shop", "web", "web-1", 5, emptyList(), 4, emptyList())))
    assertEquals("Turn auto-sync off for media" to "Auto-sync off", said(ArgoWrites.AutoSync("argocd", "media", on = false)))
  }

  @Test
  fun aForcedDeleteSaysSo() {
    fun title(force: Boolean) = titleOf(WriteAction.Delete("/api/v1/namespaces/shop/pods/web-0", "Pod", null, "shop", "web-0", "u", force)).en()
    assertEquals("Delete Pod web-0", title(force = false))
    assertEquals("Force delete Pod web-0", title(force = true))
  }

  @Test
  fun aDeleteLeavesItsEffectToTheListOfWhatGoesWithIt() {
    fun effect(kind: String, unread: Boolean = false) = deleteEffect(WriteAction.Delete("/x", kind, null, "shop", "web", "u"), unread)
    assertNull(effect("ConfigMap"))
    assertNull(effect("PersistentVolumeClaim"))
    assertEquals(R.string.delete_effect_claim, effect("PersistentVolumeClaim", unread = true))
    assertEquals(R.string.delete_effect_namespace, effect("Namespace"))
  }

  @Test
  fun anEditNamesWhatItSetsAndNeverItsValue() {
    assertEquals("Change the image of web" to "Image shop/web:1.5", edit(ObjectEdit.Image("app", "docker.io/shop/web:1.5")))
    assertEquals("Set variable TOKEN on web" to "Variable TOKEN set", edit(ObjectEdit.Env("app", "TOKEN", "s3cret")))
    assertEquals("Remove label app from web" to "Label app removed", edit(ObjectEdit.Meta(annotation = false, "app", null)))
    assertEquals("Change the resources of web" to "Limit of memory set to 512Mi", edit(ObjectEdit.Resources("app", "memory", limit = true, "512Mi")))
    assertEquals("Set key password in web" to "Key password set", edit(ObjectEdit.Data("password", "s3cret")))
  }

  /** The sheet gives the name to the title of every change, the ones of the integrations too: a title that shows none would not say what it is about. */
  @Test
  fun everyTitleShowsTheName() {
    val texts = Regex("""<string name="(\w+)">([^<]*)</string>""").findAll(MainSources.strings.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    val titles = MainSources.kotlin.filterKeys { it.endsWith("Writes.kt") || it.endsWith("SetClaims.kt") }.values.flatMap { source -> Regex("""R\.string\.(write_\w+_title)""").findAll(source).map { it.groupValues[1] } }.toSet()
    assertEquals(emptyList<String>(), titles.filter { "%1\$s" !in texts.getValue(it) })
  }
}
