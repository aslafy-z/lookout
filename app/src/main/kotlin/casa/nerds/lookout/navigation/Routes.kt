package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey

/**
 * The integration screen an object has, when Lookout has one: an Argo CD Application opens the
 * app detail, a Rook CephCluster the Ceph screen, whichever way it was reached (Search, Events,
 * a link). A null group (an event names kinds without their group) counts as the integration's.
 */
fun integrationScreen(key: ObjectKey): NavKey? =
  when {
    key.kind == "Application" && key.group in setOf(null, "argoproj.io") && key.namespace != null -> ArgoAppKey(key.namespace, key.name)
    key.kind == "CephCluster" && key.group in setOf(null, "ceph.rook.io") -> CephKey
    else -> null
  }
