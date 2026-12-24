package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.text.Txt
import java.time.Instant

/** An object a backup may cover: one of [kind], in [namespace] (null for one in none). [labels] is null when they are not known. */
class Covered(val kind: ApiKind, val namespace: String?, val name: String, val labels: Map<String, String>?)

/**
 * A backup of the integration [by], taken [at], whose scope takes an object: its contents alone
 * prove that it holds it. [notes] say what it may lack, and [look] that it went wrong in part.
 */
data class Cover(val target: Ref, val by: IntegrationKind, val at: Instant, val notes: List<Txt> = emptyList(), val look: Boolean = false)

/** The backups that cover an object, as its page tells them. */
object Covers {

  /** Whether the backups of an object of [type] are worth telling once it is gone. */
  @Suppress("UNUSED_PARAMETER") fun tells(type: ResourceType): Boolean = false

  /** The list of [covers] for the page of an object made at [created]; null for none. */
  @Suppress("UNUSED_PARAMETER") fun list(covers: List<Cover>, created: Instant?, now: Instant): EntryList? = null
}
