package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * The alerts of the Alertmanager in use, silenced and inhibited ones included, with that
 * Alertmanager. They are no objects: Now takes the critical ones as [firing] tells them, each on
 * the item of the object it names when there is one.
 */
object AlertmanagerModule : IntegrationModule<Pair<Integration, List<AmAlert>>> {
  override val kind = IntegrationKind.ALERTMANAGER

  /** Read through a Service, not as a list of the API server. */
  override val lists = emptySet<Listed>()

  override val watched = emptyMap<String, Set<String>>()

  /** Its screens show the same read. */
  override val pace = ReadPace.PODS

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): Pair<Integration, List<AmAlert>> = read(kube, versionOf, SharedLists.None)

  override suspend fun read(kube: KubeClient, versionOf: VersionOf, shared: SharedLists): Pair<Integration, List<AmAlert>> {
    val am = shared.active(kind) ?: refuse(txt(R.string.error_no_alertmanager))
    return am to Integrations.alerts(kube, am)
  }

  override fun problems(read: Pair<Integration, List<AmAlert>>, now: Instant): List<AttentionItem.OfModule> = emptyList()

  override fun firing(read: Pair<Integration, List<AmAlert>>?): Firing {
    val alerts = read?.second ?: return Firing()
    val machines = AlertObjects.criticalByHost(alerts).mapValues { (_, about) -> about.map { it.name }.distinct() }
    return Firing(alerts.count { it.counted }, alerts.count { it.critical }, Attention.alerts(alerts), machines)
  }

  override fun groupTitle(trouble: String): Int? = null
}
