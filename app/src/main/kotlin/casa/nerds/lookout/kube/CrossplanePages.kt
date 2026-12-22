package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Crossplane
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The pages of Crossplane. A composite, a claim and a managed resource are told by their shape,
 * which Crossplane gives every one of them: their kinds are the cluster's own. Its other kinds
 * (Composition, definition, packages) are told by their group.
 */
object CrossplanePages {
  const val API = "apiextensions.crossplane.io"
  const val PACKAGES = "pkg.crossplane.io"

  /** The kinds of [PACKAGES] a person installs. */
  val PACKAGE_KINDS = listOf("Provider", "Function", "Configuration")

  /** What is not ready for less than this is still being made. */
  private val GRACE: Duration = Duration.ofMinutes(5)

  /** A composite paused for less than this is a change under way. */
  private val PAUSE_GRACE: Duration = Duration.ofHours(24)

  private const val PAUSED = "ReconcilePaused"

  /** The page of [kind] in [group], or null when Crossplane did not make the object. */
  fun of(group: String, kind: String, obj: JsonObject, now: Instant = Instant.now()): KindPage? =
    when {
      group == API && (kind == "Composition" || kind == "CompositionRevision") -> composition(obj)
      group == API && kind == "CompositeResourceDefinition" -> definition(obj)
      group == PACKAGES && kind in PACKAGE_KINDS -> installed(kind, obj)
      Crossplane.isComposite(obj) || Crossplane.isClaim(obj) -> composite(obj, now)
      Crossplane.isManaged(obj) -> managed(obj, now)
      else -> null
    }

  /** The state Crossplane gives an object: its words, what is wrong, and the color of both. */
  data class State(val headline: Txt, val problem: Txt?, val health: PageHealth?)

  /**
   * What Synced and Ready say of a composite or a managed resource, the first that does not hold
   * told: not synced, Crossplane could not apply what the object asks for; not ready, what it
   * asked for is not there yet, which is work under way for [GRACE]. Null when it has neither,
   * as an object of Kubernetes a composition makes itself.
   */
  fun state(obj: JsonObject, now: Instant): State? {
    val synced = obj.condition("Synced")
    val ready = obj.condition("Ready")
    if (synced == null && ready == null) return null
    val responsive = obj.condition("Responsive")
    return when {
      Crossplane.paused(obj) -> State(txt(R.string.crossplane_paused), null, PageHealth.WARN)
      synced.isFalse() -> State(txt(R.string.crossplane_not_synced), why(synced), PageHealth.FAIL)
      ready.isTrue() && responsive.isFalse() -> State(txt(R.string.state_ready), why(responsive), PageHealth.WARN)
      ready.isTrue() -> State(txt(R.string.state_ready), null, null)
      else -> {
        val since = ready?.at("lastTransitionTime")?.text()?.let(::time) ?: obj.at("metadata", "creationTimestamp")?.text()?.let(::time)
        val young = since != null && Duration.between(since, now) < GRACE
        State(txt(R.string.state_not_ready), why(ready), if (young || !ready.isFalse()) PageHealth.PENDING else PageHealth.FAIL)
      }
    }
  }

  /**
   * Why a composite needs a person: Synced or Ready has not held for [GRACE], or it has been
   * paused for over a day. A composite Crossplane reads too often is told amber: it works, late.
   */
  fun compositeTrouble(obj: JsonObject, now: Instant): Trouble? {
    if (Crossplane.paused(obj)) {
      val since = obj.condition("Synced")?.takeIf { it.at("reason")?.text() == PAUSED }?.at("lastTransitionTime")?.text()?.let(::time) ?: return null
      return Trouble(txt(R.string.crossplane_paused_for, ObjectFacts.age(Duration.between(since, now))), failing = false).takeIf { Duration.between(since, now) > PAUSE_GRACE }
    }
    val state = state(obj, now) ?: return null
    return when (state.health) {
      PageHealth.FAIL -> Trouble(state.problem ?: state.headline, failing = true).takeIf { !obj.condition("Synced").isFalse() || old(obj.condition("Synced"), now) }
      PageHealth.WARN -> Trouble(state.problem ?: state.headline, failing = false).takeIf { old(obj.condition("Responsive"), now) }
      else -> null
    }
  }

