package casa.nerds.lookout.integrations

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.builtIn

/** Which object of the cluster an alert is about. */
object AlertObjects {
  /** The kinds an alert label can name that have an object page, and whether they live in a namespace. */
  internal val kinds =
    mapOf(
      "persistentvolumeclaim" to ("PersistentVolumeClaim" to true),
      "deployment" to ("Deployment" to true),
      "statefulset" to ("StatefulSet" to true),
      "daemonset" to ("DaemonSet" to true),
      "cronjob" to ("CronJob" to true),
      "job_name" to ("Job" to true),
      "horizontalpodautoscaler" to ("HorizontalPodAutoscaler" to true),
      "poddisruptionbudget" to ("PodDisruptionBudget" to true),
      "resourcequota" to ("ResourceQuota" to true),
      "persistentvolume" to ("PersistentVolume" to false),
      "pod" to ("Pod" to true),
      "node" to ("Node" to false),
      "service" to ("Service" to true),
      "namespace" to ("Namespace" to false),
    )

  /** The page of the object [alert] names, or null when it names none that has one here: another cluster may have an object of the same name. */
  fun keyOf(alert: AmAlert): ObjectKey? {
    if (alert.elsewhere != null) return null
    val name = alert.target ?: return null
    alert.custom?.let { (kind, group) -> return ObjectKey(kind, alert.targetNamespace, name, group) }
    val (kind, namespaced) = kinds[alert.targetLabel] ?: return null
    if (!namespaced) return ObjectKey(kind, null, name)
    return alert.targetNamespace?.let { ObjectKey(kind, it, name) }
  }

  /**
   * The alerts of [alerts] that count and are about the object at [key], the critical ones first,
   * then the oldest. A machine has [hosts], its name and its address: an alert on what a node
   * exporter measures (a full disk) names it only by the `instance` it was read from.
   */
  fun about(alerts: List<AmAlert>, key: ObjectKey, hosts: Set<String> = emptySet()): List<AmAlert> =
    alerts.filter { a -> a.counted && (names(a, key) || (hosts.isNotEmpty() && a.machine in hosts)) }.sortedWith(ORDER)

  /** The alerts of [alerts] about the object at [key], as [about] finds them, that a silence holds back: what is wrong with it that rings no one. */
  fun silenced(alerts: List<AmAlert>, key: ObjectKey, hosts: Set<String> = emptySet()): List<AmAlert> =
    alerts.filter { a -> a.silenced && a.elsewhere == null && a.severity != "none" && (names(a, key) || (hosts.isNotEmpty() && a.machine in hosts)) }.sortedWith(ORDER)

  /**
   * The critical alerts of [alerts] about a machine, by each name the alert gives it: its Node, or the host its node
   * exporter was read from. They are those [about] finds for that machine, in the same order, for a list of many machines.
   */
  fun criticalByHost(alerts: List<AmAlert>): Map<String, List<AmAlert>> {
    val byHost = HashMap<String, MutableList<AmAlert>>()
    for (a in alerts.filter { it.counted && it.critical }.sortedWith(ORDER)) {
      for (host in setOfNotNull(keyOf(a)?.takeIf { it.kind == "Node" }?.name, a.machine)) byHost.getOrPut(host) { ArrayList() }.add(a)
    }
    return byHost
  }

  private val ORDER = compareBy<AmAlert>({ !it.critical }, { it.startsAt.orEmpty() }, { it.fingerprint })

  private fun names(alert: AmAlert, key: ObjectKey): Boolean =
    keyOf(alert)?.let { it.kind == key.kind && it.namespace == key.namespace && it.name == key.name && (if (it.group == null) key.builtIn != null else it.group == key.group) } == true
}
