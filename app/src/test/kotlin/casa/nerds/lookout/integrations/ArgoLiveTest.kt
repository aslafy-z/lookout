package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.kube.Kept
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArgoLiveTest {

  private val json = Json { ignoreUnknownKeys = true }

  /** An app [name] at [sync], its operation at [phase] when it has one. */
  private fun app(name: String, sync: String = "Synced", phase: String? = null): ArgoApp =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"$name","namespace":"argocd"},"status":{"sync":{"status":"$sync"},"health":{"status":"Healthy"}${phase?.let { ""","operationState":{"phase":"$it","startedAt":"2026-12-09T10:00:00Z"}""" }.orEmpty()}}}""",
    )

  private fun names(l: Loaded<List<ArgoApp>>) = l.value.orEmpty().map { "${it.metadata.name}:${it.sync}" }

  @Test
  fun anAppUnderWayIsToldAsItsWatchTellsItUntilAReadAfterItsEnd() = runTest {
    val listed = MutableStateFlow(Loaded(listOf(app("shop", "OutOfSync", "Running"), app("web")), fetchedAt = 1))
    var stale = 0
    val watched = mutableListOf<String>()
    val watch = { a: ArgoApp ->
      watched += a.metadata.name
      flow {
        emit(app("shop", "OutOfSync", "Running"))
        delay(100)
        emit(app("shop", "Synced", "Running"))
        delay(100)
        emit(app("shop", "Synced", "Succeeded"))
      }
    }
    val told = mutableListOf<Loaded<List<ArgoApp>>>()
    backgroundScope.launch { argoLive(listed, watch, { it.busy }, { stale++ }, { currentTime }).collect { told += it } }
    // Work of the background scope runs as time passes, not on advanceUntilIdle.
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(listOf("shop"), watched)
    assertEquals(listOf("shop:Synced", "web:Synced"), names(told.last()))
    assertEquals("Succeeded", told.last().value!!.first().status.operationState?.phase)
    assertEquals(1, stale)
    // A read made before the end still shows the app as its watch told it last.
    listed.value = Loaded(listOf(app("shop", "OutOfSync", "Running"), app("web")), fetchedAt = 150)
    runCurrent()
    assertEquals(listOf("shop:Synced", "web:Synced"), names(told.last()))
    // One made after it tells it; the app is at rest, so no watch starts again.
    listed.value = Loaded(listOf(app("shop", "Synced", "Succeeded"), app("web", "OutOfSync")), fetchedAt = 1_000)
    runCurrent()
    assertEquals(listOf("shop:Synced", "web:OutOfSync"), names(told.last()))
    assertEquals(listOf("shop"), watched)
  }

  @Test
  fun aListWithAnAppUnderWayStillCountsWhatCouldNotBeRead() = runTest {
    val listed = MutableStateFlow(Loaded<List<ArgoApp>>(Kept(listOf(app("shop", "OutOfSync", "Running")), unread = 2), fetchedAt = 1))
    val watch = { _: ArgoApp ->
      flow<ArgoApp?> {
        emit(app("shop", "Synced", "Running"))
        awaitCancellation()
      }
    }
    val told = mutableListOf<Loaded<List<ArgoApp>>>()
    backgroundScope.launch { argoLive(listed, watch, { it.busy }, {}, { currentTime }).collect { told += it } }
    runCurrent()
    assertEquals(listOf("shop:Synced"), names(told.last()))
    assertEquals(2, Kept.unread(told.last().value))
  }

  @Test
  fun atMostSoManyAppsAreWatchedAtOnce() = runTest {
    val listed = MutableStateFlow(Loaded(listOf(app("a", phase = "Running"), app("b", phase = "Running"), app("c")), fetchedAt = 1))
    val watched = mutableListOf<String>()
    val watch = { a: ArgoApp ->
      watched += a.metadata.name
      flow<ArgoApp?> { awaitCancellation() }
    }
    backgroundScope.launch { argoLive(listed, watch, { it.busy }, {}, { currentTime }, most = 1).collect {} }
    runCurrent()
    assertEquals(listOf("a"), watched)
  }

  @Test
  fun anAppGoneFromItsWatchIsToldAsTheListReadsIt() = runTest {
    val listed = MutableStateFlow(Loaded(listOf(app("shop", "OutOfSync", "Running")), fetchedAt = 1))
    var stale = 0
    val watch = { _: ArgoApp -> flow<ArgoApp?> { emit(app("shop", "Synced", "Running")); delay(10); emit(null) } }
    val told = mutableListOf<Loaded<List<ArgoApp>>>()
    backgroundScope.launch { argoLive(listed, watch, { it.busy }, { stale++ }, { currentTime }).collect { told += it } }
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(listOf("shop:OutOfSync"), names(told.last()))
    assertEquals(1, stale)
  }
}