  /** Why a package needs a person: it has not been installed or healthy for [GRACE], so what it makes is not kept as asked. */
  fun packageTrouble(obj: JsonObject, now: Instant): Trouble? {
    val broken = listOf("Installed", "Healthy").firstNotNullOfOrNull { type -> obj.condition(type)?.takeIf { it.isFalse() && old(it, now) } } ?: return null
    return Trouble(why(broken) ?: txt(R.string.crossplane_not_healthy), failing = true)
  }

  /** Whether [condition] has said the same for longer than [GRACE]; a retry that fails now and then is not told. */
  private fun old(condition: JsonElement?, now: Instant): Boolean = condition?.at("lastTransitionTime")?.text()?.let(::time)?.let { Duration.between(it, now) >= GRACE } ?: true

  /** A composite, or the claim that asks for one: its state and the composition it follows. What it is made of is in its Resources tab. */
  private fun composite(obj: JsonObject, now: Instant): KindPage {
    val spec = obj.at("spec")
    // Crossplane 2 keeps its own fields apart from those of the kind; before, they were side by side.
    val own = spec?.at("crossplane") ?: spec
    val composition = own?.at("compositionRef", "name")?.text()
    val revision = own?.at("compositionRevisionRef", "name")?.text()
    val pinned = own?.at("compositionUpdatePolicy")?.text() == "Manual"
    val made = (spec?.at("resourceRef"))?.let { r -> Ref(r.at("kind")?.text() ?: return@let null, r.at("namespace")?.text(), r.at("name")?.text() ?: return@let null, groupOf(r.at("apiVersion")?.text())) }
    val links =
      listOfNotNull(
        made?.takeIf { Crossplane.isClaim(obj) }?.let { txt(R.string.crossplane_link_composite) to it },
        composition?.let { txt(R.string.crossplane_link_composition) to Ref("Composition", null, it, API) },
      )
    val details = listOfNotNull(revision?.let { row(R.string.crossplane_revision, txt(if (pinned) R.string.crossplane_revision_pinned else R.string.crossplane_revision_follows, it)) })
    return state(obj, now).page(emptyList(), links).copy(details = details)
  }

  /** A resource of a provider: its state, what it is called outside the cluster and the account it goes through. An Object of the Kubernetes provider links to what it holds. */
  private fun managed(obj: JsonObject, now: Instant): KindPage {
    val spec = obj.at("spec")
    val held = Crossplane.held(obj)
    val name = obj.at("metadata", "name")?.text()
    val external = obj.at("metadata", "annotations", "crossplane.io/external-name")?.text()
    val config = spec?.at("providerConfigRef")
    val policies = (spec?.at("managementPolicies") as? JsonArray)?.mapNotNull { it.text() }.orEmpty()
    val rows =
      listOfNotNull(
        external?.takeIf { held == null && it != name }?.let { row(R.string.crossplane_external_name, it) },
        config?.at("name")?.text()?.let { row(R.string.crossplane_provider_config, it) },
        policies.takeIf { it.isNotEmpty() && "*" !in it }?.let { row(R.string.crossplane_policies, if (it == listOf("Observe")) txt(R.string.crossplane_observed) else raw(it.joinToString())) },
      )
    return state(obj, now).page(rows, listOfNotNull(held?.let { raw(it.kind.lowercase()) to it }))
  }

  private fun State?.page(rows: List<Pair<Txt, Txt>>, links: List<Pair<Txt, Ref>>) = KindPage(rows = rows, links = links, headline = this?.headline, problem = this?.problem, health = this?.health)

  /** A Composition or one of its revisions: the kind it makes and the functions it runs, in order. */
  private fun composition(obj: JsonObject): KindPage {
    val spec = obj.at("spec")
    val type = spec?.at("compositeTypeRef")
    val kind = type?.at("kind")?.text()
    val steps =
      spec.list("pipeline").map { step ->
        val function = step.at("functionRef", "name")?.text()
        Entry(step.at("step")?.text().orEmpty(), function?.let(::raw), target = function?.let { Ref("Function", null, it, PACKAGES) })
      }
    val rows =
      listOfNotNull(
        spec?.at("revision")?.text()?.let { row(R.string.crossplane_revision, it) },
        type?.at("apiVersion")?.text()?.let { row(R.string.crossplane_makes_version, it) },
      )
    // A composition of resources, from before pipelines, has no step.
    val listTitle = if (steps.isEmpty()) null else txt(R.string.crossplane_steps)
    return KindPage(rows = rows, listTitle = listTitle, entries = steps, headline = kind?.let { txt(R.string.crossplane_makes, it) }, problem = obj.condition("ValidPipeline")?.takeIf { it.isFalse() }?.let(::why), lists = listOfNotNull(kind?.let(::everyOne)))
  }

