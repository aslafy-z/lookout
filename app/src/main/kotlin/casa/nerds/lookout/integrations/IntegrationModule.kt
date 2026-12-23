package casa.nerds.lookout.integrations

import androidx.annotation.StringRes
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.VersionOf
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

  /** Reads what [problems] is worked out from. Made every five minutes while Now shows. */
  suspend fun read(kube: KubeClient, versionOf: VersionOf): R

  /** What of [read] needs a person at [now], the worst first. */
  fun problems(read: R, now: Instant): List<AttentionItem.OfModule>

  /** The title of a card of several items in the same [trouble]; it takes their count. */
  @StringRes fun groupTitle(trouble: String): Int
}

object IntegrationModules {
  val all: List<IntegrationModule<*>> = listOf(CrossplaneModule)

  fun of(kind: IntegrationKind): IntegrationModule<*>? = all.firstOrNull { it.kind == kind }
}
