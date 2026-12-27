package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.VolumeSizes.larger
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.serialization.json.JsonObject

/**
 * The claims a StatefulSet makes: one of each of its `volumeClaimTemplates` for each replica,
 * named `<template>-<set>-<number>`. They outlive a scale down unless the set asks otherwise
 * ([dropped]), and the API server refuses a change of a template: a claim is given more room on its
 * own, and a replica added later starts with the size of the template.
 */
object SetClaims {
  /** The [name] a template gives its claims, and the [size] it makes them with. */
  data class Template(val name: String, val size: String?)

  fun templates(set: JsonObject): List<Template> =
    set.list("spec", "volumeClaimTemplates").mapNotNull { t -> t.at("metadata", "name").text()?.let { Template(it, t.at("spec", "resources", "requests", "storage").text()) } }

  /** The claims among [claims] whose name is [prefix] and a number, by that number. */
  private fun numbered(prefix: String, claims: List<JsonObject>): List<Pair<Int, JsonObject>> =
    claims.mapNotNull { c -> nameOf(c).takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf { n -> n.all(Char::isDigit) }?.toIntOrNull()?.let { it to c } }.sortedBy { it.first }

  private fun nameOf(obj: JsonObject): String = obj.text("metadata", "name").orEmpty()

  /** The claims of each template of [set] among [claims], those of its namespace. */
  private fun made(set: JsonObject, claims: List<JsonObject>): Map<Template, List<Pair<Int, JsonObject>>> =
    templates(set).associateWith { numbered("${it.name}-${nameOf(set)}-", claims) }

  /** Those of [names], the claims of its namespace, that [set] made. */
  fun namesOf(set: JsonObject, names: List<String>): List<String> {
    val prefixes = templates(set).map { "${it.name}-${nameOf(set)}-" }
    return names.filter { name -> prefixes.any { name.startsWith(it) && name.length > it.length && name.drop(it.length).all(Char::isDigit) } }
  }

  /**
   * The claims, each as its namespace and its name, Kubernetes deletes when [set] goes [from] so many
   * replicas [to] fewer: those of each replica it stops, when its `persistentVolumeClaimRetentionPolicy` says so.
   */
  fun dropped(set: JsonObject, from: Int, to: Int): Set<Pair<String, String>> {
    if (set.text("spec", "persistentVolumeClaimRetentionPolicy", "whenScaled") != "Delete") return emptySet()
    val stopped = firstOf(set).let { it + to until it + from }
    return templates(set).flatMapTo(LinkedHashSet()) { t -> stopped.map { set.text("metadata", "namespace").orEmpty() to "${t.name}-${nameOf(set)}-$it" } }
  }

  /** The number of the first replica of [set]. */
  private fun firstOf(set: JsonObject): Int = set.at("spec", "ordinals", "start").text()?.toIntOrNull() ?: 0

  /** The numbers of the replicas [set] asks for. */
  private fun ordinals(set: JsonObject): IntRange {
    val first = firstOf(set)
    return first until first + (set.at("spec", "replicas").text()?.toIntOrNull() ?: 1)
  }

  /** Those of [made] a replica of [set] uses, without the ones a scale down left; all of them for a set scaled to none, whose replicas come back to them. */
  private fun used(set: JsonObject, made: List<Pair<Int, JsonObject>>): List<JsonObject> {
    val replicas = ordinals(set)
    return (if (replicas.isEmpty()) made else made.filter { it.first in replicas }).map { it.second }
  }

  /**
   * The volumes of the replicas of [set], how full each one is by [use], those a scale down left
   * behind, and the template whose size is another than that of its claims. Null for a set
   * without any.
   */
  fun list(set: JsonObject, claims: List<JsonObject>, use: VolumeUse?): EntryList? {
    val namespace = set.text("metadata", "namespace").orEmpty()
    val replicas = ordinals(set)
    val entries =
      made(set, claims).flatMap { (template, made) ->
        val next = template.size?.takeIf { size -> made.any { (_, c) -> bytes(ObjectEdits.size(c)) != bytes(size) } }
        made.map { (number, claim) -> entry(namespace, claim, use, used = number in replicas) } + listOfNotNull(next?.let { Entry(template.name, txt(R.string.set_claims_next, it), look = true) })
      }
    return entries.takeIf { it.isNotEmpty() }?.let { EntryList("claims", txt(R.string.set_claims), it) }
  }

  private fun entry(namespace: String, claim: JsonObject, use: VolumeUse?, used: Boolean): Entry {
    val name = nameOf(claim)
    val fill = use?.of(namespace, name)?.takeIf { !it.shared }
    val size = ClaimGrowth.of(claim)?.let { txt(R.string.object_claim_growing, it.from, it.to) } ?: ObjectEdits.size(claim)?.let(::raw)
    val detail = listOfNotNull(size, fill?.let { raw("${it.percent.toInt()} %") }, txt(R.string.set_claims_unused).takeIf { !used }).joined(" · ")
    return Entry(
      name,
      detail,
      ok = if (fill != null && fill.percent >= Attention.VOLUME_FULL) false else null,
      target = Ref("PersistentVolumeClaim", namespace, name),
      look = fill != null && fill.percent >= Attention.VOLUME_WARN,
    )
  }

