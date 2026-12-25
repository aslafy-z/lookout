package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** What a SealedSecret says of the Secret its controller makes from it, whose values it holds encrypted. */
object SealedSecrets {
  const val GROUP = "bitnami.com"
  const val KIND = "SealedSecret"
  const val PLURAL = "sealedsecrets"

  private const val PREFIX = "sealedsecrets.bitnami.com/"

  /** The label of the Secrets that hold the keys of the controller, and its value for one it opens with. */
  const val KEY_LABEL = PREFIX + "sealed-secrets-key"
  const val KEY_ACTIVE = "active"

  private const val SYNCED = "Synced"
  private const val NO_KEY = "no key could decrypt secret"
  private const val NOT_ITS_OWN = "is not managed by SealedSecret"

  /** The keys of the Secret one error of the controller is about, at its end. */
  private val ABOUT = Regex("""\(([^()]*)\)$""")

  /** How many keys that do not open are named, over which they are counted. */
  private const val NAMED = 3

  /** Whether a SealedSecret has its Secret: [NOT] at all, one from [BEFORE] what its controller says against it, or one it made [SINCE]. */
  enum class Made { NOT, BEFORE, SINCE }

  /**
   * Which it is for [obj], whose Secret is [secret], null when there is none. A controller of 0.24
   * leaves what it said of a first try once a later one makes the Secret, often within the second.
   */
  fun madeOf(obj: JsonObject, secret: JsonObject?): Made {
    if (secret == null) return Made.NOT
    val uid = obj.text("metadata", "uid") ?: return Made.BEFORE
    val said = time(obj.condition(SYNCED).at("lastUpdateTime")) ?: return Made.BEFORE
    val from = time(secret.at("metadata", "creationTimestamp")) ?: return Made.BEFORE
    return if (from >= said && secret.list("metadata", "ownerReferences").any { it.text("uid") == uid }) Made.SINCE else Made.BEFORE
  }

  /** Whether [obj] changed since its controller last read it. */
  private fun behind(obj: JsonObject): Boolean {
    val read = obj.at("status").int("observedGeneration") ?: return false
    return read < (obj.at("metadata").int("generation") ?: return false)
  }

  /** What the controller says against [obj] as it is now; null when it says nothing against it. */
  private fun refusal(obj: JsonObject): String? = obj.condition(SYNCED)?.takeIf { it.text("status") == "False" && !behind(obj) }?.text("message")?.ifEmpty { null }

  /** The keys of [obj] that [refusal] is about. */
  private fun refused(refusal: String): Set<String> = refusal.split("; ").flatMapTo(LinkedHashSet()) { ABOUT.find(it)?.groupValues?.get(1)?.split(", ").orEmpty() }

  private fun sealed(obj: JsonObject): Set<String> = (obj.at("spec", "encryptedData") as? JsonObject)?.keys.orEmpty()

  /** Why [obj] did not make its Secret, null when it did after all; [made] is null when that is not known. With one from before, the pods that need it run with what it had. */
  fun trouble(obj: JsonObject, made: Made? = null): Trouble? = if (made == Made.SINCE) null else refusal(obj)?.let { Trouble(why(obj, it), failing = made != Made.BEFORE) }

  private fun why(obj: JsonObject, refusal: String): Txt =
    when {
      NOT_ITS_OWN in refusal -> txt(R.string.ss_not_its_own)
      !refusal.split("; ").all { it.startsWith(NO_KEY) } -> raw(refusal)
      else -> txt(scope(obj).unopened, values(refused(refusal), sealed(obj)))
    }

  /** What does not open: every value, those of [closed] by their keys, or how many of [all]. */
  private fun values(closed: Set<String>, all: Set<String>): Txt =
    when {
      closed.isEmpty() || closed.containsAll(all) -> txt(R.string.ss_values)
      closed.size <= NAMED -> raw(closed.sorted().joinToString())
      else -> txt(R.string.ss_some_values, closed.size, all.size)
    }

  /** What is in the Secret of [obj], in trouble, when it has one from before; null when its trouble says so, or when it is not known. */
  fun kept(obj: JsonObject, made: Made?): Txt? = txt(R.string.ss_kept).takeIf { made == Made.BEFORE && refusal(obj)?.contains(NOT_ITS_OWN) == false }