  /** The definition of a composite: whether the cluster serves the kinds it makes, and each of them. */
  private fun definition(obj: JsonObject): KindPage {
    val spec = obj.at("spec")
    val established = obj.condition("Established")
    val offered = obj.condition("Offered")
    val broken = listOf(established, offered).firstOrNull { it.isFalse() }
    val kinds = listOfNotNull(spec?.at("names", "kind")?.text(), spec?.at("claimNames", "kind")?.text())
    val versions = spec.list("versions").mapNotNull { v -> v.at("name")?.text()?.takeIf { v.at("served")?.text() != "false" } }
    val rows =
      listOfNotNull(
        spec?.at("group")?.text()?.let { row(R.string.crossplane_group, it) },
        versions.takeIf { it.isNotEmpty() }?.let { row(R.string.crossplane_versions, it.joinToString()) },
        spec?.at("scope")?.text()?.let { row(R.string.crossplane_scope, it) },
      )
    val headline = if (established.isTrue() && broken == null) R.string.crossplane_established else R.string.crossplane_not_established
    return KindPage(rows = rows, headline = txt(headline), problem = broken?.let(::why), health = if (broken != null) PageHealth.FAIL else if (!established.isTrue()) PageHealth.PENDING else null, lists = kinds.map(::everyOne))
  }

  /** A row that lists the objects of [kind] in Search. */
  private fun everyOne(kind: String) = EntryList("made-$kind", txt(R.string.crossplane_made), listOf(Entry(kind, search = Search.withKind("", kind))))

  /** A provider, a function or a configuration: whether it is installed and works, and its version. */
  private fun installed(kind: String, obj: JsonObject): KindPage {
    val image = obj.at("spec", "package")?.text()
    val version = image?.let(::version)
    val current = obj.at("status", "currentRevision")?.text()
    val broken = listOf("Installed", "Healthy").map { it to obj.condition(it) }.firstOrNull { (_, c) -> c.isFalse() }
    val healthy = obj.condition("Healthy").isTrue()
    val headline = if (broken?.first == "Installed") R.string.crossplane_not_installed else if (broken != null) R.string.crossplane_not_healthy else if (healthy) R.string.state_healthy else R.string.crossplane_installing
    return KindPage(
      stats = listOfNotNull(version?.let { stat(it, R.string.crossplane_version) }),
      rows = listOfNotNull(image?.let { row(R.string.crossplane_package, if (version == null) it else it.replaceFirst(":$version", "")) }),
      headline = txt(headline),
      problem = broken?.second?.let(::why),
      health = if (broken != null) PageHealth.FAIL else if (healthy) null else PageHealth.PENDING,
      links = listOfNotNull(current?.let { txt(R.string.crossplane_link_revision) to Ref("${kind}Revision", null, it, PACKAGES) }),
    )
  }

  /** The tag of a package image, null when it is pinned by its digest alone. */
  private fun version(image: String): String? = image.substringBefore('@').substringAfterLast('/').substringAfter(':', "").ifEmpty { null }

  private fun groupOf(apiVersion: String?): String? = apiVersion?.takeIf { '/' in it }?.substringBefore('/')

  /** What [condition] says. "Creating" is what Crossplane calls any part that is not ready, however old: its message alone tells more. */
  private fun why(condition: JsonElement?): Txt? {
    val reason = condition?.at("reason")?.text().orEmpty()
    val message = condition?.at("message")?.text().orEmpty()
    return listOf(reason.takeIf { it != "Creating" || message.isEmpty() }.orEmpty(), message).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { null }?.let(::raw)
  }

  private fun time(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()

  private fun JsonObject.condition(type: String): JsonElement? = list("status", "conditions").firstOrNull { it.at("type")?.text() == type }

  private fun JsonElement?.isTrue(): Boolean = this?.at("status")?.text() == "True"

  private fun JsonElement?.isFalse(): Boolean = this?.at("status")?.text() == "False"

  private fun JsonElement?.list(vararg keys: String): List<JsonElement> = (this?.at(*keys) as? JsonArray).orEmpty()

  private fun JsonElement.at(vararg keys: String): JsonElement? = keys.fold(this as JsonElement?) { at, key -> (at as? JsonObject)?.get(key) }

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}
