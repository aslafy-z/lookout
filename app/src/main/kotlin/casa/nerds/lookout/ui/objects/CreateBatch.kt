package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import casa.nerds.lookout.kube.NewObject
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.mayHaveGone
import kotlinx.coroutines.CancellationException

/** Where one document of a creation is: its dry run, then its request. */
enum class CreateStep {
  CHECKING,
  ACCEPTED,
  REFUSED,
  WAITING,
  SENDING,
  CREATED,
  FAILED,

  /** Its request left and no answer came back: the object may exist. */
  UNCONFIRMED,
  NOT_SENT,
}

/**
 * The objects of one YAML text being created: a dry run of each first, in order, then, once
 * every one passed, each request in order. The first that fails, or gets no answer, stops the rest, which are not
 * sent; what was created stays, nothing is undone. [said] holds the API server's words for a
 * refusal or a failure, [requests] the request each dry run checked, to show.
 */
class CreateBatch(val objects: List<NewObject>) {
  val steps = mutableStateListOf(*Array(objects.size) { CreateStep.CHECKING })
  val said = mutableStateListOf(*arrayOfNulls<String>(objects.size))
  val requests = mutableStateListOf(*arrayOfNulls<Sent>(objects.size))

  /** The names the API server gave the objects it created, by document. */
  val created = mutableStateListOf(*arrayOfNulls<String>(objects.size))

  /** Whether anything was asked for beyond the dry runs: from then on, the sheet closes with its button only. */
  var started by mutableStateOf(false)
    private set

  val checked: Boolean get() = steps.none { it == CreateStep.CHECKING }

  val accepted: Boolean get() = steps.all { it == CreateStep.ACCEPTED }

  val done: Boolean get() = started && steps.none { it == CreateStep.WAITING || it == CreateStep.SENDING }

  val createdCount: Int get() = steps.count { it == CreateStep.CREATED }

  /** Whether every document was created: nothing of the text is left to send. */
  val all: Boolean get() = createdCount == steps.size

  /** The document, counted from 1, whose request failed. */
  val failed: Int? get() = steps.indexOf(CreateStep.FAILED).takeIf { it >= 0 }?.plus(1)

  /** The document, counted from 1, whose request got no answer: it may have been created. */
  val unconfirmed: Int? get() = steps.indexOf(CreateStep.UNCONFIRMED).takeIf { it >= 0 }?.plus(1)

  /** Checks every document with a dry run, one after the other. */
  suspend fun check(write: suspend (WriteAction, dryRun: Boolean) -> Sent) {
    objects.forEachIndexed { i, o ->
      try {
        requests[i] = write(o.action(), true)
        steps[i] = CreateStep.ACCEPTED
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        said[i] = e.message
        steps[i] = CreateStep.REFUSED
      }
    }
  }

  /** Sends every request in order once all passed their dry run; the first failure leaves the rest unsent. */
  suspend fun send(write: suspend (WriteAction, dryRun: Boolean) -> Sent) {
    check(accepted && !started) { "every document passes its dry run before any is sent" }
    started = true
    objects.indices.forEach { steps[it] = CreateStep.WAITING }
    for ((i, o) in objects.withIndex()) {
      steps[i] = CreateStep.SENDING
      try {
        created[i] = write(o.action(), false).created ?: o.name
        steps[i] = CreateStep.CREATED
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        said[i] = e.message
        steps[i] = if (mayHaveGone(e)) CreateStep.UNCONFIRMED else CreateStep.FAILED
        for (rest in i + 1 until objects.size) steps[rest] = CreateStep.NOT_SENT
        return
      }
    }
  }

  /** The page of the object document [i] created. */
  fun key(i: Int): ObjectKey? {
    val o = objects[i]
    val name = created[i] ?: return null
    return ObjectKey(o.type.kind, o.namespace, name, o.type.group.takeIf { ResourceTypes.forKind(o.type.kind)?.group != it })
  }
}

/** The request that creates this object. */
fun NewObject.action(): WriteAction.Create = WriteAction.Create(path, namespace.orEmpty(), name, type.kind, obj)
