package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/** An object a backup may cover: one of [kind], in [namespace] (null for one in none). [labels] is null when they are not known. */
class Covered(val kind: ApiKind, val namespace: String?, val name: String, val labels: Map<String, String>?) {

  /** Whether [resource] names its kind as the API server resolves it: plural, singular or short name, in any case, with its group or without. */
  fun isOf(resource: String): Boolean {
    val word = resource.lowercase().substringBefore('.')
    val group = resource.lowercase().substringAfter('.', "")
    return (group.isEmpty() || group == kind.type.group) && (word == kind.type.plural || word == kind.singular || word in kind.shortNames)
  }

  /** Whether it is a [kind] of Kubernetes' core group. */
  fun isCore(kind: String): Boolean = this.kind.kind == kind && this.kind.type.group.isEmpty()
}

/**
 * A backup of the integration [by], taken [at], whose scope takes an object: its contents alone
 * prove that it holds it. [notes] say what it may lack, and [look] that it went wrong in part.
 */
data class Cover(val target: Ref, val by: IntegrationKind, val at: Instant, val notes: List<Txt> = emptyList(), val look: Boolean = false)

/** The backups that cover an object, as its page tells them. */
object Covers {

  /** The kinds their owner or the cluster makes again, or that no restore brings back. */
  private val NOT_RESTORED = setOf("Pod", "ReplicaSet", "ControllerRevision", "Endpoints", "EndpointSlice", "Event", "Lease", "Node", "CSINode", "VolumeAttachment")

  /** The groups of what backs up: a restore leaves out the backups themselves. */
  private val OF_BACKUPS = setOf(VeleroPages.GROUP, KopiurPages.GROUP)

  /** Whether the backups of an object of [type] are worth telling once it is gone. */
  fun tells(type: ResourceType): Boolean = type.kind !in NOT_RESTORED && type.group !in OF_BACKUPS

  /** The list of [covers] for the page of an object made at [created]; null for none. */
  fun list(covers: List<Cover>, created: Instant?, now: Instant): EntryList? =
    if (covers.isEmpty()) null else EntryList("covers", txt(R.string.list_covers), covers.map { entry(it, created, now) })

  private fun entry(cover: Cover, created: Instant?, now: Instant): Entry {
    val earlier = txt(R.string.cover_earlier).takeIf { created != null && cover.at.isBefore(created) }
    return Entry(
      cover.target.name,
      (listOf(raw(cover.by.title), ObjectFacts.ago(cover.at, now)) + cover.notes + listOfNotNull(earlier)).joined(" · "),
      target = cover.target,
      look = cover.look,
    )
  }
}
