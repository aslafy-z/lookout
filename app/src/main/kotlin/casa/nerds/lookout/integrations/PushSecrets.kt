package casa.nerds.lookout.integrations

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.ExternalSecretsPages.ref
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The PushSecrets of External Secrets, each a copy of a Secret of the cluster into a store, as v3.0 writes them. */
object PushSecrets {
  const val KIND = "PushSecret"
  const val PLURAL = "pushsecrets"

  /** The reason of one whose Secret is gone, and with it what it pushed. */
  private const val SOURCE_GONE = "SourceDeleted"

  /** What a rule without a pattern stands for. */
  private const val EVERY_KEY = ".*"

  /** How many of the places it erases a sheet names at most. */
  private const val NAMED = 6

  /** What [store] was given: its [place] there, and the [key] of the Secret it is from, null for the whole of it. */
  private data class Pushed(val store: Subject, val place: String, val key: String?)

  /** The Secret [obj] names; null for one that picks Secrets by their labels, or pushes what a generator makes. */
  fun secretOf(obj: JsonObject): String? = obj.text("spec", "selector", "secret", "name")?.ifEmpty { null }

  /** Whether [obj] pushes the Secret [name] of its namespace, which has [labels]. */
  fun pushes(obj: JsonObject, name: String, labels: Map<String, String>): Boolean =
    secretOf(obj)?.let { it == name } ?: LabelSelectors.matches(obj.at("spec", "selector", "secret", "selector"), labels)

  /** The stores [obj] names, and those it pushed to, which it may pick by their labels. */
  fun storesOf(obj: JsonObject): List<Subject> = (obj.list("spec", "secretStoreRefs").mapNotNull { ExternalSecretsPages.named(it, obj.namespace()) } + pushed(obj).map { it.store }).distinct()

  private fun pushed(obj: JsonObject): List<Pushed> =
    (obj.at("status", "syncedPushSecrets") as? JsonObject).orEmpty().flatMap { (store, given) ->
      val kind = store.substringBefore('/')
      val of = Subject(kind, if (kind == ExternalSecretsPages.CLUSTER_STORE) "" else obj.namespace().orEmpty(), store.substringAfter('/'))
      (given as? JsonObject).orEmpty().map { (place, from) -> Pushed(of, place, from.text("match", "secretKey")?.ifEmpty { null }) }
    }

  /** Whether [obj] pushed something, and erases it from its stores when it goes. */
  fun erases(obj: JsonObject): Boolean = obj.text("spec", "deletionPolicy") == "Delete" && pushed(obj).isNotEmpty()

  /** Whether [obj] does, and picks its Secrets by their labels. */
  fun picks(obj: JsonObject): Boolean = erases(obj) && secretOf(obj) == null && obj.at("spec", "selector", "secret", "selector") != null

  /** Whether each Secret [obj] picks has places of its own in the stores: what one of them gave is erased by a push of the others. */
  private fun spreads(obj: JsonObject): Boolean = obj.list("spec", "dataTo").any { it.text("remoteKey").isNullOrEmpty() }

  /** Whether [obj] looks at its Secret again only when it changes itself. */
  private fun once(obj: JsonObject): Boolean = obj.text("spec", "refreshInterval") != null && ExternalSecretsPages.interval(obj) == null

  /** Whether the Secret of [obj] is gone, and what it pushed with it. */
  fun sourceGone(obj: JsonObject): Boolean = obj.condition("Ready").let { it != null && !it.isTrue() && it.text("reason") == SOURCE_GONE }

  /** Why [obj] needs a person: it never pushed (failing), or its stores have older values than its Secret, or lost them with it. */
  fun trouble(obj: JsonObject, now: Instant): Trouble? {
    val said = problem(obj, now) ?: return null
    val last = ExternalSecretsPages.refreshed(obj) ?: return Trouble(said, failing = true)
    return Trouble(if (obj.condition("Ready").isTrue() || sourceGone(obj)) said else txt(R.string.ps_last_pushed, ObjectFacts.ago(last, now)) + ": " + said, failing = false)
  }

