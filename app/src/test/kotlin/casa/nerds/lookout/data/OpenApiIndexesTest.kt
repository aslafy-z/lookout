package casa.nerds.lookout.data

import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpenApiIndexesTest {
  private val apps = javaClass.getResource("/openapi/apps-v1.json")!!.readText()

  /** A reader of documents that counts what it fetched, by path. */
  private class Reader(private val text: String) {
    val fetched = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null

    suspend fun read(path: String): String {
      fetched += path
      gate?.await()
      return text
    }
  }

  private fun TestScope.indexes() = OpenApiIndexes(backgroundScope, ttl = 60_000, kept = 2, indexing = EmptyCoroutineContext)

  @Test
  fun twoKindsOfOneGroupShareOneFetch() = runTest {
    val reader = Reader(apps)
    val indexes = indexes()
    val first = indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    val second = indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    assertNotNull(first)
    assertSame(first, second)
    assertEquals(listOf("/openapi/v3/apis/apps/v1"), reader.fetched)
  }

  @Test
  fun asksWhileTheDocumentIsOnItsWayWaitForThatFetch() = runTest {
    val reader = Reader(apps).apply { gate = CompletableDeferred() }
    val indexes = indexes()
    val asks = List(3) { async { indexes.of("/openapi/v3/apis/apps/v1", reader::read) } }
    runCurrent()
    reader.gate!!.complete(Unit)
    val found = asks.awaitAll()
    assertEquals(1, reader.fetched.size)
    assertSame(found[0], found[2])
  }

  @Test
  fun aDocumentIsFetchedAgainOnceItsTimeIsOver() = runTest {
    val reader = Reader(apps)
    val indexes = indexes()
    indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    advanceTimeBy(59_000)
    indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    assertEquals(1, reader.fetched.size)
    advanceTimeBy(2_000)
    indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    assertEquals(2, reader.fetched.size)
  }

  @Test
  fun eachGroupVersionHasItsOwnDocumentAndOnlyTheLastAreKept() = runTest {
    val reader = Reader(apps)
    val indexes = indexes()
    listOf("/openapi/v3/api/v1", "/openapi/v3/apis/apps/v1", "/openapi/v3/apis/batch/v1").forEach { indexes.of(it, reader::read) }
    assertEquals(3, reader.fetched.size)
    // Past the bound, the one asked first went first.
    indexes.of("/openapi/v3/apis/batch/v1", reader::read)
    indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    assertEquals(3, reader.fetched.size)
    indexes.of("/openapi/v3/api/v1", reader::read)
    assertEquals(4, reader.fetched.size)
  }

  @Test
  fun aClearForgetsEveryDocument() = runTest {
    val reader = Reader(apps)
    val indexes = indexes()
    indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    indexes.clear()
    indexes.of("/openapi/v3/apis/apps/v1", reader::read)
    assertEquals(2, reader.fetched.size)
  }

  @Test
  fun aFailedFetchIsNotKept() = runTest {
    var fails = true
    var fetches = 0
    val indexes = indexes()
    val read: suspend (String) -> String = {
      fetches++
      if (fails) throw IOException("offline") else apps
    }
    try {
      indexes.of("/openapi/v3/apis/apps/v1", read)
      fail("the failure is thrown")
    } catch (e: IOException) {
      assertEquals("offline", e.message)
    }
    fails = false
    assertNotNull(indexes.of("/openapi/v3/apis/apps/v1", read))
    assertEquals(2, fetches)
  }

  @Test
  fun aTextThatIsNoDocumentGivesNoIndex() = runTest {
    val reader = Reader("""{"kind":"Status"}""")
    assertNull(indexes().of("/openapi/v3/apis/apps/v1", reader::read))
  }
}
