package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class PodTableTest {

  private val table =
    """
    {"kind":"Table","apiVersion":"meta.k8s.io/v1","columnDefinitions":[
      {"name":"Name","type":"string"},{"name":"Ready","type":"string"},{"name":"Status","type":"string"},
      {"name":"Restarts","type":"string"},{"name":"Age","type":"string"},{"name":"IP","type":"string"},
      {"name":"Node","type":"string"}],
     "rows":[
      {"cells":["web-1","1/1","Running","0","3d","10.0.0.5","jupiter"],"object":{"kind":"PartialObjectMetadata","metadata":{"name":"web-1","namespace":"media"}}},
      {"cells":["ml-2","0/1","CrashLoopBackOff","16 (2m ago)","1d","10.0.0.6","jupiter"],"object":{"metadata":{"name":"ml-2","namespace":"media"}}},
      {"cells":["pg-0","0/1","Pending",0,"5m","<none>","<none>"],"object":{"metadata":{"name":"pg-0","namespace":"db"}}},
      {"cells":["sidecar-3","1/2","Running",1,"1h","10.0.0.7","saturn"],"object":{"metadata":{"name":"sidecar-3","namespace":"db"}}},
      {"cells":["job-x","0/1","Completed",0,"1h","10.0.0.8","saturn"],"object":{"metadata":{"name":"job-x","namespace":"db"}}},
      {"cells":["init-y","0/1","Init:CrashLoopBackOff",4,"1h","10.0.0.9","saturn"],"object":{"metadata":{"name":"init-y","namespace":"db"}}}
     ]}
    """

  @Test
  fun readsTheLinesKubectlPrints() {
    val pods = PodTable.parse(table)
    assertEquals(listOf("web-1", "ml-2", "pg-0", "sidecar-3", "job-x", "init-y"), pods.map { it.name })
    assertEquals(listOf(PodState.OK, PodState.FAIL, PodState.PENDING, PodState.WARN, PodState.DONE, PodState.FAIL), pods.map { it.state })
    assertEquals(16, pods[1].restarts)
    assertEquals("media", pods[1].namespace)
    assertEquals(true, pods[2].unscheduled)
    assertEquals("jupiter", pods[0].node)
  }

  @Test
  fun aLineStandsInForThePodInAttention() {
    val withOwner =
      table.replace(
        """"metadata":{"name":"ml-2","namespace":"media"}""",
        """"metadata":{"name":"ml-2","namespace":"media","labels":{"pod-template-hash":"7f9"},"ownerReferences":[{"kind":"ReplicaSet","name":"ml-7f9","controller":true}]}""",
      )
    val pods = PodTable.parse(withOwner).map { it.asPod() }
    val ml = pods[1]
    assertEquals("CrashLoopBackOff", ml.problem)
    assertEquals(16, ml.restarts)
    assertEquals(WorkloadRef("Deployment", "media", "ml"), ml.workload)
    assertEquals(true, pods[2].isUnschedulable)
    assertEquals("Succeeded", pods[4].status.phase)
    assertEquals(null, pods[3].problem)
  }

  @Test
  fun restartAgeReadsTheParenthesis() {
    assertEquals(java.time.Duration.ofSeconds(5 * 60 + 49), PodTable.restartAge("157 (5m49s ago)"))
    assertEquals(java.time.Duration.ofHours(6).plusMinutes(22), PodTable.restartAge("1 (6h22m ago)"))
    assertEquals(java.time.Duration.ofDays(2).plusHours(3), PodTable.restartAge("4 (2d3h ago)"))
    assertEquals(null, PodTable.restartAge("0"))
  }

  @Test
  fun whatTheServerSendsAlongIsPassedOver() {
    val heavy =
      table.replace(
        """"metadata":{"name":"ml-2","namespace":"media"}""",
        """"metadata":{"name":"ml-2","namespace":"media","uid":"u-2","annotations":{"a":"b"},"labels":{"app":"ml"},"creationTimestamp":"2026-12-01T08:00:00Z","managedFields":[{"manager":"kubelet","fieldsV1":{"f:status":{"f:podIPs":{".":{},"k:{\"ip\":\"10.0.0.6\"}":{}}}}}]}""",
      )
    val ml = PodTable.parse(heavy)[1]
    assertEquals(PodMeta("ml-2", "media", "u-2", mapOf("app" to "ml"), creationTimestamp = "2026-12-01T08:00:00Z"), ml.meta)
    assertEquals(PodTable.parse(table).map { it.copy(meta = PodMeta()) }, PodTable.parse(heavy).map { it.copy(meta = PodMeta()) })
  }

  @Test
  fun aRowWhoseMetadataCannotBeReadKeepsItsCells() {
    val odd = table.replace(""""metadata":{"name":"pg-0","namespace":"db"}""", """"metadata":{"name":"pg-0","namespace":"db","labels":["not","a","map"]}""")
    val pods = PodTable.parse(odd)
    assertEquals(PodSummary("db", "pg-0", null, "Pending", 0, 1, 0), pods[2])
    // The other rows read as they do from a table without the odd one.
    assertEquals(PodTable.parse(table).filterIndexed { i, _ -> i != 2 }, pods.filterIndexed { i, _ -> i != 2 })
    assertEquals(PodMeta("web-1", "media"), pods[0].meta)
  }

  @Test
  fun bothWaysOfReadingATableAgree() {
    val json = casa.nerds.lookout.scale.ScaleCluster(casa.nerds.lookout.scale.ScaleSize.SMALL).podTableJson
    assertEquals(PodTable.leniently(json), PodTable.parse(json))
    assertEquals(PodTable.leniently(table), PodTable.parse(table))
    assertEquals(PodTable.parse(json), PodTable.read(json.byteInputStream()))
  }

  @Test
  fun anAnswerThatIsNoTableHasNoRows() {
    assertEquals(emptyList<PodSummary>(), PodTable.parse("""{"kind":"PodList","items":[]}"""))
  }

  @Test
  fun aRunningPodThatKeepsRestartingStaysACrashLoop() {
    fun running(restarts: Int, ago: java.time.Duration?) = PodSummary("ns", "p", "n", "Running", 1, 1, restarts, lastRestart = ago)
    val looping = running(7, java.time.Duration.ofSeconds(40))
    assertEquals(PodState.FAIL, looping.state)
    assertEquals("CrashLoopBackOff", looping.asPod().problem)
    // An old restart, or only one or two, is a pod that recovered.
    assertEquals(PodState.OK, running(7, java.time.Duration.ofMinutes(30)).state)
    assertEquals(PodState.OK, running(2, java.time.Duration.ofSeconds(40)).state)
    assertEquals(PodState.OK, running(7, null).state)
  }

  @Test
  fun aCrashLoopReadWhileItRunsShowsAsTheLoop() {
    // 5/5 Running with 898 restarts, the last 42 s ago: the line of a controller that restarts every few minutes.
    // A pod its queue holds back waits: it is not running, nor refused by the scheduler.
    val gated = PodSummary("jobs", "train-0", null, "SchedulingGated", 0, 1, 0).asPod()
    assertEquals("Pending" to false, gated.status.phase to gated.isUnschedulable)
    assertEquals(emptyList<KubePod>(), Attention.troubled(listOf(gated)))
    assertEquals("CrashLoopBackOff", PodSummary("storage", "ctrlplugin-5bbd6667f9-zfzrd", "n", "Running", 5, 5, 898, lastRestart = java.time.Duration.ofSeconds(42)).shownStatus)
    assertEquals("Running", PodSummary("storage", "mgr-a", "n", "Running", 2, 2, 8, lastRestart = java.time.Duration.ofHours(22)).shownStatus)
    assertEquals("ContainerCreating", PodSummary("monitoring", "logs-backend-0", "n", "ContainerCreating", 0, 2, 0).shownStatus)
  }

  @Test
  fun aPodAQueueHoldsIsNoTroubleByItsLineAlone() {
    val text =
      """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"Age"},{"name":"IP"},{"name":"Node"}],"rows":[
      {"cells":["train-0","0/1","SchedulingGated","0","3h","<none>","<none>"],"object":{"metadata":{"name":"train-0","namespace":"jobs","creationTimestamp":"2026-12-04T10:00:00Z"}}}]}"""
    val held = PodTable.parse(text).map { it.asPod() }
    assertEquals(listOf("Pending" to null), held.map { it.status.phase to it.unseenBy })
    assertEquals(emptyList<AttentionItem>(), Attention.items(held, emptyList(), java.time.Instant.parse("2026-12-04T13:00:00Z")))
  }

  @Test
  fun aPodAReadinessGateKeepsOutIsNotReadyThoughItsContainersAre() {
    fun line(name: String, gates: String) =
      """{"cells":["$name","1/1","Running","0","3h","10.0.0.1","n","<none>","$gates"],"object":{"metadata":{"name":"$name","namespace":"shop"}}}"""
    val columns = listOf("Name", "Ready", "Status", "Restarts", "Age", "IP", "Node", "Nominated Node", "Readiness Gates").joinToString { """{"name":"$it"}""" }
    val text = """{"kind":"Table","columnDefinitions":[$columns],"rows":[${line("out", "1/2")},${line("in", "2/2")},${line("none", "<none>")}]}"""
    val lines = PodTable.parse(text)
    assertEquals(PodTable.leniently(text), lines)
    assertEquals(listOf(PodState.WARN, PodState.OK, PodState.OK), lines.map { it.state })
    val pods = lines.map { it.asPod() }
    assertEquals(listOf(true, false, false), pods.map { it.heldOut })
    assertEquals("read whole, for since when and by which gate", listOf("out"), Attention.troubled(pods).map { it.metadata.name })
  }

  private fun row(name: String, node: String, restarts: String, age: String, status: String = "Running", namespace: String = "shop") = """{"cells":["$name","1/1","$status","$restarts","$age","10.0.0.1","$node"],"object":{"metadata":{"name":"$name","namespace":"$namespace"}}}"""

  private fun shown(vararg rows: String): Map<String, String> {
    val text = """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"Age"},{"name":"IP"},{"name":"Node"}],"rows":[${rows.joinToString()}]}"""
    assertEquals(PodTable.leniently(text), PodTable.parse(text))
    return PodTable.parse(text).associate { it.name to it.shownStatus }
  }

  @Test
  fun theRestartOfAMachineIsNoCrashOfItsPods() {
    val restarted = arrayOf(row("cni", "a", "4 (5m2s ago)", "200d", namespace = "kube-system"), row("proxy", "a", "9 (4m58s ago)", "200d"), row("web", "a", "1 (4m40s ago)", "3d"))
    val calm = row("db", "b", "0", "80d")
    assertEquals(mapOf("cni" to "Running", "proxy" to "Running", "web" to "Running", "db" to "Running"), shown(*restarted, calm))
    assertEquals("a pod that came since", "Running", shown(*restarted, row("late", "a", "0", "3m"))["cni"])
    assertEquals("one that ended before", "Running", shown(*restarted, row("job", "a", "0", "2d", "Completed"))["cni"])
    assertEquals("another ran on: the machine never stopped", "CrashLoopBackOff", shown(*restarted, row("log", "a", "2 (40d ago)", "200d"))["cni"])
    assertEquals("the first ones back, over ten minutes ago", "Running", shown(*restarted, row("first", "a", "2 (10m ago)", "200d"), row("early", "a", "0", "9m"))["cni"])
    assertEquals("two are no machine", "CrashLoopBackOff", shown(restarted[0], restarted[1])["cni"])
    assertEquals("one app, whose database is down", "CrashLoopBackOff", shown(row("api", "a", "4 (5m2s ago)", "9d"), restarted[1], restarted[2])["api"])
    assertEquals("the other machine did not restart", "CrashLoopBackOff", shown(*restarted, calm, row("loop", "b", "7 (1m ago)", "2h"))["loop"])
    assertEquals("it still waits to start again", "CrashLoopBackOff", shown(*restarted, row("loop", "a", "12 (1m ago)", "2h", "CrashLoopBackOff"))["loop"])
  }
}
