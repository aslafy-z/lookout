package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.ExternalSecretsPages.ref
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The ClusterExternalSecrets and ClusterPushSecrets of External Secrets, each of which makes the same object in every namespace it picks, as v3.0 writes them. */
object SecretSpreads {
  const val SECRETS = "ClusterExternalSecret"
  const val PUSHES = "ClusterPushSecret"

  /** The plurals of the two, by their kind. */
  val PLURALS: Map<String, String> = mapOf(SECRETS to "clusterexternalsecrets", PUSHES to "clusterpushsecrets")

  /** Two writers met on the object of a namespace: the operator tries again at once. */
  private const val RETRIED = "the object has been modified"

  /** The place of the reason when the namespaces themselves could not be read. */
  private const val NO_NAMESPACE = "unknown"

  /** How many namespaces a line of Now names at most. */
  private const val NAMED = 3

  private class Failure(val namespace: String, val why: String)

  /** The kind [kind] makes, and the field of its spec that holds what it makes. */
  private fun made(kind: String): String = if (kind == PUSHES) PushSecrets.KIND else ExternalSecretsPages.SECRET

  private fun JsonObject.template(kind: String): JsonElement? = at("spec", if (kind == PUSHES) "pushSecretSpec" else "externalSecretSpec")

  /** The name of what [obj] makes, the same in each namespace. */
  private fun name(obj: JsonObject, kind: String): String {
    val field = if (kind == PUSHES) "pushSecretName" else "externalSecretName"
    return listOf(obj.text("status", field), obj.text("spec", field)).firstOrNull { !it.isNullOrEmpty() } ?: obj.text("metadata", "name").orEmpty()
  }

  /** The namespaces it failed in, those it tries again at once left out. */
  private fun failures(obj: JsonObject): List<Failure> = failed(obj).filterNot { RETRIED in it.why }

  private fun failed(obj: JsonObject): List<Failure> = obj.list("status", "failedNamespaces").map { Failure(it.text("namespace").orEmpty(), it.text("reason").orEmpty().trim()) }

  /** The namespaces that have what [obj] makes. */
  private fun reached(obj: JsonObject): List<String> = obj.list("status", "provisionedNamespaces").mapNotNull { it.text() }

  /** The stores what [obj] makes reads from or writes to; one of a namespace is that of each namespace, and has no single page. */
  private fun stores(obj: JsonObject, kind: String): List<Subject> {
    val of = obj.template(kind)
    return (of.list("secretStoreRefs") + listOfNotNull(of.at("secretStoreRef"))).mapNotNull { ExternalSecretsPages.named(it, null) }.distinct()
  }

  /** Why [obj], of [kind], needs a person: a namespace it picks does without what it makes, or keeps an older one. */
  fun trouble(obj: JsonObject, kind: String, now: Instant): Trouble? = problem(obj, kind, now)?.let { Trouble(it, failing = false) }

  private fun problem(obj: JsonObject, kind: String, now: Instant): Txt? {
    val ready = obj.condition("Ready") ?: return if (settingUp(obj, now)) null else txt(R.string.intg_no_ready_condition)
    if (ready.isTrue()) return null
    // Without a namespace, it could not tell which ones it is for: its condition says so.
    if (failed(obj).isEmpty()) return ready.text("message")?.ifEmpty { null }?.let(::raw) ?: txt(R.string.state_not_ready)
    val failures = failures(obj)
    if (failures.isEmpty()) return null
    failures.singleOrNull { it.namespace == NO_NAMESPACE }?.let { return txt(R.string.ess_no_namespaces, it.why) }
    val more = failures.size - NAMED
    val names = failures.take(NAMED).joinToString { it.namespace } + if (more > 0) " +$more" else ""
    val said = plural(R.plurals.ess_failed, failures.size, made(kind), failures.size, names)
    // The reason is told when it is the same everywhere: the page has that of each.
    return failures.map { it.why }.distinct().singleOrNull()?.ifEmpty { null }?.let { said + ": " + it } ?: said
  }

  /** The page of [obj], of [kind]: how many namespaces have what it makes, which it picks, from where, and each namespace, those it failed in first. */
  fun page(obj: JsonObject, kind: String, now: Instant = Instant.now()): KindPage {
    val trouble = trouble(obj, kind, now)
    val ready = obj.condition("Ready")
    val reached = reached(obj)
    val failures = failures(obj).filter { it.namespace != NO_NAMESPACE }
    val name = name(obj, kind)
    val stores = stores(obj, kind)
    val selectors = (listOfNotNull(obj.at("spec", "namespaceSelector")) + obj.list("spec", "namespaceSelectors")).map { LabelSelectors.text(it)?.let(::raw) ?: txt(R.string.ess_every_namespace) }
    val named = obj.list("spec", "namespaces").mapNotNull { it.text() }
    fun target(namespace: String) = Ref(made(kind), namespace, name, ExternalSecretsPages.GROUP)
    return KindPage(
      listOf(countStat(reached.size, R.plurals.stat_ess_namespaces, trouble != null)),
      listOfNotNull(
        row(R.string.label_ess_makes, "${made(kind)}/$name"),
        stores.singleOrNull()?.let { row(R.string.label_es_store, "${it.kind}/${it.name}") },
        (selectors + named.map(::raw)).ifEmpty { null }?.let { row(R.string.label_ess_picks, it.joined(" · ")) },
        obj.text("spec", "refreshTime")?.let { row(R.string.label_ess_looks, txt(R.string.intg_every, durationSaid(it))) },
      ),
      txt(R.string.label_namespaces),
      failures.map { Entry(it.namespace, it.why.ifEmpty { null }?.let(::raw), ok = false, target = target(it.namespace), look = true) } + reached.map { Entry(it, target = target(it)) },
      empty = txt(R.string.ess_none_picked).takeIf { ready.isTrue() },
      headline =
        when {
          trouble != null -> txt(R.string.ess_not_everywhere)
          !ready.isTrue() -> txt(R.string.ess_spreading)
          else -> txt(R.string.ess_everywhere)
        },
      // The namespaces say it themselves below, each with its own reason.
      problem = trouble?.message.takeIf { failures.isEmpty() },
      health = trouble?.health ?: PageHealth.WARN.takeIf { !ready.isTrue() },
      links = stores.filter { it.kind == ExternalSecretsPages.CLUSTER_STORE }.map { txt(R.string.link_es_store) to it.ref() },
    )
  }

  /** Whether the PushSecrets [obj] makes erase from their stores what they pushed when they go with it. One it failed to update may be there, as it was before. */
  fun erases(obj: JsonObject): Boolean = obj.template(PUSHES).text("deletionPolicy") == "Delete" && (reached(obj).isNotEmpty() || failed(obj).isNotEmpty())

  /** What is said of the delete of the ClusterPushSecret [obj]: its PushSecrets go with it, and what they pushed with them, or not. */
  fun deleted(obj: JsonObject): ModuleDelete {
    val count = reached(obj).size
    // One it failed to update may be there as well, as it was before.
    val more = failed(obj).isNotEmpty()
    val said = if (more) "$count+" else "$count"
    val several = if (more) count + 1 else count
    val stores = stores(obj, PUSHES).joinToString { it.name }.ifEmpty { null }?.let(::raw) ?: txt(R.string.ess_its_stores)
    return when {
      erases(obj) -> ModuleDelete(warning = if (count > 0) plural(R.plurals.delete_ess_erased, several, said, stores) else txt(R.string.delete_ess_may_erase, stores), typed = true)
      count == 0 -> ModuleDelete()
      else -> ModuleDelete(note = plural(R.plurals.delete_ess_kept, several, said))
    }
  }
}
