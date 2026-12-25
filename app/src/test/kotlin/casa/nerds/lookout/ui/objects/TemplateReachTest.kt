package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.TemplateReach
import casa.nerds.lookout.kube.WriteAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a sheet says of the pods when it changes a pod template. */
class TemplateReachTest {
  private fun reach(spec: String) = TemplateReach.of(Json.parseToJsonElement("""{"spec":$spec}""").jsonObject)

  @Test
  fun aPausedDeploymentAndOnDeleteKeepTheirPods() {
    assertEquals(TemplateReach.ONCE_RESUMED, reach("""{"paused":true,"strategy":{"type":"RollingUpdate"}}"""))
    assertEquals(TemplateReach.ONCE_DELETED, reach("""{"updateStrategy":{"type":"OnDelete"}}"""))
    assertEquals(TemplateReach.ROLLOUT, reach("""{"updateStrategy":{"type":"RollingUpdate"}}"""))
    assertEquals(TemplateReach.ROLLOUT, reach("{}"))
  }

  @Test
  fun theSheetOfAChangeSaysWhenItsPodsTakeIt() {
    fun edit(reach: TemplateReach) = effectOf(WriteAction.Edit("/apis/apps/v1/namespaces/shop/statefulsets/db", "shop", "db", "1", ObjectEdit.Env("db", "LEVEL", "debug"), reach))
    assertEquals(R.string.write_edit_template_effect, edit(TemplateReach.ROLLOUT))
    assertEquals(R.string.write_edit_template_paused_effect, edit(TemplateReach.ONCE_RESUMED))
    assertEquals(R.string.write_edit_template_on_delete_effect, edit(TemplateReach.ONCE_DELETED))
  }

  @Test
  fun aRestartAndARollBackUnderOnDeleteReplaceNoPod() {
    fun restart(reach: TemplateReach) = effectOf(WriteAction.Restart("StatefulSet", "shop", "db", reach))
    assertEquals(R.string.write_restart_effect, restart(TemplateReach.ROLLOUT))
    assertEquals(R.string.write_restart_on_delete_effect, restart(TemplateReach.ONCE_DELETED))
    fun back(reach: TemplateReach) = effectOf(WriteAction.Rollback("shop", "db", "db-a", 2, emptyList(), 1, emptyList(), kind = "StatefulSet", reach = reach))
    assertEquals(R.string.write_rollback_effect, back(TemplateReach.ROLLOUT))
    assertEquals(R.string.write_rollback_on_delete_effect, back(TemplateReach.ONCE_DELETED))
  }
}
