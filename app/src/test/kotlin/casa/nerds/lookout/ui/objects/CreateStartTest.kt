package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CreateStartTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  @Test
  fun aNamespaceOffersToCreateInIt() {
    val start = createStart(ObjectKey("Namespace", null, "shop"), obj("""{"kind":"Namespace"}"""))!!
    assertEquals("shop", start.namespace)
    assertNull(start.from)
  }

  @Test
  fun anyOtherObjectOffersACopyOfItselfInItsNamespace() {
    val deployment = obj("""{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop"}}""")
    val start = createStart(ObjectKey("Deployment", "shop", "web"), deployment)!!
    assertEquals("shop", start.namespace)
    assertEquals(deployment, start.from)
  }

  @Test
  fun anObjectThatIsGoneIsMadeAgainUnlessItIsASecretOrAControllerMadeIt() {
    val job = obj("""{"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"seed","namespace":"shop"}}""")
    val key = ObjectKey("Job", "shop", "seed")
    val start = createAgain(key, job)!!
    assertEquals(job, start.from)
    assertEquals(true, start.again)
    // A copy being written keeps its text apart from this one.
    assertNotEquals(createStart(key, job)!!.id, start.id)
    assertNull(createAgain(key, obj("""{"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"seed","ownerReferences":[{"kind":"CronJob","name":"seed","controller":true}]}}""")))
    assertNull(createAgain(ObjectKey("Secret", "shop", "tls"), obj("""{"apiVersion":"v1","kind":"Secret"}""")))
    assertNull(createAgain(key, null))
  }

  @Test
  fun aSecretIsNotCopiedNorAnObjectThePageCannotChange() {
    assertNull(createStart(ObjectKey("Secret", "shop", "tls"), obj("""{"apiVersion":"v1","kind":"Secret"}""")))
    assertNull(createStart(ObjectKey("ReplicaSet", "shop", "web-7d9f"), null))
  }
}
