package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.integrations.Conditions.why
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.goDuration
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The pages of External Secrets' kinds and what is wrong with them. [Trouble]s take the cause its events tell: the conditions only say which step failed. */
object ExternalSecretsPages {
  const val GROUP = "external-secrets.io"
  const val SECRET = "ExternalSecret"
  const val SECRETS = "externalsecrets"
  const val STORE = "SecretStore"
  const val CLUSTER_STORE = "ClusterSecretStore"
  private const val GENERATORS = "generators.external-secrets.io"
  private const val CLUSTER_GENERATOR = "ClusterGenerator"

  /** What an ExternalSecret says when a value could not be had, whether its store or its key is at fault. */
  private const val NOT_READ = "could not get secret data from provider"

  /** A refresh this late, or late by a whole interval when that is longer, is not on its way. */
  private val LATE: Duration = Duration.ofMinutes(15)

  /** The name of the Secret [obj] fills. */
  fun secretOf(obj: JsonObject): String? = obj.text("spec", "target", "name")?.ifEmpty { null } ?: obj.text("metadata", "name")

  /** The stores [obj] reads from: its own, and those one of its values names instead. */
  fun storesOf(obj: JsonObject): List<Subject> {
    val own = obj.at("spec", "secretStoreRef")
    val others = (obj.list("spec", "data") + obj.list("spec", "dataFrom")).mapNotNull { it.at("sourceRef", "storeRef") }
    return (listOfNotNull(own) + others).mapNotNull { named(it, obj.namespace()) }.distinct()
  }

  internal fun named(ref: JsonElement, namespace: String?): Subject? {
    val name = ref.text("name")?.ifEmpty { null } ?: return null
    val kind = ref.text("kind")?.ifEmpty { null } ?: STORE
    return Subject(kind, if (kind == CLUSTER_STORE) "" else namespace.orEmpty(), name)
  }

  /** Whether [obj] has no value because a store gave none. */
  fun waitsForStore(obj: JsonObject): Boolean = obj.condition("Ready").let { it != null && !it.isTrue() && it.text("message") == NOT_READ }

  /** When the values of [obj] were read last; null for never. */
  internal fun refreshed(obj: JsonObject): Instant? = time(obj.at("status", "refreshTime"))

  /** How often [obj] reads its values again; null for one that does not on its own. */
  internal fun interval(obj: JsonObject): Duration? =
    obj.text("spec", "refreshInterval").takeIf { obj.text("spec", "refreshPolicy").let { it.isNullOrEmpty() || it == "Periodic" } }?.let(::goDuration)?.takeIf { it > Duration.ZERO }

  /** Whether an [ExternalSecretsWrites.Refresh] of [obj] has it read its values again: one made once, or with no interval, keeps its first ones. */
  fun refreshes(obj: JsonObject): Boolean =
    refreshed(obj) == null ||
      when (obj.text("spec", "refreshPolicy")) {
        "CreatedOnce" -> false
        "OnChange" -> true
        else -> interval(obj) != null
      }

  /**
   * Why an ExternalSecret needs a person: it never made its Secret (failing), or could not read
   * its values again, or its refresh is [LATE], as when its controller is stopped: the Secret then
   * keeps the values it has. [cause] is what its events tell.
   */
  fun secretTrouble(obj: JsonObject, now: Instant, cause: String? = null): Trouble? {
    val said = problem(obj, now, cause) ?: return null
    val last = refreshed(obj) ?: return Trouble(said, failing = true)
    return Trouble(if (obj.condition("Ready").isTrue()) said else txt(R.string.es_last_refreshed, ObjectFacts.ago(last, now)) + ": " + said, failing = false)
  }

  /** What is wrong with [obj], without since when. */
  private fun problem(obj: JsonObject, now: Instant, cause: String?): Txt? {
    val ready = obj.condition("Ready")
    if (ready.isTrue()) return overdue(obj, now)
    if (ready == null) return if (settingUp(obj, now)) null else txt(R.string.intg_no_ready_condition)
    return raw(cause?.let { said(it, obj) } ?: ready.text("message")?.ifEmpty { null } ?: why(ready) ?: return txt(R.string.state_not_ready))
  }

