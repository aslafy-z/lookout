package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import casa.nerds.lookout.kube.KubeApiException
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

  /** An earlier document creates the namespace it goes in: its dry run waits for that. */
  LATER,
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
 * sent; what was created stays, nothing is undone. What goes in a namespace the text creates too
 * is checked once that namespace is there, all of it before any of it is sent. [said] holds the
 * API server's words for a refusal or a failure, [requests] the request each dry run checked, to show.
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

  val accepted: Boolean get() = steps.all { it == CreateStep.ACCEPTED || it == CreateStep.LATER }

  /** How many documents wait for their namespace to be checked. */
  val later: Int get() = steps.count { it == CreateStep.LATER }

  val done: Boolean get() = started && steps.none { it == CreateStep.WAITING || it == CreateStep.CHECKING || it == CreateStep.SENDING }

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
        if (e is KubeApiException && e.code == NOT_FOUND && createsNamespaceOf(i)) steps[i] = CreateStep.LATER
        else {
          said[i] = e.message
          steps[i] = CreateStep.REFUSED
        }
      }
    }
  }

  /** Whether a document before [i], which passed its own dry run, creates the namespace [i] goes in. */
  private fun createsNamespaceOf(i: Int): Boolean =
    objects.take(i).withIndex().any { (j, o) -> o.type.kind == "Namespace" && o.type.group.isEmpty() && o.name == objects[i].namespace && steps[j] == CreateStep.ACCEPTED }

  /** Sends every request in order once all passed their dry run, or wait for their namespace to have it; the first failure leaves the rest unsent. */
  suspend fun send(write: suspend (WriteAction, dryRun: Boolean) -> Sent) {
    check(accepted && !started) { "every document passes its dry run before any is sent" }
    started = true
    val unchecked = objects.indices.filter { steps[it] == CreateStep.LATER }.toMutableSet()
    objects.indices.forEach { steps[it] = CreateStep.WAITING }
    for ((i, o) in objects.withIndex()) {
      if (i in unchecked) {
        val together = unchecked.filter { objects[it].namespace == o.namespace }
        unchecked -= together.toSet()
        if (!together.all { passes(it, write) }) return stopped()
      }
      steps[i] = CreateStep.SENDING
      try {
        created[i] = write(o.action(), false).created ?: o.name
        steps[i] = CreateStep.CREATED
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        said[i] = e.message
        steps[i] = if (mayHaveGone(e)) CreateStep.UNCONFIRMED else CreateStep.FAILED
        return stopped()
      }
    }
  }

  /** The dry run of document [i] while the others are sent: it goes back to its place, or failed. */
  private suspend fun passes(i: Int, write: suspend (WriteAction, dryRun: Boolean) -> Sent): Boolean {
    steps[i] = CreateStep.CHECKING
    return try {
      requests[i] = write(objects[i].action(), true)
      steps[i] = CreateStep.WAITING
      true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      said[i] = e.message
      steps[i] = CreateStep.FAILED
      false
    }
  }

  private fun stopped() {
    objects.indices.forEach { if (steps[it] == CreateStep.WAITING) steps[it] = CreateStep.NOT_SENT }
  }

  private companion object {
    const val NOT_FOUND = 404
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
