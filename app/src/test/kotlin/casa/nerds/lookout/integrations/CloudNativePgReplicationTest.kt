package casa.nerds.lookout.integrations

import casa.nerds.lookout.integrations.CloudNativePgReplication.Lag
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.text.en
import java.time.Duration
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudNativePgReplicationTest {

  private fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

  /** What a primary says of itself, with [replicas] as `name|replayed|lag`. */
  private fun status(vararg replicas: String) =
    json(
      """{"currentLsn":"42/94000000","isPrimary":true,"replicationInfo":[${
        replicas.joinToString(",") { r -> r.split('|').let { (name, at, lag) -> """{"applicationName":"$name","state":"streaming","receivedLsn":"$at","replayLsn":"$at","replayLag":"$lag"}""" } }
      }]}"""
    )

  private val lags = CloudNativePgReplication.of(status("pg-2|42/93FFFF00|00:00:00.000812", "pg-3|42/4C000000|00:01:14.5"))!!

  @Test
  fun aReplicaIsAsFarBehindAsWhatItHasNotReplayed() {
    assertEquals(mapOf("pg-2" to Lag(256, Duration.ZERO), "pg-3" to Lag(0x48000000L, Duration.ofSeconds(74))), lags)
    assertEquals("the high half counts", 0x100000000L, CloudNativePgReplication.position("1/0"))
    assertNull(CloudNativePgReplication.position("nowhere"))
    assertEquals(Duration.ofDays(2).plusHours(3), CloudNativePgReplication.time("2 days 03:00:00"))
    assertNull(CloudNativePgReplication.time(""))
    assertNull("a replica knows nothing of the others", CloudNativePgReplication.of(json("""{"receivedLsn":"42/94000000","isPrimary":false}""")))
  }

  @Test
  fun thePageSaysHowFarEachReplicaIs() {
    fun page(lags: Map<String, Lag>?) =
      CloudNativePgPages.database(
        json(
          """{"metadata":{"namespace":"media","name":"pg"},"spec":{"instances":5},"status":{"readyInstances":4,"currentPrimary":"pg-1","targetPrimary":"pg-1",
          "instanceNames":["pg-1","pg-2","pg-3","pg-4","pg-5"],"instancesStatus":{"healthy":["pg-1","pg-2","pg-3","pg-4"],"replicating":["pg-5"]}}}"""
        ),
        beside = CloudNativePgPages.Beside(null, null, lags),
      ).en()
    assertEquals(
      listOf("primary · healthy", "replica · healthy · up to date", "replica · healthy · 1.1 GiB, 1 min behind", "replica · healthy · not streaming", "replica · replicating"),
      page(lags).entries.map { it.detail },
    )
    assertEquals(listOf(false, false, true, true, false), page(lags).entries.map { it.look })
    assertEquals("nothing is made up without it", "replica · healthy", page(null).entries[2].detail)
  }

  @Test
  fun aPromotionIsWarnedOfWhatTheReplicaLacks() {
    fun caution(name: String, lags: Map<String, Lag>?) = CloudNativePgReplication.caution(name, lags)?.en()
    assertNull(caution("pg-2", lags))
    assertEquals("pg-3 is 1.1 GiB, 1 min behind: what it has not received is lost if the primary cannot hand it over.", caution("pg-3", lags))
    assertEquals("pg-4 does not stream from the primary: what it has not received is lost.", caution("pg-4", lags))
    assertEquals("How far pg-2 is behind the primary cannot be read.", caution("pg-2", null))
  }

  @Test
  fun theStatusPortIsAskedWithTlsThenWithout() = runTest {
    val asked = mutableListOf<String>()
    fun refusing(code: Int): suspend (String) -> JsonObject = { path ->
      asked += path
      if ("https:" in path) throw KubeApiException(code, "no") else status()
    }
    assertEquals(emptyMap<String, Lag>(), CloudNativePgReplication.read("media", "pg-1", refusing(502)))
    assertEquals(listOf("https", "http").map { "/api/v1/namespaces/media/pods/$it:pg-1:8000/proxy/pg/status" }, asked)
    asked.clear()
    assertNull(CloudNativePgReplication.read("media", "pg-1", refusing(403)))
    assertEquals("not allowed is not asked again", 1, asked.size)
  }
}
