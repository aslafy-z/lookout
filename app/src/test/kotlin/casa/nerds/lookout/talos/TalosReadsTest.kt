package casa.nerds.lookout.talos

import java.util.Collections
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import cosi.resource.ResourceOuterClass
import cosi.resource.StateOuterClass
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is sent for a type, and when, against a channel that records every call and answers each with one resource. */
class TalosReadsTest {
  /** Every call the channel saw, and every unlock asked, in order. */
  // Calls of revealEach arrive from several OkHttp threads at once.
  private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())

  private val channel = Interceptor { chain ->
    val request = chain.request()
    val method = request.url.encodedPath.removePrefix("/")
    val message = Grpc.unframe(Buffer().also { request.body!!.writeTo(it) }.readByteArray()).first()
    val (namespace, type, id) =
      when (method) {
        "cosi.resource.State/List" -> StateOuterClass.ListRequest.parseFrom(message).let { Triple(it.namespace, it.type, null) }
        "cosi.resource.State/Get" -> StateOuterClass.GetRequest.parseFrom(message).let { Triple(it.namespace, it.type, it.id) }
        "cosi.resource.State/Watch" -> StateOuterClass.WatchRequest.parseFrom(message).let { Triple(it.namespace, it.type, it.id.ifEmpty { null }) }
        else -> error("unexpected call $method")
      }
    assertEquals("accept", request.header("x-talos-dev-redact"))
    seen += listOfNotNull(method.substringAfter('/'), namespace, type, id, request.header("node")).joinToString(" ")
    val resource = ResourceOuterClass.Resource.newBuilder().setMetadata(ResourceOuterClass.Metadata.newBuilder().setNamespace(namespace).setType(type).setId(id ?: "r1")).build()
    val answer =
      when (method) {
        "cosi.resource.State/List" -> StateOuterClass.ListResponse.newBuilder().setResource(resource).build().toByteArray()
        "cosi.resource.State/Get" -> StateOuterClass.GetResponse.newBuilder().setResource(resource).build().toByteArray()
        else -> StateOuterClass.WatchResponse.newBuilder().addEvent(StateOuterClass.Event.newBuilder().setEventType(StateOuterClass.EventType.BOOTSTRAPPED)).build().toByteArray()
      }
    val body = Buffer().write(Grpc.frame(answer))
    Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK").header("grpc-status", "0").body(body.asResponseBody(Grpc.GRPC, body.size)).build()
  }

  private val client = TalosClient(Grpc("https://talos.invalid:50000", OkHttpClient.Builder().addInterceptor(channel).build()))
  private val catalog = TalosCatalog.of((Definitions.all + MANIFESTS + TOKENS).mapIndexed { i, s -> CosiResource("rd$i", s) })

  private fun reads(demo: Boolean = false) = TalosReads({ catalog }, { client }, demo)

  private val unlock: suspend () -> Unit = { seen += "unlock" }
  private val refused: suspend () -> Unit = {
    seen += "unlock"
    throw TxtException(raw("not confirmed"))
  }

  private val lockedIds = listOf("OSRootSecrets.secrets.talos.dev", "TrustdCertificates.secrets.talos.dev", "MachineConfigs.config.talos.dev", "KubeSpanIdentities.kubespan.talos.dev", "Manifests.kubernetes.talos.dev", "UniqueMachineTokens.runtime.talos.dev")

  private fun type(id: String) = catalog.find(id)!!

  @Test
  fun aKeptReadOfATypeThatHoldsSecretsSendsNothing() = runBlocking {
    for (id in lockedIds) {
      val type = type(id)
      assertTrue(id, runCatching { reads().list("10.5.0.2", type) }.exceptionOrNull() is TalosLocked)
      assertTrue(id, runCatching { reads().get("10.5.0.2", type, "x") }.exceptionOrNull() is TalosLocked)
      assertTrue(id, runCatching { reads().watch("10.5.0.2", type, null).toList() }.exceptionOrNull() is TalosLocked)
      assertTrue(id, runCatching { reads().watch("10.5.0.2", type, "x").toList() }.exceptionOrNull() is TalosLocked)
    }
    assertEquals(emptyList<String>(), seen)
  }

  @Test
  fun aTypeCannotBeDressedUpByItsCaller() = runBlocking {
    // The definition sent with is the catalog's: a caller's copy that says otherwise changes nothing.
    val forged = type("OSRootSecrets.secrets.talos.dev").copy(defaultNamespace = "runtime", sensitive = false)
    assertTrue(runCatching { reads().list(null, forged) }.exceptionOrNull() is TalosLocked)
    assertTrue(runCatching { reads().list(null, forged.copy(type = "Unknown.example.dev")) }.exceptionOrNull() is TalosRefused)
    assertEquals(emptyList<String>(), seen)
  }

  @Test
  fun aKeptReadOfAnOrdinaryTypeGoesOutWithTheCatalogsNamespace() = runBlocking {
    val members = type("Members.cluster.talos.dev").copy(defaultNamespace = "elsewhere")
    assertEquals(listOf("r1"), reads().list("10.5.0.2", members).map { it.id })
    assertEquals("m1", reads().get(null, members, "m1")?.id)
    reads().watch("10.5.0.3", members, null).toList()
    assertEquals(listOf("List cluster Members.cluster.talos.dev 10.5.0.2", "Get cluster Members.cluster.talos.dev m1", "Watch cluster Members.cluster.talos.dev 10.5.0.3"), seen)
  }

  @Test
  fun aRevealAsksTheUnlockBeforeAnyCall() = runBlocking {
    val list = reads().reveal("10.5.0.2", type("OSRootSecrets.secrets.talos.dev"), null, unlock)
    assertEquals(listOf("r1"), list.map { it.id })
    val one = reads().reveal(null, type("MachineConfigs.config.talos.dev"), "v1alpha1", unlock)
    assertEquals(listOf("v1alpha1"), one.map { it.id })
    assertEquals(listOf("unlock", "List secrets OSRootSecrets.secrets.talos.dev 10.5.0.2", "unlock", "Get config MachineConfigs.config.talos.dev v1alpha1"), seen)
  }

  @Test
  fun anUnlockNotGivenSendsNothing() = runBlocking {
    val e = runCatching { reads().reveal("10.5.0.2", type("Manifests.kubernetes.talos.dev"), null, refused) }.exceptionOrNull()
    assertEquals("not confirmed", (e as TxtException).en())
    assertEquals(listOf("unlock"), seen)
  }

  @Test
  fun aTypeTheCatalogDoesNotHoldIsRefusedBeforeTheUnlock() = runBlocking {
    val unknown = type("OSRootSecrets.secrets.talos.dev").copy(type = "Unknown.example.dev")
    assertTrue(runCatching { reads().reveal(null, unknown, null, unlock) }.exceptionOrNull() is TalosRefused)
    assertEquals(emptyList<String>(), seen)
  }

  @Test
  fun theDemoRevealsNothingAndAsksNothing() = runBlocking {
    for (id in lockedIds) {
      val e = runCatching { reads(demo = true).reveal(null, type(id), null, unlock) }.exceptionOrNull()
      assertEquals(id, "The demo cluster holds no secrets.", (e as TxtException).en())
    }
    assertEquals(emptyList<String>(), seen)
  }

  @Test
  fun theFleetTakesOneUnlockThenReadsEachMachine() = runBlocking {
    val read = reads().revealEach(listOf("10.5.0.2", "10.5.0.3"), type("UniqueMachineTokens.runtime.talos.dev"), unlock)
    assertEquals(listOf("r1"), read.getValue("10.5.0.3").getOrThrow().map { it.id })
    assertEquals("unlock", seen.first())
    assertEquals(setOf("List runtime UniqueMachineTokens.runtime.talos.dev 10.5.0.2", "List runtime UniqueMachineTokens.runtime.talos.dev 10.5.0.3"), seen.drop(1).toSet())
    seen.clear()
    assertTrue(runCatching { reads().revealEach(listOf("10.5.0.2"), type("UniqueMachineTokens.runtime.talos.dev"), refused) }.isFailure)
    assertEquals(listOf("unlock"), seen)
  }

  private companion object {
    val MANIFESTS = Definitions.spec("Manifests.kubernetes.talos.dev", "controlplane", listOf("manifest", "manifests"))
    val TOKENS = Definitions.spec("UniqueMachineTokens.runtime.talos.dev", "runtime", listOf("uniquemachinetoken", "uniquemachinetokens"))
  }
}
