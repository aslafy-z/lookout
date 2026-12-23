package casa.nerds.lookout.integrations

import androidx.annotation.StringRes
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import java.time.Instant

/**
 * What one integration brings to Now, the widget, the snapshot and the pins, which ask
 * [IntegrationModules] and name none. It returns data, which the shared code draws. It is given
 * a client by [casa.nerds.lookout.data.ClusterData] for its reads only: a write never goes
 * through here. [R] is what one read brings back.
 */
interface IntegrationModule<R> {
  val kind: IntegrationKind

  /** The lists [read] makes, for Now to say when the credentials may not read one whole. */
  val lists: Set<Listed>

  /** The kinds whose trouble [problems] tells, by group: a pin of one with no item is known to be fine. */
  val watched: Map<String, Set<String>>

  /** Whether [read] is made as often as the pods while Now shows, and not every five minutes. */
  val live: Boolean
    get() = false

  /** What the ids of its items end with. A snooze is stored by it, so it never changes. */
  val reasonClass: String
    get() = kind.name.lowercase()

  /** Reads what [problems] is worked out from. */
  suspend fun read(kube: KubeClient, versionOf: VersionOf): R

  /** The same with the lists Lookout already holds, for a read that need not make them again. */
  suspend fun read(kube: KubeClient, versionOf: VersionOf, shared: SharedLists): R = read(kube, versionOf)

  /** What of [read] needs a person at [now], the worst first. */
  fun problems(read: R, now: Instant): List<AttentionItem.OfModule>

  /** What a row calls an item of [kind]: more than the kind for one that several integrations have (a Restore). */
  fun named(kind: String): Txt = raw(kind)

  /** The same when the last read told [before], for an object whose state says nothing while it tries again. */
  fun problems(read: R, now: Instant, before: List<AttentionItem.OfModule>): List<AttentionItem.OfModule> = problems(read, now)

  /** Whether [trouble] is about when something runs, not about how it went: it is snoozed on its own, so that a failure is still told. */
  fun timing(trouble: String): Boolean = false

  /** What of [read] runs soon after [now], for "Coming up"; null for an integration that schedules nothing. */
  fun runsAhead(read: R, now: Instant): List<ComingUp.Run>? = null

  /** The certificates of [read] close to their end at [now] and not told by [problems], for "Coming up". */
  fun endsAhead(read: R, now: Instant): List<ComingUp.Certificate> = emptyList()

  /** The title of a card of several items in the same [trouble]; it takes their count. */
  @StringRes fun groupTitle(trouble: String): Int
}

/** What the shared lists of the cluster hold when a module reads; a list not read yet is null. */
class SharedLists(val pods: List<PodSummary>? = null)

/** One read of a module as Now takes it: what needs a person ([trouble]), the certificates close to their end ([endsAhead]), and what runs soon after an instant, null when it schedules nothing. */
class ModuleRead(val trouble: List<AttentionItem>, val endsAhead: List<ComingUp.Certificate>, val runsAhead: (Instant) -> List<ComingUp.Run>?)

object IntegrationModules {
  /** In the order Now lists their items of the same severity. */
  val all: List<IntegrationModule<*>> = listOf(VpaModule, CloudNativePgModule, FluxModule, CertManagerModule, VeleroModule, KopiurModule, CrossplaneModule)

  fun of(kind: IntegrationKind): IntegrationModule<*>? = all.firstOrNull { it.kind == kind }

  /** What the modules [told], in the order of [all]: not in that of their answers. */
  fun items(told: Map<IntegrationKind, List<AttentionItem>>): List<AttentionItem> = all.flatMap { told[it.kind].orEmpty() }
}