  /** Where a sealed value opens: its name and its namespace are part of the seal, unless an annotation of the object says otherwise. */
  private enum class Scope(val said: Int, val unopened: Int) {
    STRICT(R.string.ss_scope_strict, R.string.ss_no_key_strict),
    NAMESPACE(R.string.ss_scope_namespace, R.string.ss_no_key_namespace),
    CLUSTER(R.string.ss_scope_cluster, R.string.ss_no_key_cluster),
  }

  private fun scope(obj: JsonObject): Scope =
    when {
      obj.text("metadata", "annotations", PREFIX + "cluster-wide") == "true" -> Scope.CLUSTER
      obj.text("metadata", "annotations", PREFIX + "namespace-wide") == "true" -> Scope.NAMESPACE
      else -> Scope.STRICT
    }

  /** Whether the Secret of [obj] is made without an owner, and stays once [obj] is gone. */
  private fun orphans(obj: JsonObject): Boolean = obj.text("spec", "template", "metadata", "annotations", PREFIX + "skip-set-owner-references") == "true"

  /** What the delete of [obj] leaves: its Secret goes with it as any object with its owner does. */
  fun deleted(obj: JsonObject): ModuleDelete = ModuleDelete(stays = if (orphans(obj)) listOf(KindCount("Secret", 1)) else emptyList())

  /**
   * The page of [obj]: whether its Secret was made from it, else why, with the keys that do not
   * open; where it opens, and the keys of the Secret. Whether it is [made] is asked only for one
   * in trouble.
   */
  fun page(obj: JsonObject, now: Instant = Instant.now(), made: Made? = null): KindPage {
    val synced = obj.condition(SYNCED)
    val trouble = trouble(obj, made)
    val silent = synced == null && !settingUp(obj, now)
    val (headline, health) =
      when {
        trouble != null -> txt(R.string.ss_not_unsealed) to trouble.health
        behind(obj) -> txt(R.string.ss_changed) to PageHealth.PENDING
        synced.isTrue() || made == Made.SINCE -> txt(R.string.ss_unsealed) to null
        else -> txt(R.string.ss_unread) to if (silent) PageHealth.WARN else PageHealth.PENDING
      }
    val sealed = sealed(obj)
    val template = (obj.at("spec", "template", "data") as? JsonObject).orEmpty()
    val closed = refusal(obj)?.takeIf { trouble != null }?.let(::refused).orEmpty()
    fun key(name: String, detail: Txt?) = Entry(name, detail, ok = (name !in closed).takeIf { closed.isNotEmpty() })
    val keys =
      sealed.sorted().map { key(it, if (template[it] is JsonNull) txt(R.string.ss_key_left_out) else null) } +
        template.filter { (name, value) -> name !in sealed && value !is JsonNull }.keys.sorted().map { key(it, txt(R.string.ss_key_template)) }
    val rows =
      listOfNotNull(
        when (made) {
          Made.NOT -> txt(R.string.ss_not_made)
          Made.SINCE -> txt(R.string.ss_made_since)
          else -> kept(obj, made)
        }?.let { row(R.string.label_secret, it) },
        row(R.string.label_ss_next, txt(R.string.ss_next)).takeIf { trouble != null },
        obj.text("spec", "template", "type")?.ifEmpty { null }?.let { row(R.string.label_type, it) },
        row(R.string.label_ss_scope, txt(scope(obj).said)),
        row(R.string.label_deletion_policy, txt(R.string.ss_stays)).takeIf { orphans(obj) },
      )
    val name = obj.text("metadata", "name").orEmpty()
    return KindPage(
      listOf(countStat(keys.size, R.plurals.stat_keys)).takeIf { keys.isNotEmpty() }.orEmpty(),
      rows,
      txt(R.string.list_keys).takeIf { keys.isNotEmpty() },
      keys,
      headline,
      trouble?.message ?: txt(R.string.ss_silent).takeIf { silent },
      listOf(raw("secret") to Ref("Secret", obj.namespace(), name)).takeIf { made != Made.NOT }.orEmpty(),
      health = health,
    )
  }
}