  /** What is wrong with [obj], without since when. */
  private fun problem(obj: JsonObject, now: Instant): Txt? {
    val ready = obj.condition("Ready")
    return when {
      ready == null -> if (settingUp(obj, now)) null else txt(R.string.intg_no_ready_condition)
      ready.isTrue() -> ExternalSecretsPages.overdue(obj, now)
      sourceGone(obj) -> txt(R.string.ps_source_gone, secretOf(obj).orEmpty())
      else -> ready.text("message")?.ifEmpty { null }?.let { raw(ExternalSecretsPages.said(it, obj)) } ?: txt(R.string.state_not_ready)
    }
  }

  /** A PushSecret: whether its stores are up to date, when it pushed and will again, from what, and where to. */
  fun page(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val ready = obj.condition("Ready")
    val trouble = trouble(obj, now)
    val last = ExternalSecretsPages.refreshed(obj)
    val next = ExternalSecretsPages.interval(obj)?.let { last?.plus(it) }
    val stores = storesOf(obj)
    val secret = secretOf(obj)
    val generator = obj.at("spec", "selector", "generatorRef")
    val rows =
      listOfNotNull(
        stores.singleOrNull()?.let { row(R.string.label_es_store, "${it.kind}/${it.name}") },
        secret?.let { row(R.string.label_secret, it) } ?: LabelSelectors.text(obj.at("spec", "selector", "secret", "selector"))?.let { row(R.string.label_ps_secrets, it) },
        generator.text("name")?.let { row(R.string.label_ps_generator, listOfNotNull(generator.text("kind"), it).joinToString("/")) },
        row(R.string.label_es_refresh, ExternalSecretsPages.interval(obj)?.let { txt(R.string.intg_every, durationSaid(obj.text("spec", "refreshInterval").orEmpty())) } ?: txt(R.string.es_refresh_on_change)),
        if (obj.text("spec", "updatePolicy") == "IfNotExists") row(R.string.label_ps_existing, txt(R.string.ps_existing_kept)) else null,
        if (obj.text("spec", "deletionPolicy") == "Delete") row(R.string.label_deletion_policy, txt(if (secret == null) R.string.ps_deletion else R.string.ps_deletion_source)) else null,
      )
    val (headline, health) =
      when {
        trouble != null -> txt(if (sourceGone(obj)) R.string.ps_erased else R.string.ps_not_pushed) to trouble.health
        ready == null -> txt(R.string.ps_pushing) to PageHealth.WARN
        else -> txt(R.string.ps_pushed) to null
      }
    return KindPage(
      listOfNotNull(
        last?.let { stat(ObjectFacts.ago(it, now), R.string.stat_ps_pushed, trouble != null) },
        next?.takeIf { it.isAfter(now) && ready.isTrue() }?.let { stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_es_next) },
      ),
      rows,
      txt(R.string.list_ps_pushed),
      entries(obj, several = stores.size > 1, failed = trouble != null && !ready.isTrue() && !sourceGone(obj)),
      headline = headline,
      problem = if (trouble == null) null else problem(obj, now),
      health = health,
      links = stores.map { txt(R.string.link_es_store) to it.ref() } + listOfNotNull(secret?.takeIf { !sourceGone(obj) }?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
    )
  }

  /** What the stores of [obj] were given, with their name when there are [several], then what they were not: marked when the last push [failed]. */
  private fun entries(obj: JsonObject, several: Boolean, failed: Boolean): List<Entry> {
    val pushed = pushed(obj)
    val there = pushed.mapTo(HashSet()) { it.place }
    val waiting =
      obj.list("spec", "data").mapNotNull { d ->
        val place = listOfNotNull(d.text("match", "remoteRef", "remoteKey"), d.text("match", "remoteRef", "property")?.ifEmpty { null }).joinToString("/")
        if (place.isEmpty() || place in there) null else Entry(place, from(d.text("match", "secretKey")?.ifEmpty { null }), ok = false.takeIf { failed })
      }
    // Once pushed, a rule is told by what it gave the stores.
    val rules = if (pushed.isEmpty()) obj.list("spec", "dataTo").map { rule(it, ok = false.takeIf { failed }) } else emptyList()
    return pushed.map { Entry(it.place, listOfNotNull(from(it.key), raw(it.store.name).takeIf { several }).joined(" · ")) } + waiting + rules
  }

