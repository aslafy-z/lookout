package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManagedFieldsTest {

  private val json = Json { ignoreUnknownKeys = true }

  private val fields =
    """[
      {"manager":"kubelet","time":"2026-12-04T09:00:00Z","fieldsV1":{"f:status":{"f:conditions":{}}}},
      {"manager":"kubectl-cordon","time":"2026-12-04T10:00:00Z","fieldsV1":{"f:spec":{"f:unschedulable":{}}}},
      {"manager":"kube-controller-manager","time":"2026-12-04T10:00:01Z","fieldsV1":{"f:spec":{"f:taints":{}}}},
      {"manager":"lookout","time":"2026-12-04T11:00:00Z","fieldsV1":{"f:metadata":{"f:labels":{}},"f:spec":{"f:unschedulable":{}}}}
    ]"""

  @Test
  fun theEarliestWriterOfAFieldTellsSinceWhen() {
    assertEquals("2026-12-04T10:00:00Z", ManagedFields.since(json.parseToJsonElement(fields), "spec", "unschedulable"))
    assertEquals("2026-12-04T10:00:01Z", ManagedFields.since(json.parseToJsonElement(fields), "spec", "taints"))
    assertNull(ManagedFields.since(json.parseToJsonElement(fields), "spec", "suspend"))
    assertNull(ManagedFields.since(null, "spec", "unschedulable"))
  }

  @Test
  fun aNodeKeepsOnlyWhenItWasCordonedAndTainted() {
    val node = json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"n1","managedFields":$fields},"spec":{"unschedulable":true,"taints":[{"key":"node.kubernetes.io/unschedulable","effect":"NoSchedule"}]}}""")
    assertEquals(NodeWrites("2026-12-04T10:00:00Z", taints = "2026-12-04T10:00:01Z"), node.metadata.writes)
    assertEquals(Instant.parse("2026-12-04T10:00:00Z"), node.cordonedSince)
    // What Now saves on disk reads back the same.
    assertEquals(node, json.decodeFromString(KubeNode.serializer(), json.encodeToString(KubeNode.serializer(), node)))
  }

  @Test
  fun theTaintTimeComesFirstAndANodeThatIsOpenHasNone() {
    val tainted = json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"n1","managedFields":$fields},"spec":{"unschedulable":true,"taints":[{"key":"node.kubernetes.io/unschedulable","effect":"NoSchedule","timeAdded":"2026-12-04T08:00:00Z"}]}}""")
    assertEquals(Instant.parse("2026-12-04T08:00:00Z"), tainted.cordonedSince)
    val open = json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"n1","managedFields":$fields},"spec":{}}""")
    assertNull(open.cordonedSince)
    assertNull(json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"n1"},"spec":{"unschedulable":true}}""").cordonedSince)
  }
}