  /** Since when [obj] should have been refreshed, once that is [LATE]. */
  internal fun overdue(obj: JsonObject, now: Instant): Txt? {
    val every = interval(obj) ?: return null
    val due = refreshed(obj)?.plus(every) ?: return null
    return if (Duration.between(due, now) > maxOf(every, LATE)) txt(R.string.es_refresh_due, ObjectFacts.ago(due, now)) else null
  }

  /** Why a SecretStore or a ClusterSecretStore needs a person: what reads from it gets no value. */
  fun storeTrouble(obj: JsonObject, now: Instant, cause: String? = null): Trouble? {
    val ready = obj.condition("Ready")
    if (ready.isTrue() || (ready == null && settingUp(obj, now))) return null
    return Trouble(cause?.let { raw(said(it, obj)) } ?: ready?.text("message")?.ifEmpty { null }?.let(::raw) ?: txt(R.string.intg_no_ready_condition), failing = true)
  }

  /** Whether the last check of the store [obj] ended without a verdict, as when what is behind it did not answer: it stays Ready, and only its events say why. */
  fun unanswered(obj: JsonObject): Boolean = obj.condition("Ready").let { it.isTrue() && it.text("reason") == "ValidationUnknown" }

  /** The place in the spec an error is about, with the key it names for one of `data`. */
  private val PLACE = Regex("""^error processing spec\.(data|dataFrom)\[(\d+)\]\S*( \(key: (.*?)\))?, err:\s*""")

  /** An answer of Vault: the request it refused, the code, then its errors, each on a line. */
  private val ANSWER = Regex("""Error making API request\.[\s\S]*?Code: (\d+)\. (?:Errors|Raw Message):\s*([\s\S]*)""")

  /** What only counts the errors that follow it. */
  private val COUNTED = Regex("""^\d+ errors? occurred:?$""")

  /** The words of an event about [obj] as one line that starts with the key of the store it is about. */
  internal fun said(message: String, obj: JsonObject): String {
    val place = PLACE.find(message)
    val key =
      place?.let { p ->
        p.groupValues[4].ifEmpty {
          val from = obj.list("spec", p.groupValues[1]).getOrNull(p.groupValues[2].toIntOrNull() ?: -1)
          from?.text("extract", "key") ?: from?.text("sourceRef", "generatorRef", "name")
        }
      }
    val rest = message.substring(place?.range?.last?.plus(1) ?: 0).removePrefix("could not get provider client: ")
    val plain =
      rest.replace(ANSWER) { answer ->
        val errors = answer.groupValues[2].lines().map { it.trim().removePrefix("*").trim() }.filterNot { it.isEmpty() || COUNTED.matches(it) }
        (errors.joinToString("; ") + " (${answer.groupValues[1]})").trim()
      }
    return BareUrls.within(listOfNotNull(key?.ifEmpty { null }, plain.trim().ifEmpty { null }).joinToString(": ").ifEmpty { message })
  }

