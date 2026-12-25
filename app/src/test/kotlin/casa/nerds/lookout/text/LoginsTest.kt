package casa.nerds.lookout.text

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoStatus
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.kube.ObjectReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** No text drawn from a cluster shows the login of an address; what only looks like one stays. */
class LoginsTest {
  private val failed = "unable to list remote for 'https://bot:example@git.example.com/web': authentication required"
  private val shown = "unable to list remote for 'https://<hidden>@git.example.com/web': authentication required"

  @Test
  fun theLoginOfAnAddressIsHidden() {
    for ((said, told) in
      listOf(
        failed to shown,
        "postgres://web:ex@mple@db/web" to "postgres://<hidden>@db/web",
        "amqp://:example@first,amqp://shop:example@second" to "amqp://<hidden>@first,amqp://<hidden>@second",
        "https://abcdefghij0123456789@git.example/web" to "https://<hidden>@git.example/web",
        "nats://abcdefghij0123456789@nats:4222" to "nats://<hidden>@nats:4222",
      )) assertEquals(told, Logins.hidden(said))
  }

  @Test
  fun whatHoldsNoLoginStays() {
    for (said in
      listOf(
        shown,
        "ssh://git@git.example:22/web",
        "http://shop:•••@proxy.example:3128",
        "s3://the-backups-of-the-cluster@eu-west-1/",
        "azblob://the-backups-of-the-cluster@core.windows.net/",
        "https://git.example:8443/web@v1.2",
        "docker-pullable://docker.io/library/nginx@sha256:abc",
        "see https://docs.example/a or ask ops@example.com",
        """{"url":"http://metrics:9090","owner":"ops@example.com"}""",
        "'http://metrics:9090','ops@example.com'",
      )) assertEquals(said, Logins.hidden(said))
  }

  @Test
  fun everyWayToMakeATextHidesIt() {
    assertEquals(raw(shown), raw(failed))
    assertEquals(txt(R.string.state_ready, shown, 3), txt(R.string.state_ready, failed, 3))
    assertEquals(plural(R.plurals.keda_paused_at, 2, shown), plural(R.plurals.keda_paused_at, 2, failed))
    assertEquals(raw("a: ") + shown, raw("a: ") + failed)
    assertEquals(raw(shown), IllegalStateException(failed).txt())
  }

  @Test
  fun aTextKeptByAnotherVersionHidesIt() {
    assertEquals(raw(shown), Json.decodeFromString(TxtSerializer, "\"$failed\""))
    assertEquals(raw(shown), Json.decodeFromString(TxtSerializer, "\"$shown\""))
  }

  @Test
  fun anAppOfArgoCdSaysNoLogin() {
    val said = """"message":"$failed""""
    val app =
      Json.decodeFromString(
        ArgoStatus.serializer(),
        """{"health":{$said},"conditions":[{"type":"ComparisonError",$said}],"operationState":{"phase":"Failed",$said,"syncResult":{"resources":[{"kind":"Job","name":"a",$said}]}}}""",
      )
    val operation = app.operationState
    assertEquals(List(4) { shown }, listOf(app.health.message, app.conditions.single().message, operation?.message, operation?.syncResult?.resources?.single()?.message))
    assertNull(Json.decodeFromString(ArgoStatus.serializer(), """{"health":{"message":null}}""").health.message)
  }

  @Test
  fun aConditionAndAnEventOfAnyKindHideIt() {
    val obj = Json.parseToJsonElement("""{"kind":"GitRepository","status":{"conditions":[{"type":"Ready","status":"False","reason":"GitOperationFailed","message":"$failed"}]}}""").jsonObject
    assertEquals(shown, ObjectFacts.conditions(obj).single().message)
    assertEquals(shown, KubeEvent(ObjectMeta(name = "e"), ObjectReference(kind = "GitRepository", name = "web", namespace = "shop"), message = failed).said)
  }
}
