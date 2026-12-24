package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What a Backup of Velero takes, read from its spec as Velero reads it: namespaces, kinds and
 * labels, each bounded by what is included, then by what is excluded.
 */
object VeleroScope {
  private const val EXCLUDED = "velero.io/exclude-from-backup"

  /** The phases of a backup whose files are written. */
  private val WRITTEN = setOf("Completed", "PartiallyFailed")

  /** The filters that tell kinds in a namespace from the others; a backup has these or the older ones. */
  private val BY_SCOPE = listOf("includedNamespaceScopedResources", "excludedNamespaceScopedResources", "includedClusterScopedResources", "excludedClusterScopedResources")

  /** What the status counts of the volumes a backup copied, by snapshots of the provider, of CSI, or moved by Velero. */
  private val VOLUMES = listOf("volumeSnapshotsCompleted", "csiVolumeSnapshotsCompleted", "backupItemOperationsCompleted")

  /** The [backup] as one that covers [of] at [now]; null when it does not, failed, runs or has expired. */
  fun cover(backup: JsonObject, of: Covered, now: Instant): Cover? {
    val phase = backup.text("status", "phase")
    val at = time(backup.text("status", "startTimestamp")) ?: time(backup.text("metadata", "creationTimestamp")) ?: return null
    if (phase !in WRITTEN || time(backup.text("status", "expiration"))?.isAfter(now) == false || backup.at("metadata", "deletionTimestamp") != null) return null
    val spec = backup.at("spec")
    if (!covers(spec, of)) return null
    val partial = phase == "PartiallyFailed"
    val notes =
      listOfNotNull(
        txt(R.string.cover_partial).takeIf { partial },
        txt(R.string.cover_part).takeIf { of.isCore("Namespace") && narrowed(spec) },
        txt(R.string.cover_no_volume).takeIf { of.isCore("PersistentVolumeClaim") && !copiesVolumes(backup) },
      )
    return Cover(Ref("Backup", backup.text("metadata", "namespace"), backup.text("metadata", "name").orEmpty(), VeleroPages.GROUP), IntegrationKind.VELERO, at, notes, look = partial)
  }

  /** The namespaces [backup] names, by name, when it names several; none when it takes one, all of them or those of a pattern. */
  fun namespaces(backup: JsonObject): List<String> =
    backup.at("spec").names("includedNamespaces").distinct().sorted().takeIf { all -> all.size > 1 && all.none { n -> n.any { it == '*' || it == '?' } } }.orEmpty()

  /** Whether a backup of [spec] takes [of]. A Namespace is taken with what it holds. */
  fun covers(spec: JsonElement?, of: Covered): Boolean =
    when {
      of.labels?.get(EXCLUDED) == "true" -> false
      of.isCore("Namespace") -> takes(spec, of.name)
      !labelled(spec, of.labels) -> false
      of.namespace != null -> takes(spec, of.namespace) && if (byScope(spec)) spec.takesKind(of, BY_SCOPE[0], BY_SCOPE[1]) else spec.takesKind(of, "includedResources", "excludedResources")
      // Of a cluster-wide kind, the newer filters take what they name alone.
      byScope(spec) -> spec.names(BY_SCOPE[2]).isNotEmpty() && spec.takesKind(of, BY_SCOPE[2], BY_SCOPE[3])
      else -> (spec.text("includeClusterResources")?.toBoolean() ?: everywhere(spec)) && spec.takesKind(of, "includedResources", "excludedResources")
    }

  /** Whether a backup of [spec] takes the objects of [namespace]. */
  private fun takes(spec: JsonElement?, namespace: String): Boolean {
    val included = spec.names("includedNamespaces")
    return spec.names("excludedNamespaces").none { picks(it, namespace) } && (included.isEmpty() || included.any { picks(it, namespace) })
  }

  private fun everywhere(spec: JsonElement?): Boolean = spec.names("excludedNamespaces").isEmpty() && spec.names("includedNamespaces").let { it.isEmpty() || "*" in it }

  private fun byScope(spec: JsonElement?): Boolean = BY_SCOPE.any { spec.names(it).isNotEmpty() }

  private fun JsonElement?.takesKind(of: Covered, included: String, excluded: String): Boolean {
    val taken = names(included)
    return names(excluded).none { it == "*" || of.isOf(it) } && (taken.isEmpty() || taken.any { it == "*" || of.isOf(it) })
  }

  /** The label selectors that narrow a backup of [spec]: an object needs to be picked by one of them. */
  private fun selectors(spec: JsonElement?): List<JsonElement> = (listOfNotNull(spec.at("labelSelector")) + spec.list("orLabelSelectors")).filter { LabelSelectors.text(it) != null }

  private fun labelled(spec: JsonElement?, labels: Map<String, String>?): Boolean = selectors(spec).let { all -> all.isEmpty() || labels != null && all.any { LabelSelectors.matches(it, labels) } }

  /** Whether a backup of [spec] leaves out some of what a namespace it takes holds. */
  private fun narrowed(spec: JsonElement?): Boolean =
    selectors(spec).isNotEmpty() ||
      listOf("excludedResources", BY_SCOPE[1]).any { spec.names(it).isNotEmpty() } ||
      listOf("includedResources", BY_SCOPE[0]).any { key -> spec.names(key).let { it.isNotEmpty() && "*" !in it } }

  private fun copiesVolumes(backup: JsonObject): Boolean =
    backup.text("spec", "defaultVolumesToFsBackup") == "true" || VOLUMES.any { (backup.text("status", it)?.toIntOrNull() ?: 0) > 0 }

  /** Whether [pattern], a name or one with `*` and `?`, picks [name]. */
  private fun picks(pattern: String, name: String): Boolean =
    if (pattern.none { it == '*' || it == '?' }) pattern == name
    else Regex(pattern.map { c -> if (c == '*') ".*" else if (c == '?') "." else Regex.escape("$c") }.joinToString("")).matches(name)

  private fun JsonElement?.names(key: String): List<String> = list(key).mapNotNull { it.text() }

  private fun time(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