  /** An ExternalSecret: whether its Secret is up to date, when it was read and will be again, from where, and what it reads. */
  fun secret(obj: JsonObject, now: Instant = Instant.now(), cause: String? = null): KindPage {
    val ns = obj.namespace()
    val ready = obj.condition("Ready")
    val trouble = secretTrouble(obj, now, cause)
    val last = refreshed(obj)
    val next = interval(obj)?.let { last?.plus(it) }
    val stats =
      listOfNotNull(
        last?.let { stat(ObjectFacts.ago(it, now), R.string.stat_es_refreshed, trouble != null) },
        next?.takeIf { it.isAfter(now) && ready.isTrue() }?.let { stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_es_next) },
      )
    val stores = storesOf(obj)
    val secret = secretOf(obj)
    val template = (obj.at("spec", "target", "template", "data") as? JsonObject)?.keys.orEmpty()
    val rows =
      listOfNotNull(
        stores.singleOrNull()?.let { row(R.string.label_es_store, "${it.kind}/${it.name}") },
        secret?.let { row(R.string.label_secret, it) },
        row(R.string.label_es_refresh, refreshSaid(obj)),
        creation(obj)?.let { row(R.string.label_es_creation, it) },
        deletion(obj)?.let { row(R.string.label_deletion_policy, it) },
        template.takeIf { it.isNotEmpty() }?.let { row(R.string.label_es_template, it.joinToString()) },
      )
    // The cause of a refresh that is only late may be of one that failed before the last that went well.
    val failed = cause?.takeIf { trouble != null && !ready.isTrue() }?.let { PLACE.find(it) }?.let { it.groupValues[1] to it.groupValues[2].toIntOrNull() }
    val entries =
      obj.list("spec", "data").mapIndexed { i, d -> value(d, ok = false.takeIf { failed == "data" to i }) } +
        obj.list("spec", "dataFrom").mapIndexed { i, d -> values(d, ns, ok = false.takeIf { failed == "dataFrom" to i }) }
    val (headline, health) =
      when {
        trouble != null -> txt(if (trouble.failing) R.string.es_not_synced else R.string.es_not_refreshed) to trouble.health
        ready == null -> txt(R.string.es_syncing) to PageHealth.WARN
        ready.text("reason") == "SecretDeleted" -> txt(R.string.es_deleted) to PageHealth.WARN
        ready.text("reason") == "SecretMissing" -> txt(R.string.es_missing) to PageHealth.WARN
        else -> txt(R.string.es_synced) to null
      }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_es_reads),
      entries,
      headline = headline,
      problem = if (trouble == null) null else problem(obj, now, cause),
      health = health,
      links = stores.map { txt(R.string.link_es_store) to it.ref() } + listOfNotNull(secret?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
    )
  }

  internal fun Subject.ref() = Ref(kind, namespace.ifEmpty { null }, name, GROUP)

  private fun refreshSaid(obj: JsonObject): Txt =
    when (obj.text("spec", "refreshPolicy")) {
      "CreatedOnce" -> txt(R.string.es_refresh_once)
      "OnChange" -> txt(R.string.es_refresh_on_change)
      else -> if (interval(obj) == null) txt(R.string.es_refresh_once) else txt(R.string.intg_every, durationSaid(obj.text("spec", "refreshInterval").orEmpty()))
    }

  /** How [obj] makes its Secret, when it does not own it. */
  private fun creation(obj: JsonObject): Txt? =
    when (obj.text("spec", "target", "creationPolicy")) {
      "Orphan" -> txt(R.string.es_creation_orphan)
      "Merge" -> txt(R.string.es_creation_merge)
      "None" -> txt(R.string.es_creation_none)
      else -> null
    }

  /** What becomes of the Secret once the store no longer has the values, when it is not kept. */
  private fun deletion(obj: JsonObject): Txt? =
    when (obj.text("spec", "target", "deletionPolicy")) {
      "Delete" -> txt(R.string.es_deletion_delete)
      "Merge" -> txt(R.string.es_deletion_merge)
      else -> null
    }

  /** Where a value is in the store: its key, the property of it, the version. */
  private fun place(ref: JsonElement?): String? =
    listOfNotNull(ref.text("key"), ref.text("property"), ref.text("version")).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }

  /** One of `data`: a key of the Secret, and where its value is. */
  private fun value(d: JsonElement, ok: Boolean?) =
    Entry(d.text("secretKey").orEmpty(), listOfNotNull(place(d.at("remoteRef"))?.let(::raw), from(d)).joined(" · "), ok)

  /** The store [d] names over that of the ExternalSecret. */
  private fun from(d: JsonElement): Txt? = d.text("sourceRef", "storeRef", "name")?.let { txt(R.string.es_from, it) }

  /** One of `dataFrom`: every key of a secret of the store, those a search finds, or what a generator makes. */
  private fun values(d: JsonElement, namespace: String?, ok: Boolean?): Entry {
    val generator = d.at("sourceRef", "generatorRef")
    val find = d.at("find")
    val name = generator.text("name")
    return when {
      generator != null && name != null -> {
        val kind = generator.text("kind").orEmpty()
        Entry(name, txt(R.string.es_generated, kind), ok, Ref(kind, namespace.takeIf { kind != CLUSTER_GENERATOR }, name, GENERATORS).takeIf { kind.isNotEmpty() })
      }
      find != null -> {
        val tags = (find.at("tags") as? JsonObject).orEmpty().entries.joinToString { (k, v) -> "$k=${v.text().orEmpty()}" }
        Entry(listOfNotNull(find.text("path"), find.text("name", "regexp"), tags).filter { it.isNotEmpty() }.joinToString(" · "), listOfNotNull(txt(R.string.es_found), from(d)).joined(" · "), ok)
      }
      else -> Entry(place(d.at("extract")).orEmpty(), listOfNotNull(txt(R.string.es_extracted), from(d)).joined(" · "), ok)
    }
  }

  /** The ExternalSecrets that read from a store: [items], or why they are not known. [pushes] are the PushSecrets that write to it, null when they could not be read. */
  data class Readers(val items: List<JsonObject> = emptyList(), val failed: ReadFailure? = null, val pushes: List<JsonObject>? = emptyList())

  /** A SecretStore or a ClusterSecretStore: whether it answers, what is behind it, how it signs in, what reads from it and what writes to it; [readers] is null when they were not asked for. */
  fun store(obj: JsonObject, now: Instant = Instant.now(), cause: String? = null, readers: Readers? = null): KindPage {
    val ns = obj.namespace()
    val ready = obj.condition("Ready")
    val trouble = storeTrouble(obj, now, cause)
    val provider = (obj.at("spec", "provider") as? JsonObject)?.entries?.firstOrNull()
    val conf = provider?.value
    val auth = conf.at("auth") as? JsonObject
    val rows =
      (conf as? JsonObject).orEmpty().mapNotNull { (field, value) -> plain(field, value) } +
        listOfNotNull(
          auth?.let(::signsIn)?.let { row(R.string.label_es_auth, it) },
          namespaces(obj)?.let { row(R.string.label_namespaces, it) },
        )
    val shown = readers?.items.orEmpty().map { it to secretTrouble(it, now) }.sortedWith(compareBy({ (_, t) -> t == null }, { (o, _) -> o.namespace() }, { (o, _) -> o.text("metadata", "name") }))
    return KindPage(
      listOfNotNull(
        provider?.let { stat(PROVIDERS[it.key] ?: it.key, R.string.stat_type) },
        readers?.takeIf { it.failed == null }?.let { countStat(it.items.size, R.plurals.stat_es_readers) },
      ),
      rows,
      readers?.let { txt(R.string.list_read_by) },
      shown.map { (o, t) ->
        val name = o.text("metadata", "name").orEmpty()
        Entry(name, o.namespace()?.takeIf { ns == null }?.let(::raw), t == null, Ref(SECRET, o.namespace(), name, GROUP), look = t?.failing == false)
      },
      headline = txt(if (ready.isTrue()) R.string.state_ready else R.string.state_not_ready),
      problem = trouble?.message ?: if (unanswered(obj)) txt(R.string.es_unanswered) + cause?.let { ": ${said(it, obj)}" }.orEmpty() else null,
      health = PageHealth.WARN.takeIf { trouble == null && (!ready.isTrue() || unanswered(obj)) },
      links = secrets(auth, ns).map { txt(R.string.link_secret) to it },
      lists = listOfNotNull(readers?.let { writers(it.pushes, ns, now) }),
      empty = if (readers == null) null else txt(R.string.es_no_readers),
      failed = readers?.failed,
    )
  }

  /** The PushSecrets [pushes] that write to a store of [namespace], null for a ClusterSecretStore; null when none does. */
  private fun writers(pushes: List<JsonObject>?, namespace: String?, now: Instant): EntryList? {
    if (pushes == null) return EntryList("pushes", txt(R.string.list_ps_writers), emptyList(), unread = listOf(PushSecrets.KIND))
    val shown = pushes.map { it to PushSecrets.trouble(it, now) }.sortedWith(compareBy({ (_, t) -> t == null }, { (o, _) -> o.namespace() }, { (o, _) -> o.text("metadata", "name") }))
    return EntryList(
      "pushes",
      txt(R.string.list_ps_writers),
      shown.map { (o, t) ->
        val name = o.text("metadata", "name").orEmpty()
        Entry(name, o.namespace()?.takeIf { namespace == null }?.let(::raw), t == null, Ref(PushSecrets.KIND, o.namespace(), name, GROUP), look = t?.failing == false)
      },
    ).takeIf { shown.isNotEmpty() }
  }

  /** The names of the providers people know under others than their field. */
  private val PROVIDERS =
    mapOf(
      "vault" to "Vault", "aws" to "AWS", "azurekv" to "Azure Key Vault", "gcpsm" to "Google Secret Manager", "kubernetes" to "Kubernetes", "webhook" to "Webhook", "onepassword" to "1Password",
      "onepasswordSDK" to "1Password", "bitwardensecretsmanager" to "Bitwarden", "akeyless" to "Akeyless", "doppler" to "Doppler", "gitlab" to "GitLab", "github" to "GitHub", "ibm" to "IBM Cloud",
      "oracle" to "Oracle Vault", "scaleway" to "Scaleway", "infisical" to "Infisical", "conjur" to "Conjur", "passbolt" to "Passbolt", "pulumi" to "Pulumi", "fake" to "Fake",
    )

  /** A field of a provider that is one value, under its own name where Lookout has no word for it; none for one of [LEFT_OUT] or another long text. */
  private fun plain(field: String, value: JsonElement): Pair<Txt, Txt>? {
    val text = (value as? JsonPrimitive)?.text()?.takeIf { it.isNotEmpty() && it.length <= ObjectFacts.READABLE && field !in LEFT_OUT } ?: return null
    return (FIELDS[field]?.let { txt(it) } ?: raw(field)) to raw(BareUrls.field(text))
  }

  /** The certificate of the authority that signed the server's, and what a webhook is sent, which may hold a credential. */
  private val LEFT_OUT = setOf("caBundle", "body")

  private val FIELDS =
    mapOf("server" to R.string.label_server, "path" to R.string.label_path, "version" to R.string.label_version, "role" to R.string.label_role, "namespace" to R.string.label_es_namespace, "remoteNamespace" to R.string.label_es_namespace)

  /** The way [auth] signs in, with the role it takes. */
  private fun signsIn(auth: JsonObject): String? {
    val way = auth.entries.firstOrNull { (_, v) -> v is JsonObject } ?: return null
    return listOfNotNull(way.key.removeSuffix("SecretRef").removeSuffix("Ref"), way.value.text("role"), way.value.text("mountPath")).filter { it.isNotEmpty() }.joinToString(" · ")
  }

  /** The Secrets [auth] signs in with, each once: those of [namespace], or of the namespace each names for a ClusterSecretStore. */
  private fun secrets(auth: JsonElement?, namespace: String?): List<Ref> {
    val found = LinkedHashSet<Ref>()
    fun walk(field: String, e: JsonElement) {
      if (e !is JsonObject) return
      val name = e.text("name")
      if (field.endsWith("ecretRef") && name != null) (namespace ?: e.text("namespace"))?.let { found += Ref("Secret", it, name) }
      e.forEach { (k, v) -> walk(k, v) }
    }
    auth?.let { walk("", it) }
    return found.toList()
  }

  /** The namespaces a ClusterSecretStore serves, when not all of them. */
  private fun namespaces(obj: JsonObject): String? =
    obj.list("spec", "conditions")
      .flatMap { c ->
        val labels = (c.at("namespaceSelector", "matchLabels") as? JsonObject).orEmpty().map { (k, v) -> "$k=${v.text().orEmpty()}" }
        (c.list("namespaces") + c.list("namespaceRegexes")).mapNotNull { it.text() } + labels
      }
      .distinct()
      .joinToString()
      .ifEmpty { null }
}
