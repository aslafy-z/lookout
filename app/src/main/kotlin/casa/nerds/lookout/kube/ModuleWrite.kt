package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * A change of an integration, written beside its module, or one of a built-in kind that is made
 * the same way. It brings its own words, what its sheet
 * lets the person choose ([parts]) and the request it makes ([send]): the shared code draws it,
 * checks it, asks for the unlock and sends it, and names none.
 */
interface ModuleWrite : WriteAction {
  /** Whose change it is: what Now holds of that integration is read again after it. Null for a built-in kind. */
  val module: IntegrationKind?

  /** The word on the button that starts it. */
  @get:StringRes val label: Int

  /** What it does, with the name of its object: "Sync %1$s". */
  @get:StringRes val title: Int

  /** What the page says once it is accepted and nothing more is known of its end: "Sync asked". */
  @get:StringRes
  val done: Int
    get() = R.string.write_accepted

  /** What it does, in a line. */
  @get:StringRes val effect: Int

  /** What its sheet keeps folded under that line, when there is more to say. */
  @get:StringRes
  val detail: Int?
    get() = null

  val parts: List<WritePart>
    get() = emptyList()

  val destructive: Boolean
    get() = false

  /** Whether pods stop or start with it, which the shared list of pods then shows. */
  val movesPods: Boolean
    get() = false

  /** Whether it is seldom needed on its page. */
  val seldom: Boolean
    get() = false

  /** Whether it is what its page is opened for. */
  val leads: Boolean
    get() = false

  /** Whether it changes what Git holds of the object, which its owner then puts back. */
  val heldInGit: Boolean
    get() = false

  /** The write it makes on the page's object; null when it writes another one. */
  val admission: AdmissionOp?
    get() = null

  /** The field of the spec it changes, which a form need not offer again. */
  val specField: String?
    get() = null

  /** The object it creates. */
  val made: Made?
    get() = null

  /** What the person has still to pick before it can be checked and sent; null for nothing. */
  val asks: Txt?
    get() = null

  /** What it only asks a controller to hand over, where nothing of the object changes; null for a change. */
  val fetch: Fetch?
    get() = null

  /** How its end is told, for a change its controller takes time to carry out, read on the object it [made], or on that of the page when it makes none; null when there is nothing to wait for. */
  val follow: WriteFollow?
    get() = null

  /** The same with the names it takes from [now], when the person asks for it: the dry run and the request then name the same. */
  fun askedAt(now: Instant): ModuleWrite = this

  suspend fun send(api: WriteApi): Sent

  /** The change to ask for in its place when [e], what [send] refused it with, says the cluster is not as its page had it; null when there is none. */
  fun instead(e: Throwable): ModuleWrite? = null
}

/**
 * A change of several objects that stopped midway: [txt] names the one it stopped at, why, and
 * those that took it. [left] is the change to ask for next, for the others; null for the same
 * one, which leaves out by itself what took it.
 */
class PartlyDoneException(txt: Txt, cause: Throwable, val left: ModuleWrite? = null) : TxtException(txt, cause)

/** An object a change creates: its page, what is [said] of it by name once it is there, and the word on the button that opens it. */
data class Made(val key: ObjectKey, @StringRes val said: Int, @StringRes val open: Int)

/**
 * How a change went, read on an object as it changes: [going] is said meanwhile, then what [on]
 * finds there, and [late] when its controller has not [taken] it [WITHIN] after it was sent.
 */
interface WriteFollow {
  val going: Txt

  val late: Txt

  /** Whether [obj] shows that its controller works on it. */
  fun taken(obj: JsonObject): Boolean

  /** How far it is, as [obj] tells; null to leave what is said. */
  fun on(obj: JsonObject): Txt? = null

  /** What came of it, once [obj] tells. */
  fun ended(obj: JsonObject): WriteEnd?

  companion object {
    val WITHIN: Duration = Duration.ofMinutes(2)
  }
}

/** What came of a change: [text], and whether it is [trouble], or asks for a look only: it waits for something else, or left something out ([waits]). */
data class WriteEnd(val text: Txt, val trouble: Boolean = false, val waits: Boolean = false)

/** Something to read, shown on [screen]: one read lately is shown without a new request. A read-only cluster is asked nothing, the page gives [command] there. */
data class Fetch(val screen: NavKey, val command: Command)

/** A command that does on a computer what Lookout does not here: its [text], under a title and a line that say why. */
data class Command(@StringRes val title: Int, @StringRes val line: Int, val text: String)

/** What the sheet of a [ModuleWrite] shows of it, over its request. */
sealed interface WritePart {
  /** Switches, side by side. */
  data class Options(val options: List<Option>) : WritePart

  /** A switch that is [on] or not, and the change it makes when tapped, [toggled]. */
  data class Option(@StringRes val label: Int, val on: Boolean, val toggled: ModuleWrite)

  /** The names it writes. */
  data class Names(val line: Txt) : WritePart

  /** What may be lost. */
  data class Risk(@StringRes val line: Int) : WritePart

  /** Any of [choices], under [title]. */
  data class Several(val title: Txt, val choices: List<Choice>) : WritePart

  /** One of several, by its [name], that is [on] or not, and the change with it [toggled]. */
  data class Choice(val name: String, val on: Boolean, val toggled: ModuleWrite)

  /** One of [choices], under [title]; [pick] gives the change with another one. */
  data class Pick(val title: Txt, val choices: List<String>, val picked: String, val pick: (String) -> ModuleWrite) : WritePart
}

/** What a [ModuleWrite] reads and sends its request with. While the change is only checked, what it sends is a server-side dry run. */
interface WriteApi {
  val versionOf: VersionOf

  /** Whether the change is only checked. */
  val checking: Boolean
    get() = false

  suspend fun get(path: String): JsonObject

  /** The time of the API server, for a change its controller compares with the times the cluster wrote; that of this device when the server does not tell. */
  suspend fun clusterNow(): Instant = Instant.now()

  /** Sends [body], a JSON merge patch. */
  suspend fun patch(path: String, body: String): Sent

  /** The object at [path] as the API server would store it with [body], a JSON merge patch: a field its schema does not know is dropped. Nothing is changed. */
  suspend fun wouldBe(path: String, body: String): JsonObject

  /** Creates [body] in the collection at [path]. */
  suspend fun create(path: String, body: String): Sent

  /** The object at [path] once it is as [ready] says, looked at every second for [atMost]: refused as [late] when it is not by then, or as its last look failed when that one got no answer. Null at once while the change is only checked. */
  suspend fun until(path: String, atMost: Duration, late: Txt, ready: (JsonObject) -> Boolean): JsonObject?
}

/** The version this cluster serves [kind] of [group] at; refused when it serves none Lookout knows. */
suspend fun WriteApi.version(group: String, kind: String): String = KnownVersions.needed(kind, versionOf(group, kind))

/** A merge patch that sets annotations. */
internal fun annotationsPatch(vararg pairs: Pair<String, String>): String =
  buildJsonObject { putJsonObject("metadata") { putJsonObject("annotations") { pairs.forEach { (k, v) -> put(k, v) } } } }.toString()

/** Makes the patch apply only to the version of the object it was built from. */
internal fun JsonObjectBuilder.lock(current: JsonObject) {
  current.text("metadata", "resourceVersion")?.let { version -> putJsonObject("metadata") { put("resourceVersion", version) } }
}
