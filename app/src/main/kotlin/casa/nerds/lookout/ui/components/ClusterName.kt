package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.store.StoredCluster

/** What [cluster] is called on screen: the name the person gave it, else its context name. */
@Composable
fun clusterName(cluster: StoredCluster): String = clusterName(cluster.key, cluster.context)

/** What the cluster stored under [clusterKey] is called on screen, [context] when it has no name of its own. */
@Composable
fun clusterName(clusterKey: String, context: String): String {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val names by app.clusters.names.collectAsStateWithLifecycle()
  return names[clusterKey] ?: context
}
