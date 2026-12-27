package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.RuleGroup
import casa.nerds.lookout.integrations.RuleState
import casa.nerds.lookout.integrations.RulesReply
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionRulesTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun rule(name: String, health: String, error: String = "", type: String = "alerting") = RuleState(name, type, health, error)

  @Test
  fun rulesThatFailToEvaluateMakeOneItemWithTheFirstError() {
    val groups =
      listOf(
        RuleGroup("k8s", listOf(rule("KubePodCrashLooping", "ok"), rule("KubeNodeNotReady", "err", "  failed to execute query: cannot connect to vmselect  "))),
        RuleGroup("records", listOf(rule("node:cpu", "err", "rec", type = "recording"))),
        RuleGroup("watch", listOf(rule("Watchdog", "unknown"))),
      )
    val item = Attention.alertRules("vmalert", groups)!!
    assertEquals(AttentionItem.AlertRules("vmalert", 1, 3, "failed to execute query: cannot connect to vmselect"), item)
    assertEquals(Severity.WARN, item.severity)
    assertEquals("AlertRules||vmalert|alert-rules", item.id.key)
  }

  @Test
  fun everyRuleFailingOrNoAnswerIsBlind() {
    val all = Attention.alertRules("Prometheus", listOf(RuleGroup("g", listOf(rule("A", "err"), rule("B", "err")))))!!
    assertTrue(all.blind)
    assertEquals(Severity.FAIL, all.severity)
    assertEquals(Reason.BLIND, all.trouble)
    assertTrue(AttentionItem.AlertRules("vmalert", 0, 0, "503").blind)
    fun said(item: AttentionItem.AlertRules) = item.title.en() to item.said.en()
    assertEquals("Alerts not evaluated" to "vmalert does not answer: no alert can fire", said(AttentionItem.AlertRules("vmalert", 0, 0, "503")))
    assertEquals("Alerts not evaluated" to "1 of 3 alert rules fail in vmalert", said(AttentionItem.AlertRules("vmalert", 1, 3, null)))
    assertEquals("Alerts not sent" to "2 alerts fire in vmalert and none reached Alertmanager", said(AttentionItem.AlertRules("vmalert", 0, 0, null, lost = 2)))
    assertEquals("Alerts not sent" to "Alertmanager does not answer: no alert is sent", said(AttentionItem.AlertRules("Alertmanager", 0, 0, null, lost = 0, down = true)))
  }

  @Test
  fun severalEnginesMakeOneItem() {
    val mimir = AttentionItem.AlertRules("Mimir", 1, 3, null)
    val prometheus = AttentionItem.AlertRules("Prometheus", 2, 10, "many-to-many")
    assertEquals(null, Attention.alertRules(emptyList<AttentionItem.AlertRules>()))
    assertEquals(mimir, Attention.alertRules(listOf(mimir)))
    assertEquals(AttentionItem.AlertRules("Mimir, Prometheus", 3, 13, "many-to-many"), Attention.alertRules(listOf(mimir, prometheus)))
    val down = AttentionItem.AlertRules("vmalert", 0, 0, "503")
    assertEquals(down, Attention.alertRules(listOf(mimir, down)))
  }

  @Test
  fun healthyRulesMakeNoItem() {
    assertNull(Attention.alertRules("vmalert", listOf(RuleGroup("g", listOf(rule("A", "ok"), rule("B", "unknown"))))))
  }

  @Test
  fun readsTheRulesApiReply() {
    val body =
      """{"status":"success","data":{"groups":[{"name":"g","file":"f","interval":30,"rules":[{"state":"inactive","name":"A","query":"up == 0","health":"err","lastError":"boom","type":"alerting","alerts":[]}]}]}}"""
    val reply = json.decodeFromString(RulesReply.serializer(), body)
    assertEquals(listOf(RuleState("A", "alerting", "err", "boom", query = "up == 0")), reply.data.groups.single().rules)
  }
}