  private fun from(key: String?): Txt = if (key == null) txt(R.string.ps_from_all) else txt(R.string.ps_from_key, key)

  /** One of `dataTo`: the keys of the Secret that match, each under its own name or as one secret of the store. */
  private fun rule(d: JsonElement, ok: Boolean?): Entry {
    val keys = d.text("match", "regexp")?.ifEmpty { null } ?: EVERY_KEY
    return d.text("remoteKey")?.ifEmpty { null }?.let { Entry(it, txt(R.string.ps_bundle, keys), ok) } ?: Entry(keys, txt(R.string.ps_each_key), ok)
  }

  /** The line of [obj] on the page of a Secret it pushes: where to. */
  fun line(obj: JsonObject): Entry {
    val name = obj.text("metadata", "name").orEmpty()
    return Entry(name, listOf(raw(KIND), txt(R.string.ps_to, storesOf(obj).joinToString { it.name })).joined(" · "), target = Ref(KIND, obj.namespace(), name, ExternalSecretsPages.GROUP))
  }

  /** What is said of the delete of [obj]: what it erases from its stores, or that it leaves it there. */
  fun deleted(obj: JsonObject): ModuleDelete {
    val pushed = pushed(obj)
    return when {
      pushed.isEmpty() -> ModuleDelete()
      !erases(obj) -> ModuleDelete(note = txt(R.string.delete_ps_kept))
      else -> ModuleDelete(warning = plural(R.plurals.delete_ps_erased, pushed.size, pushed.size, stores(pushed)), note = places(pushed), typed = true)
    }
  }

  /**
   * What is said of the delete of the Secret [name], which [all] of its namespace may push: null
   * when none does anything of it. Those that name it erase what they pushed. Of those that pick
   * it by its labels, from the labels of the [secrets] of the namespace, the push of another
   * Secret erases what is not its own, and one with no other Secret left forgets what it pushed.
   */
  fun followed(all: List<JsonObject>, name: String, secrets: Map<String, Map<String, String>> = emptyMap()): ModuleDelete? {
    val erasing = all.filter { erases(it) && secretOf(it) == name }
    val labels = secrets[name]
    val picking = if (labels == null) emptyList() else all.filter { picks(it) && pushes(it, name, labels) }
    val (shared, alone) = picking.partition { obj -> secrets.any { (other, of) -> other != name && pushes(obj, other, of) } }
    val warnings = erasing.map { said(if (once(it)) R.string.delete_ps_source_once else R.string.delete_ps_source, it) } + shared.filter(::spreads).map { said(R.string.delete_ps_picked, it) }
    val notes = listOfNotNull(erasing.flatMap { pushed(it) }.ifEmpty { null }?.let(::places)) + alone.map { said(R.string.delete_ps_forgotten, it) }
    if (warnings.isEmpty() && notes.isEmpty()) return null
    return ModuleDelete(warning = warnings.ifEmpty { null }?.joined("\n"), note = notes.ifEmpty { null }?.joined("\n"), typed = warnings.isNotEmpty())
  }

  /** The [sentence] of [obj], with the stores it pushed to. */
  private fun said(@StringRes sentence: Int, obj: JsonObject): Txt = txt(sentence, obj.text("metadata", "name").orEmpty(), stores(pushed(obj)))

  private fun stores(pushed: List<Pushed>): String = pushed.map { it.store.name }.distinct().joinToString()

  private fun places(pushed: List<Pushed>): Txt = pushed.map { it.place }.distinct().let { all -> txt(R.string.delete_ps_places, all.take(NAMED).joinToString() + if (all.size > NAMED) " +${all.size - NAMED}" else "") }
}
