package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MetricsPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  @Test
  fun aVmClusterAndAFailedVmAgent() {
    val cluster =
      MetricsPages.metricsComponent(
        json(
          """{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"retentionPeriod":"6","replicationFactor":2,
          "vmstorage":{"replicaCount":3,"storage":{"volumeClaimTemplate":{"spec":{"resources":{"requests":{"storage":"50Gi"}}}}}},
          "vmselect":{"replicaCount":2},"vminsert":{"replicaCount":2,"image":{"tag":"v1.130.0-cluster"}}},"status":{"updateStatus":"operational"}}"""
        ),
        "VMCluster",
      ).en()
    assertEquals("Operational", cluster.headline)
    assertEquals(listOf(Stat("6", "retention"), Stat("2", "replication factor")), cluster.stats)
    assertEquals(Entry("vmstorage", "3 replicas · 50Gi", target = Ref("StatefulSet", "monitoring", "vmstorage-main")), cluster.entries[0])
    assertEquals(Entry("vminsert", "2 replicas · v1.130.0-cluster", target = Ref("Deployment", "monitoring", "vminsert-main")), cluster.entries[2])
    val agent =
      MetricsPages.metricsComponent(
        json("""{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"remoteWrite":[{"url":"http://vminsert-main:8480/insert/0/prometheus/api/v1/write"}],"scrapeInterval":"30s"},"status":{"updateStatus":"failed","reason":"cannot parse scrape config"}}"""),
        "VMAgent",
      ).en()
    assertEquals("cannot parse scrape config", agent.problem)
    assertEquals("Failed", agent.headline)
    assertEquals("the headline says it, no tile again", listOf("1", "1"), agent.stats.map { it.value })
    assertEquals(listOf("deployment" to Ref("Deployment", "monitoring", "vmagent-main")), agent.links)
    assertEquals("http://vminsert-main:8480/insert/0/prometheus/api/v1/write", agent.entries.single().title)
  }

  @Test
  fun aVmSingleAndAVmAlert() {
    val single = MetricsPages.metricsComponent(json("""{"metadata":{"namespace":"monitoring","name":"lookout"},"spec":{"retentionPeriod":"1y","image":{"tag":"v1.130.0"},"storage":{"resources":{"requests":{"storage":"10Gi"}},"storageClassName":"fast"}},"status":{"updateStatus":"expanding"}}"""), "VMSingle").en()
    assertEquals("Expanding", single.headline)
    assertEquals(listOf(Stat("1y", "retention"), Stat("10Gi", "storage")), single.stats)
    assertEquals(listOf("Version" to "v1.130.0", "Storage class" to "fast"), single.rows)
    val alert = MetricsPages.metricsComponent(json("""{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"evaluationInterval":"30s","datasource":{"url":"http://vmselect:8481"},"notifiers":[{"url":"http://am:9093"}]}}"""), "VMAlert").en()
    assertEquals("VMAlert", alert.headline)
    assertEquals(listOf(Stat("1", "replicas"), Stat("30s", "evaluation")), alert.stats)
    assertEquals(listOf("Datasource" to "http://vmselect:8481", "Notifiers" to "http://am:9093"), alert.rows)
  }

  @Test
  fun vmWorkloadNamesFollowTheOperatorsNaming() {
    fun targets(spec: String, kind: String) =
      MetricsPages.metricsComponent(json("""{"metadata":{"namespace":"m","name":"lab"},"spec":$spec}"""), kind).en().let { p -> p.links.map { it.second.name } + p.entries.mapNotNull { it.target?.name } }
    assertEquals(listOf("vmsingle-lab", "vmsingle-lab"), targets("{}", "VMSingle"))
    assertEquals(listOf("lab", "lab"), targets("""{"useLegacyNaming":true}""", "VMSingle"))
    assertEquals(listOf("vmselect-lab"), targets("""{"vmselect":{}}""", "VMCluster"))
    assertEquals(listOf("lab-vmselect"), targets("""{"useLegacyNaming":true,"vmselect":{}}""", "VMCluster"))
    assertEquals(listOf("vmalert-lab"), targets("{}", "VMAlert"))
    assertEquals(listOf("lab"), targets("""{"useLegacyNaming":true}""", "VMAgent"))
  }

  @Test
  fun ruleKindsCountTheirGroupsAndRules() {
    val page =
      MetricsPages.rules(
        json(
          """{"spec":{"groups":[{"name":"kubernetes-apps","interval":"30s","rules":[
          {"alert":"KubePodCrashLooping","expr":"x","for":"15m","labels":{"severity":"warning"}},{"alert":"KubePodNotReady","expr":"y"},{"record":"pod:restarts:rate5m","expr":"z"}]},
          {"name":"empty","rules":[]}]}}"""
        )
      ).en()
    assertEquals("3 rules in 2 groups", page.headline)
    assertEquals(listOf(Stat("2", "groups"), Stat("2", "alerts"), Stat("1", "records")), page.stats)
    assertEquals(Entry("kubernetes-apps", "2 alerts · 1 record · every 30s", lines = "KubePodCrashLooping · warning · for 15m\nKubePodNotReady\npod:restarts:rate5m (record)"), page.entries[0])
    assertEquals(Entry("empty", ""), page.entries[1])
  }
}
