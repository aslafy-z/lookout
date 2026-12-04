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
}
