package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The objects whose delete drops data that no volume claim tells: a database inside PostgreSQL, a bucket. */
class DataDeletesTest {
  private val server = FakeServer()

  private fun declared(kind: String, spec: String, status: String = """"observedGeneration":1""") =
    CloudNativePgDeletes.of(kind, Json.parseToJsonElement("""{"apiVersion":"postgresql.cnpg.io/v1","kind":"$kind","metadata":{"name":"shop"},"spec":{"name":"orders"$spec},"status":{$status}}""").jsonObject)

  @Test
  fun aDatabaseIsDroppedWhenItsPolicySaysSo() {
    val dropped = declared("Database", ""","databaseReclaimPolicy":"delete"""")
    assertEquals("CloudNativePG also drops the database orders, with its data.", dropped.warning?.en())
    assertTrue(dropped.typed)
    for (spec in listOf("", ""","databaseReclaimPolicy":"retain"""")) {
      val kept = declared("Database", spec)
      assertNull(spec, kept.warning)
      assertFalse(spec, kept.typed)
      assertEquals("The database orders stays in PostgreSQL: its databaseReclaimPolicy is retain.", kept.note?.en())
    }
    assertEquals("one never applied owns nothing", ModuleDelete(), declared("Database", ""","databaseReclaimPolicy":"delete"""", status = ""))
  }

  @Test
  fun aPublicationEndsItsReplication() {
    val dropped = declared("Publication", ""","publicationReclaimPolicy":"delete"""")
    assertEquals("CloudNativePG also drops the publication orders in PostgreSQL: the replication through it ends.", dropped.warning?.en())
    assertFalse(dropped.typed)
    assertEquals("The subscription orders stays in PostgreSQL: its subscriptionReclaimPolicy is retain.", declared("Subscription", "").note?.en())
  }

  @Test
  fun aRoleIsDroppedWithWhatSignsInWithIt() {
    val dropped = declared("DatabaseRole", ""","databaseRoleReclaimPolicy":"delete"""")
    assertEquals("CloudNativePG also drops the role orders in PostgreSQL: what signs in with it no longer can.", dropped.warning?.en())
    assertFalse(dropped.typed)
    assertEquals("The role orders stays in PostgreSQL: its databaseRoleReclaimPolicy is retain.", declared("DatabaseRole", "").note?.en())
  }

  @Test
  fun theNameIsTypedUntilTheObjectIsRead() {
    assertTrue(IntegrationModules.deletes("Database", "postgresql.cnpg.io")?.typed == true)
    assertTrue(IntegrationModules.deletes("ObjectBucketClaim", "objectbucket.io")?.typed == true)
    assertNull(IntegrationModules.deletes("Database", "example.com"))
    assertNull(IntegrationModules.deletes("ObjectBucketClaim", "example.com"))
  }

  /** What is said of a claim whose bucket has [policy], made by a StorageClass answered as [storageClass]. */
  private suspend fun claim(policy: String, storageClass: MockResponse): ModuleDelete? {
    server.dispatcher = { r ->
      when (r.target) {
        "/apis/objectbucket.io/v1alpha1/namespaces/shop/objectbucketclaims/files" ->
          MockResponse(body = """{"apiVersion":"objectbucket.io/v1alpha1","kind":"ObjectBucketClaim","metadata":{"name":"files"},"spec":{"objectBucketName":"obc-shop-files"}}""")
        "/apis/objectbucket.io/v1alpha1/objectbuckets/obc-shop-files" ->
          MockResponse(body = """{"spec":{"reclaimPolicy":"$policy","storageClassName":"buckets","endpoint":{"bucketName":"files-7f2c"}}}""")
        "/apis/storage.k8s.io/v1/storageclasses/buckets" -> storageClass
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    return IntegrationModules.deleted(kube, "ObjectBucketClaim", "objectbucket.io", "u1", "/apis/objectbucket.io/v1alpha1/namespaces/shop/objectbucketclaims/files")
  }

  @Test
  fun aClaimedBucketFollowsItsReclaimPolicy() = runTest {
    val lost = "The bucket files-7f2c is deleted too, with all it holds."
    val gone = claim("Delete", MockResponse(body = """{"parameters":{"region":"home"}}"""))
    assertEquals(lost, gone?.warning?.en())
    assertTrue(gone?.typed == true)
    assertEquals("a StorageClass that may not be read says nothing against it", lost, claim("Delete", MockResponse(code = 403, body = "{}"))?.warning?.en())
    val kept = claim("Retain", MockResponse(body = "{}"))
    assertNull(kept?.warning)
    assertEquals("The bucket files-7f2c stays: its reclaimPolicy is Retain.", kept?.note?.en())
  }

  @Test
  fun aBucketThatWasThereBeforeStays() = runTest {
    val stays = "The bucket files-7f2c stays: its StorageClass did not make it, or is gone."
    assertEquals(stays, claim("Delete", MockResponse(body = """{"parameters":{"bucketName":"files-7f2c"}}"""))?.note?.en())
    assertEquals(stays, claim("Delete", MockResponse(code = 404, body = "{}"))?.note?.en())
  }
}
