package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.CreateRead
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.YamlCreate
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.SignInRequired
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateBatchTest {

  private val text =
    """
    apiVersion: v1
    kind: ConfigMap
    metadata:
      name: a
    ---
    apiVersion: apps/v1
    kind: Deployment
    metadata:
      name: b
    ---
    apiVersion: batch/v1
    kind: Job
    metadata:
      generateName: c-
    """.trimIndent()

  private fun batch() = CreateBatch((YamlCreate.read(text, null, "shop") as CreateRead.Ok).objects)

  /** A cluster that refuses the documents named in [refuse], in a dry run or for real, and records what reached it. */
  private class Cluster(val refuseCheck: Set<String> = emptySet(), val refuseSend: Set<String> = emptySet()) {
    val sent = mutableListOf<Pair<String, Boolean>>()

    suspend fun write(action: WriteAction, dryRun: Boolean): Sent {
      val create = action as WriteAction.Create
      sent += create.name to dryRun
      if (create.name in (if (dryRun) refuseCheck else refuseSend)) throw KubeApiException(409, "configmaps \"${create.name}\" already exists")
      return Sent("POST", create.path, "{}", created = if (create.name.endsWith("-")) create.name + "x7k2p" else create.name)
    }
  }

  @Test
  fun everyDocumentIsCheckedBeforeAnyIsSent() = runTest {
    val cluster = Cluster()
    val b = batch()
    b.check(cluster::write)
    assertTrue(b.accepted)
    assertEquals(listOf("a" to true, "b" to true, "c-" to true), cluster.sent)
    b.send(cluster::write)
    assertEquals(listOf("a" to false, "b" to false, "c-" to false), cluster.sent.drop(3))
    assertEquals(List(3) { CreateStep.CREATED }, b.steps.toList())
    assertTrue(b.done)
    assertNull(b.failed)
  }

  @Test
  fun aBatchIsCheckedAgainFromTheStart() = runTest {
    val b = batch()
    b.check { _, _ -> throw SignInRequired(OidcSession.LAPSED) }
    assertEquals(List(3) { CreateStep.REFUSED }, b.steps.toList())
    b.check(Cluster()::write)
    assertTrue(b.accepted)
    assertEquals("nothing left of what the first check was told", listOf(null, null, null), b.said.toList())
  }

  @Test
  fun aRefusedDryRunKeepsEverythingFromBeingSent() = runTest {
    val cluster = Cluster(refuseCheck = setOf("b"))
    val b = batch()
    b.check(cluster::write)
    assertEquals(listOf(CreateStep.ACCEPTED, CreateStep.REFUSED, CreateStep.ACCEPTED), b.steps.toList())
    assertTrue(b.said[1]!!.contains("already exists"))
    assertFalse(b.accepted)
    assertThrows(IllegalStateException::class.java) { kotlinx.coroutines.runBlocking { b.send(cluster::write) } }
    assertTrue(cluster.sent.all { it.second })
  }

  private val app =
    """
    apiVersion: v1
    kind: Namespace
    metadata:
      name: shop
    ---
    apiVersion: v1
    kind: ConfigMap
    metadata:
      name: a
      namespace: shop
    ---
    apiVersion: apps/v1
    kind: Deployment
    metadata:
      name: b
      namespace: shop
    """.trimIndent()

  /** A cluster without the namespace `shop` until it is created, which refuses the documents named in [refuse] once it is there. */
  private class Empty(val refuse: Set<String> = emptySet(), val absent: KubeApiException = KubeApiException(404, "namespaces \"shop\" not found", noNamespace = "shop"), val needs: Pair<String, String>? = null) {
    val sent = mutableListOf<Pair<String, Boolean>>()
    var there = false

    suspend fun write(action: WriteAction, dryRun: Boolean): Sent {
      val create = action as WriteAction.Create
      sent += create.name to dryRun
      if (create.name == "shop") there = there || !dryRun
      else if (!there) throw absent
      if (create.name in refuse) throw KubeApiException(403, "exceeded quota")
      if (create.name == needs?.first && (needs.second to false) !in sent) throw KubeApiException(403, "error looking up service account shop/${needs.second}: serviceaccount \"${needs.second}\" not found")
      return Sent("POST", create.path, "{}", created = create.name)
    }
  }

  private fun app() = CreateBatch((YamlCreate.read(app, null, "default") as CreateRead.Ok).objects)

  @Test
  fun whatGoesInANamespaceOfTheTextIsCheckedOnceItIsThere() = runTest {
    val cluster = Empty()
    val b = app()
    b.check(cluster::write)
    assertEquals(listOf(CreateStep.ACCEPTED, CreateStep.LATER, CreateStep.LATER), b.steps.toList())
    assertTrue(b.accepted)
    assertEquals(2, b.later)
    cluster.sent.clear()
    b.send(cluster::write)
    assertEquals("both checked before one is sent", listOf("shop" to false, "a" to true, "b" to true, "a" to false, "b" to false), cluster.sent)
    assertTrue(b.all)
  }

  @Test
  fun oneRefusedInTheNewNamespaceLeavesTheOthersUnsent() = runTest {
    val cluster = Empty(refuse = setOf("b"))
    val b = app()
    b.check(cluster::write)
    b.send(cluster::write)
    assertEquals(listOf(CreateStep.CREATED, CreateStep.NOT_SENT, CreateStep.FAILED), b.steps.toList())
    assertEquals("exceeded quota", b.said[2])
    assertTrue(b.done)
    assertEquals(listOf("shop" to false), cluster.sent.filter { !it.second })
  }

  @Test
  fun aKindTheClusterDoesNotServeKeepsTheNamespaceFromBeingSent() = runTest {
    val cluster = Empty(absent = KubeApiException(404, "404 page not found"))
    val b = app()
    b.check(cluster::write)
    assertEquals(listOf(CreateStep.ACCEPTED, CreateStep.REFUSED, CreateStep.REFUSED), b.steps.toList())
    assertFalse(b.accepted)
  }

  @Test
  fun aDocumentThatNeedsOneBeforeItIsCheckedAgainOnceThatIsThere() = runTest {
    val cluster = Empty(needs = "b" to "a")
    val b = app()
    b.check(cluster::write)
    cluster.sent.clear()
    b.send(cluster::write)
    assertEquals(listOf("shop" to false, "a" to true, "b" to true, "a" to false, "b" to true, "b" to false), cluster.sent)
    assertTrue(b.all)
    assertNull(b.said[2])
  }

  @Test
  fun aDocumentThatNeedsOneNobodyCreatesFailsAtItsTurn() = runTest {
    val cluster = Empty(needs = "b" to "gone")
    val b = app()
    b.check(cluster::write)
    b.send(cluster::write)
    assertEquals(listOf(CreateStep.CREATED, CreateStep.CREATED, CreateStep.FAILED), b.steps.toList())
    assertTrue(b.said[2].orEmpty().startsWith("error looking up service account"))
    assertTrue(b.done)
  }

  @Test
  fun aNamespaceNobodyCreatesStillRefuses() = runTest {
    val cluster = Empty()
    val b = CreateBatch((YamlCreate.read(app.substringAfter("---\n"), null, "default") as CreateRead.Ok).objects)
    b.check(cluster::write)
    assertEquals(List(2) { CreateStep.REFUSED }, b.steps.toList())
    assertFalse(b.accepted)
  }

  @Test
  fun theFirstFailureStopsTheRestAndUndoesNothing() = runTest {
    val cluster = Cluster(refuseSend = setOf("b"))
    val b = batch()
    b.check(cluster::write)
    b.send(cluster::write)
    assertEquals(listOf(CreateStep.CREATED, CreateStep.FAILED, CreateStep.NOT_SENT), b.steps.toList())
    assertEquals(listOf("a" to false, "b" to false), cluster.sent.filter { !it.second })
    assertEquals(2, b.failed)
    assertEquals(1, b.createdCount)
    org.junit.Assert.assertFalse("the text is not done with", b.all)
    assertTrue(b.done)
  }

  @Test
  fun aRequestWithoutAnAnswerIsNotToldAsFailed() = runTest {
    for ((lost, step) in listOf(SocketTimeoutException("timeout") to CreateStep.UNCONFIRMED, IOException("unexpected end of stream") to CreateStep.UNCONFIRMED, ConnectException("refused") to CreateStep.FAILED)) {
      val cluster = Cluster()
      val b = batch()
      b.check(cluster::write)
      b.send { action, dryRun -> if (action.name == "b") throw lost else cluster.write(action, dryRun) }
      assertEquals(lost.toString(), listOf(CreateStep.CREATED, step, CreateStep.NOT_SENT), b.steps.toList())
      assertEquals(2.takeIf { step == CreateStep.UNCONFIRMED }, b.unconfirmed)
      assertEquals(2.takeIf { step == CreateStep.FAILED }, b.failed)
      assertNull("no page to open: its name is not known", b.key(1))
      assertTrue(b.done)
    }
  }

  @Test
  fun aCreatedObjectOpensUnderTheNameTheServerGaveIt() = runTest {
    val b = batch()
    val cluster = Cluster()
    b.check(cluster::write)
    assertNull(b.key(0))
    b.send(cluster::write)
    assertEquals(ObjectKey("ConfigMap", "shop", "a"), b.key(0))
    assertEquals(ObjectKey("Job", "shop", "c-x7k2p"), b.key(2))
  }
}
