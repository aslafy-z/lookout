package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Group
import casa.nerds.lookout.kube.EditForm
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The form of an object the cluster goes on changing under it. */
class EditFormStateTest {
  private val replicas = Field(listOf("spec", "replicas"), "replicas", ValueType.INTEGER, optional = true)
  private val paused = Field(listOf("spec", "paused"), "paused", ValueType.BOOLEAN, optional = true)

  private fun start(count: Int, stopped: Boolean = false) =
    EditForm.Start(Json.parseToJsonElement("""{"spec":{"replicas":$count,"paused":$stopped}}""").jsonObject, listOf(replicas, paused), emptyList(), mapOf(replicas.id to "$count", paused.id to "$stopped"))

  @Test
  fun anItemGoesWithTheOnesInsideIt() {
    fun item(id: String) = Field("$id.name".split('.'), "name", ValueType.TEXT, group = Group(id, "item"))
    val web = item("spec.containers.[1]")
    val env = item("spec.containers.[1].env.[0]")
    val other = item("spec.containers.[10]")
    val state = CreateFormState(added = listOf(web, env, other))
    state.remove(web.group!!)
    assertEquals(listOf(other), state.added)
  }

  @Test
  fun aFormNobodyTypedInFollowsTheCluster() {
    val state = CreateFormState.of(start(2))
    assertTrue(state.untouched)
    state.follow(start(3))
    assertEquals("3", state[replicas])
    assertTrue(state.untouched)
  }

  @Test
  fun aChangeElsewhereIsNoConflict() {
    val state = CreateFormState.of(start(2))
    state[paused] = "true"
    val live = start(3)
    state.follow(live)
    assertSame(live, state.from)
    assertEquals("3" to "true", state[replicas] to state[paused])
    assertFalse(state.untouched)
  }

  @Test
  fun aChangeOfTheFieldBeingEditedWaitsForThePerson() {
    val opened = start(2)
    val state = CreateFormState.of(opened)
    state[replicas] = "5"
    val live = start(3)
    state.follow(live)
    assertSame(opened, state.from)
    state.keep(live)
    assertSame(live, state.from)
    assertEquals("5", state[replicas])
    state.restart(live)
    assertEquals("3", state[replicas])
  }
}