  /** More room for the claims among [claims] that the replicas of [set] use; null when it has none that can grow. */
  fun grow(set: JsonObject, claims: List<JsonObject>): Grow? =
    grow(set.text("metadata", "namespace").orEmpty(), nameOf(set), made(set, claims).entries.associate { (template, made) -> template.name to used(set, made) })

  /**
   * More room for the [claim] that the pod [pod] of the StatefulSet [set] mounts and for those
   * the same template made for its other replicas, among [claims]; null when it is the only one.
   */
  fun beside(claim: String, pod: String, set: JsonObject, claims: List<JsonObject>): Grow? {
    val template = claim.removeSuffix("-$pod")
    if (template == claim) return null
    val name = nameOf(set)
    return grow(set.text("metadata", "namespace").orEmpty(), name, mapOf(template to used(set, numbered("$template-$name-", claims))))?.takeIf { g -> g.volumes.getValue(template).let { all -> all.size > 1 && all.any { it.claim == claim } } }
  }

  private fun grow(namespace: String, set: String, volumes: Map<String, List<JsonObject>>): Grow? =
    volumes
      .mapValues { (_, claims) -> claims.filter { it.text("status", "phase") == "Bound" }.mapNotNull { c -> ObjectEdits.size(c)?.takeIf { larger(it).isNotEmpty() }?.let { Held(nameOf(c), it) } } }
      .filterValues { it.isNotEmpty() }
      .takeIf { it.isNotEmpty() }
      ?.let { Grow(namespace, set, it) }

  private fun bytes(size: String?): Double = size?.let(NodeUsageParse::bytes) ?: 0.0

  private fun smallest(claims: List<Held>): String = claims.minBy { bytes(it.size) }.size

  /** A bound [claim] and the [size] it asks for. */
  data class Held(val claim: String, val size: String)

  /**
   * More room, [to], for the claims of the StatefulSet [name] that its template [volume] made:
   * each of [volumes] that asks for less. They are sent one by one, once each was checked.
   */
  data class Grow(
    override val namespace: String,
    override val name: String,
    val volumes: Map<String, List<Held>>,
    val volume: String = volumes.keys.first(),
    val to: String = larger(smallest(volumes.getValue(volume))).first(),
  ) : ModuleWrite {
    override val module: IntegrationKind?
      get() = null

    override val label
      get() = R.string.write_grow

    override val title
      get() = R.string.write_grow_title

    override val done
      get() = R.string.write_grow_done

    override val effect
      get() = R.string.write_set_grow_effect

    override val detail
      get() = R.string.write_set_grow_detail

    override val seldom
      get() = true

    /** The claims that ask for less than [to]. */
    private val behind: List<Held>
      get() = volumes.getValue(volume).filter { bytes(it.size) < bytes(to) }

    override val parts
      get() =
        listOfNotNull(
          if (volumes.size > 1) WritePart.Pick(txt(R.string.write_grow_volume), volumes.keys.toList(), volume) { Grow(namespace, name, volumes, it) } else null,
          WritePart.Pick(txt(R.string.write_grow_size, smallest(volumes.getValue(volume))), larger(smallest(volumes.getValue(volume))), to) { copy(to = it) },
          WritePart.Names(raw(behind.joinToString("\n") { it.claim })),
        )

    override suspend fun send(api: WriteApi): Sent {
      val edit = ObjectEdit.Size(to)
      val claims = behind.map { h -> h.claim to api.get(path(h.claim)) }
      // One that asks for as much or more since its page was read is left as it is: while it grows, it could be asked for less.
      val taking = claims.filter { (_, c) -> bytes(ObjectEdits.size(c)) < bytes(to) && ObjectEdits.refusal(c, edit) == null }
      if (taking.isEmpty()) throw TxtException(claims.firstNotNullOfOrNull { (_, c) -> ObjectEdits.refusal(c, edit) } ?: txt(R.string.edit_refused_size_same, ObjectEdits.size(claims.first().second).orEmpty()))
      val caution = api.growable(taking.first().second.text("spec", "storageClassName"))
      val sent = mutableListOf<Sent>()
      for ((claim, held) in taking) {
        try {
          sent += api.patch(path(claim), ObjectEdits.patch(held, edit).body)
        } catch (e: IOException) {
          if (sent.isEmpty() || api.checking) throw e
          throw PartlyDoneException(txt(R.string.write_set_grow_partly, claim, e.message.orEmpty(), taking.take(sent.size).joinToString { it.first }), e)
        }
      }
      return sent.last().copy(ahead = sent.dropLast(1), caution = caution)
    }

    private fun path(claim: String) = "/api/v1/namespaces/$namespace/persistentvolumeclaims/$claim"
  }
}

/**
 * Refuses more room for the volumes of [storageClass] when it gives none, by its name. Gives what
 * to say when these credentials cannot read it.
 */
suspend fun WriteApi.growable(storageClass: String?): Txt? {
  val read =
    try {
      storageClass?.let { get("/apis/storage.k8s.io/v1/storageclasses/$it") }
    } catch (_: KubeApiException) {
      null
    }
  if (storageClass == null || read == null) return txt(R.string.write_grow_unknown)
  checkTxt(read.text("allowVolumeExpansion") == "true") { txt(R.string.edit_size_not_allowed, storageClass) }
  return null
}
