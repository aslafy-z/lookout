package casa.nerds.lookout.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.talos.TalosDebugRun
import kotlinx.serialization.Serializable

/** The root of the back stack: the main tabs, side by side, swiped between. */
@Serializable data object Tabs : NavKey

/** A tab of the navigation bar (phone) or rail (tablet, foldable), in swipe order. */
enum class TopLevel(@StringRes val label: Int, @DrawableRes val icon: Int) {
  NOW(R.string.tab_now, R.drawable.ic_now),
  ORBIT(R.string.tab_orbit, R.drawable.ic_machines),
  EVENTS(R.string.tab_events, R.drawable.ic_events),
  SEARCH(R.string.tab_browse, R.drawable.ic_browse),
}

/** The stored clusters and the app's own settings. */
@Serializable data object SettingsKey : NavKey

/** The dependencies of the build and their licenses. */
@Serializable data object LicensesKey : NavKey

/** One stored cluster, named by its [casa.nerds.lookout.store.StoredCluster.key]. */
@Serializable data class ClusterKey(val clusterKey: String) : NavKey

/** The Talos integration of the cluster in use: detection, talosconfig pairing. */
@Serializable data object TalosKey : NavKey

/** Any object the API can name; pods get their containers and logs on top. */
/** One object; [group] tells kinds of the same name apart (null for Lookout's built-in kinds). */
@Serializable data class ObjectKey(val kind: String, val namespace: String?, val name: String, val group: String? = null) : NavKey

/**
 * The built-in kind this key is of, null for a custom kind that only shares its name: a Service of
 * serving.knative.dev has neither the page nor the actions of the core one. A kind no built-in one
 * shares its name with is itself.
 */
val ObjectKey.builtIn: String?
  get() = kind.takeIf { group.isNullOrEmpty() || (ResourceTypes.forKind(kind)?.group ?: group) == group }

/**
 * Logs of [name]: one pod when [kind] is Pod, otherwise every pod of that workload, merged in
 * time order. With [history], it opens on what the cluster's log store kept of them.
 */
@Serializable
data class LogsKey(val namespace: String, val name: String, val container: String? = null, val previous: Boolean = false, val kind: String = "Pod", val history: Boolean = false) : NavKey

/** A Talos debug container: [run] on the machine named [machine], made from [image], the name the machine stored the pulled image under. */
@Serializable data class TalosDebugTarget(val machine: String, val run: TalosDebugRun, val image: String)

/**
 * A shell session in one container. With [terminal], [shell] runs in a terminal of its own; without, in line mode,
 * every line typed runs as `shell + line`. [node] names the node when [pod] is a node shell pod. With [talos] the
 * shell is a Talos debug container instead, always in a terminal: [pod] then holds the machine's name and no namespace.
 */
@Serializable
data class ShellKey(
  val namespace: String,
  val pod: String,
  val container: String,
  val shell: List<String>,
  val terminal: Boolean = false,
  val node: String? = null,
  val talos: TalosDebugTarget? = null,
) : NavKey

/** Search, opened with [query] already typed when a screen hands one over. */
/** A file Velero keeps of a backup or a restore, as last read: a log, what a backup holds, errors and warnings. */
@Serializable data class VeleroFileKey(val file: casa.nerds.lookout.kube.VeleroFile) : NavKey

@Serializable data class SearchKey(val query: String = "") : NavKey

/** Every object of the custom [kind] of [group], the list the Instances tab of its CustomResourceDefinition shows. */
@Serializable data class KindKey(val kind: String, val group: String? = null) : NavKey

/**
 * The schema of the [kind] of [group] (null for a built-in kind, found by its name), field by
 * field: at [version], else the version the cluster prefers; [field], a path, unfolded and
 * brought into view.
 */
@Serializable data class ExplainKey(val kind: String, val group: String? = null, val version: String? = null, val field: String? = null) : NavKey

@Serializable data object AlertsKey : NavKey

/** One alert of the Alertmanager in use, named by its fingerprint. */
@Serializable data class AlertKey(val fingerprint: String) : NavKey

/** The alert a link names: the alert list, which opens that alert once it is read, or says that it is gone. */
@Serializable data class AlertLinkKey(val fingerprint: String) : NavKey

/** The silences of the Alertmanager in use. */
@Serializable data object SilencesKey : NavKey

/** One silence of the Alertmanager in use, named by its id. */
@Serializable data class SilenceKey(val id: String) : NavKey

@Serializable data object ArgoAppsKey : NavKey

/** The releases installed with Helm. */
@Serializable data object HelmReleasesKey : NavKey

/** One Helm release, by the namespace that stores it and its name. */
@Serializable data class HelmReleaseKey(val namespace: String, val name: String) : NavKey

@Serializable data object CephKey : NavKey

/**
 * A machine of the cluster, by the [name] of its Node. [node] is the address the Talos API reaches
 * it at, given by a screen that read the machine through Talos; null lets the page find it from
 * the Node.
 */
@Serializable data class MachineKey(val node: String?, val name: String) : NavKey

/** The directory or the file at [path] on the Talos machine reached through [node]. */
@Serializable data class TalosFilesKey(val node: String?, val machine: String, val path: String) : NavKey

/** A Talos log of the machine reached through [node]: the Talos service [service], or the kernel's when null. */
@Serializable data class TalosLogKey(val node: String?, val machine: String, val service: String?) : NavKey

/** etcd, its member list asked of [node] (a control plane; null for the endpoint itself). */
@Serializable data class EtcdKey(val node: String?) : NavKey

/** Every resource type Lookout reads on the Talos machine reached through [node]. */
@Serializable data class TalosTypesKey(val node: String?, val machine: String) : NavKey

/** The resources of [type] (an id such as `Members.cluster.talos.dev`) on that machine. */
@Serializable data class TalosResourcesKey(val node: String?, val machine: String, val type: String) : NavKey

/** The resource [id] of [type] on that machine, on a page of its own. */
@Serializable data class TalosResourceKey(val node: String?, val machine: String, val type: String, val id: String) : NavKey

/** Every resource type Lookout reads, to pick the one to read on every Talos machine. */
@Serializable data object TalosFleetTypesKey : NavKey

/** The resources of [type] on every Talos machine of the cluster. */
@Serializable data class TalosFleetKey(val type: String, val filter: String = "") : NavKey
