package casa.nerds.lookout.store

import casa.nerds.lookout.data.MetadataIndex
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.kube.PodSummary
import java.time.Duration
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldListsTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun <T> roundTrip(serializer: KSerializer<ReadSnapshot<T>>, value: ReadSnapshot<T>): ReadSnapshot<T> = json.decodeFromString(serializer, json.encodeToString(serializer, value))

  @Test
  fun podLinesComeBackAsTheyWereReadWhatTheyTellWorkedOutAgain() {
    val looping = PodSummary("shop", "web-1", "node-a", "Running", 0, 1, 7, "10.0.0.5", Duration.ofMinutes(2), PodMeta(labels = mapOf("app" to "web")))
    val done = PodSummary("shop", "job-1", null, "Completed", 0, 1, 0)
    val saved = ReadSnapshot(listOf(looping, done), 1_000L)
    val back = roundTrip(ReadSnapshot.serializer(ListSerializer(PodSummary.serializer())), saved)
    assertEquals(saved, back)
    assertTrue(back.value[0].crashLooping)
    assertEquals(PodState.FAIL, back.value[0].state)
    assertEquals(PodState.DONE, back.value[1].state)
    // What is worked out from the line is not written: it follows the rules of the build that reads it.
    val text = json.encodeToString(ReadSnapshot.serializer(ListSerializer(PodSummary.serializer())), saved)
    assertFalse("crashLooping" in text)
  }

  @Test
  fun nodesAndSearchsIndexComeBackAsTheyWereRead() {
    val nodes = ReadSnapshot(listOf(KubeNode(NodeMeta(name = "node-a"))), 2_000L)
    assertEquals(nodes, roundTrip(ReadSnapshot.serializer(ListSerializer(KubeNode.serializer())), nodes))
    val index = ReadSnapshot(MetadataIndex(listOf(IndexedObject("ConfigMap", "shop", "settings", labels = mapOf("app" to "web"), owners = listOf("u1"))), refused = listOf("Secret"), unread = listOf("Gateway")), 3_000L)
    assertEquals(index, roundTrip(ReadSnapshot.serializer(MetadataIndex.serializer()), index))
  }
}
