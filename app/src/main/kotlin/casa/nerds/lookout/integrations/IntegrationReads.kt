package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.VersionOf
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The lists of integration kinds Now reads, each at the version Lookout knows that the cluster serves ([VersionOf]). */
object IntegrationReads {
  /**
   * Every object of the [kind] of [group], served as [plural], the credentials may read, as
   * JSON; one of the whole cluster when not [namespaced]. None when the cluster serves the kind at no version Lookout knows: what the
   * code cannot read is skipped, not failed.
   */
  suspend fun listed(kube: KubeClient, versionOf: VersionOf, group: String, kind: String, plural: String, namespaced: Boolean = true): List<JsonObject> {
    val version = versionOf(group, kind) ?: return emptyList()
    return kube.access.list(Listed(group, plural, namespaced)) { namespace -> items(kube.raw(KubeClient.collection("/apis/$group/$version", plural, namespace))) }
  }

  /**
   * The kinds of one read of several: those the credentials refused, and whether one answered.
   * A read with some kinds refused keeps the others; [casa.nerds.lookout.kube.Access] keeps the
   * refusals, which Now counts as a part of that integration it could not read.
   */
  internal class Kinds {
    val refusals = CopyOnWriteArrayList<ListRefusedException>()
    @Volatile var answered = false

    /** Fails as refused when a kind was refused and none the cluster serves answered. */
    fun check() {
      if (!answered && refusals.isNotEmpty()) throw refusals.first()
    }
  }

  /**
   * One kind of a read of several, none when the cluster does not serve it or the credentials
   * may not list it, so the others still count; [kinds] keeps what happened.
   */
  internal suspend fun kept(kinds: Kinds, kube: KubeClient, versionOf: VersionOf, group: String, kind: String, plural: String, namespaced: Boolean = true): List<JsonObject> {
    if (versionOf(group, kind) == null) return emptyList()
    return try {
      gone404 { listed(kube, versionOf, group, kind, plural, namespaced).also { kinds.answered = true } }
    } catch (e: ListRefusedException) {
      kinds.refusals += e
      emptyList()
    }
  }

  internal suspend fun gone404(read: suspend () -> List<JsonObject>): List<JsonObject> =
    try {
      read()
    } catch (e: KubeApiException) {
      if (e.code == 404) emptyList() else throw e
    }

  internal fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

  /** The same, each with its [kind], which the items of a list may come without and a row needs to open them. */
  internal fun items(list: JsonObject, kind: String): List<JsonObject> = items(list).map { JsonObject(it + ("kind" to JsonPrimitive(kind))) }

  /** The objects of [kind] in [namespace], none when the cluster does not serve it; null when they could not be read. */
  suspend fun within(kube: KubeClient, versionOf: VersionOf, group: String, kind: String, plural: String, namespace: String): List<JsonObject>? {
    val version = versionOf(group, kind) ?: return emptyList()
    return runCatching { gone404 { items(kube.raw(KubeClient.collection("/apis/$group/$version", plural, namespace)), kind) } }.getOrNull()
  }

  /** The objects of [kind] the label [selector] picks, all without one, in [namespace] or across the cluster, for the page of the object they belong to; none when they cannot be read. */
  suspend fun labelled(kube: KubeClient, versionOf: VersionOf, group: String, kind: String, plural: String, namespace: String?, selector: String? = null): List<JsonObject> {
    val version = versionOf(group, kind) ?: return emptyList()
    val path = KubeClient.collection("/apis/$group/$version", plural, namespace) + selector?.let { "?labelSelector=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
    return runCatching { kube.raw(path) }.getOrNull()?.let { items(it, kind) }.orEmpty()
  }
}
