package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.cloud.CloudProvider
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.oidc.needsSignIn

/** What the row of a context says about the way in. */
sealed interface ContextStatus {
  /** It opens: the row shows its server. */
  data object Ready : ContextStatus

  /** A cloud Lookout signs in at, with no credentials yet or refused ones. */
  data class CloudSignIn(val provider: CloudProvider) : ContextStatus

  /** An OpenID Connect issuer nobody is signed in to. */
  data object OidcSignIn : ContextStatus

  /** An exec plugin Lookout does not know: [program] names it, the long [detail] goes behind Details. */
  data class UnknownPlugin(val program: String, val detail: Txt) : ContextStatus

  /** Anything else that keeps it from opening, in the words of the kubeconfig check, and its [fix]. */
  data class Broken(val problem: Txt, val fix: Txt?) : ContextStatus

  companion object {
    /** [signIn] is the state of its cloud or issuer sign-in, null when it has none or it is not read yet. */
    fun of(cluster: StoredCluster, signIn: OidcStatus?, nowSeconds: Long): ContextStatus {
      val program = cluster.execProgram
      return when {
        program != null -> UnknownPlugin(program, joined(". ", cluster.problem, cluster.fix) ?: raw(program))
        cluster.problem != null -> Broken(cluster.problem, cluster.fix)
        signIn?.needsSignIn(nowSeconds) != true -> Ready
        cluster.cloud != null -> CloudSignIn(cluster.cloud)
        else -> OidcSignIn
      }
    }
  }
}

/** The parts of a cluster's page, in the order the page shows them. */
enum class ClusterPart {
  /** Why the cluster cannot be read and the way to sign in: the one place that says so. */
  SIGN_IN_CARD,

  /** Who is signed in at the cloud, and when the token is made again. */
  SIGN_IN_ROW,
  OIDC_FACTS,

  /** Who every call acts as (`kubectl --as`): a setting of any cluster but the demo, signed in or not. */
  ACT_AS,

  /** Whether a talosconfig is paired: right after how the cluster is reached, since it is the other way in. */
  TALOS,
  ACCESS,
  VERSIONS,
  INTEGRATIONS,

  /** How the Machines tab groups the nodes of this cluster. */
  MACHINES,
  NOT_IN_USE,
  SAFETY,
  NODE_SHELLS,
}

object ClusterParts {
  /**
   * Whether nothing can be read before a sign-in. A cloud cluster whose state is not read yet
   * ([signIn] null) counts as signed out, so what needs the connection never shows for a moment.
   */
  fun signedOut(cloud: CloudProvider?, signIn: OidcStatus?, nowSeconds: Long): Boolean = signIn?.needsSignIn(nowSeconds) ?: (cloud != null)

  /**
   * The parts of the page, in order. While signed out the parts that read the cluster are left
   * out: the sign-in card says why, once. The Talos part shows only on a [talos] cluster (a
   * node reports Talos, the nodes cannot be read, or a talosconfig is paired), never on the [demo].
   */
  fun of(cloud: CloudProvider?, oidc: Boolean, signIn: OidcStatus?, inUse: Boolean, nowSeconds: Long, talos: Boolean, demo: Boolean = false): List<ClusterPart> {
    val out = signedOut(cloud, signIn, nowSeconds)
    return buildList {
      if (cloud != null && signIn != null) add(if (out) ClusterPart.SIGN_IN_CARD else ClusterPart.SIGN_IN_ROW)
      if (oidc && signIn != null) add(ClusterPart.OIDC_FACTS)
      if (!demo) add(ClusterPart.ACT_AS)
      if (inUse && !out) {
        add(ClusterPart.ACCESS)
        add(ClusterPart.VERSIONS)
        add(ClusterPart.INTEGRATIONS)
        add(ClusterPart.MACHINES)
        // The demo reaches no machine: it has no talosconfig to pair.
        if (talos && !demo) add(ClusterPart.TALOS)
      }
      if (!inUse) add(ClusterPart.NOT_IN_USE)
      add(ClusterPart.SAFETY)
      if (inUse && !out) add(ClusterPart.NODE_SHELLS)
    }.sorted()
  }
}
