package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.AttentionItem

/** The parts of Now a snapshot saves beside the nodes and pods, each made again by a read of its own. */
enum class NowPart {
  GIT_OPS,
  STORAGE,
  CERTIFICATES,
  DATABASES,
  CLAIMS,
  FLUX,
  TALOS,
  ETCD,
  ALERTS,
  FLEET,
  HELM,
  KARPENTER,
  AUTOSCALER,
  VPAS,
  SCRAPES,
  VELERO,
  KOPIUR,
  VOLUMES,
  ALERT_RULES,
}

/** This state with [part] told by a read of this run, no longer as the snapshot saved it. */
fun NowUiState.Ready.read(part: NowPart): NowUiState.Ready = if (part in saved) copy(saved = saved - part) else this

/**
 * This state once the nodes and pods were read and worked out into [items] at [at]. When the
 * cluster failed while parts of the snapshot showed ([failedMeanwhile]), the parts not read
 * again since are older than its return: their items and tiles go, unknown until their reads
 * answer. Otherwise they stay until then, which is what a cold start opens on.
 */
fun NowUiState.Ready.assessed(items: List<AttentionItem>, at: Long, failedMeanwhile: Boolean): NowUiState.Ready {
  val live = copy(core = items, savedAt = null, readAt = at)
  return if (failedMeanwhile) live.without(saved) else live
}

/** This state without what the snapshot saved of [parts]. */
private fun NowUiState.Ready.without(parts: Set<NowPart>): NowUiState.Ready =
  parts.fold(copy(saved = saved - parts)) { s, part ->
    val m = s.summary
    when (part) {
      NowPart.GIT_OPS -> s.copy(gitOps = emptyList(), argoSyncs = emptyList(), summary = m.copy(appsSynced = null, apps = null, appsWarn = false))
      NowPart.STORAGE -> s.copy(storage = emptyList(), summary = m.copy(cephHealth = null, cephFill = null))
      NowPart.CERTIFICATES -> s.copy(certificates = emptyList())
      NowPart.DATABASES -> s.copy(databases = emptyList())
      NowPart.CLAIMS -> s.copy(claims = emptyList())
      NowPart.FLUX -> s.copy(flux = emptyList())
      NowPart.TALOS -> s.copy(talos = emptyList())
      NowPart.ETCD -> s.copy(etcdTrouble = emptyList(), summary = m.copy(etcdMembers = null, etcdNoLeader = false))
      NowPart.ALERTS -> s.copy(alerts = emptyList(), summary = m.copy(firingAlerts = null))
      NowPart.FLEET -> s.copy(fleet = emptyList())
      NowPart.HELM -> s.copy(helm = emptyList(), helmRevisions = emptyList(), summary = m.copy(helmDeployed = null, helmReleases = null, helmWarn = false))
      NowPart.KARPENTER -> s.copy(karpenter = emptyList(), summary = m.copy(nodePoolsOk = null, nodePools = null))
      NowPart.AUTOSCALER -> s.copy(autoscaler = emptyList(), summary = m.copy(autoscalerState = null, autoscalerGroups = null, autoscalerGroupsOk = null))
      NowPart.VPAS -> s.copy(vpas = emptyList())
      NowPart.SCRAPES -> s.copy(scrapes = emptyList())
      NowPart.VELERO -> s.copy(velero = emptyList())
      NowPart.KOPIUR -> s.copy(kopiur = emptyList())
      NowPart.VOLUMES -> s.copy(volumes = emptyList(), volumesAhead = emptyList())
      NowPart.ALERT_RULES -> s.copy(alertRules = emptyList())
    }
  }
