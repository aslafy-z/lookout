package casa.nerds.lookout.kube

/** A node label that names the pool of its node, and who sets it. [id] when its value is the pool's id, not its name. */
data class PoolLabel(val key: String, val provider: String, val id: Boolean = false)

/** Where the pool of a node was read. */
enum class PoolSource {
  /** The label the person chose for the cluster. */
  CHOSEN,

  /** A label of [NodePools.LABELS]. */
  LABEL,

  /** The object that owns its Machine, which Cluster API writes on the node as annotations. */
  OWNER,

  /** The start of its name, shared with another node. */
  NAME,

  /** A `node-role.kubernetes.io/<role>` label other than the control plane's. */
  ROLE,

  /** `node.kubernetes.io/instance-type`. */
  INSTANCE_TYPE,
}

/** The pool of a node: its [name], and the label [key] that gave it when a label did. */
data class NodePool(val name: String, val source: PoolSource, val key: String? = null)

/**
 * What tells the pool of a node: its name, its labels and its annotations. [controlPlane] when it
 * is one, by a label or a taint ([KubeNode.isControlPlane]).
 */
data class PoolSubject(val name: String, val labels: Map<String, String>, val annotations: Map<String, String> = emptyMap(), val controlPlane: Boolean = NodePools.controlPlane(labels))

/**
 * The pool of each node of a cluster. Kubernetes has no label for it: every provider writes its
 * own, so [LABELS] holds the ones the providers document, and a cluster whose nodes carry none
 * is grouped by what its node names share, then by role, then by instance type.
 */
object NodePools {

  const val ROLE_PREFIX = "node-role.kubernetes.io/"
  const val INSTANCE_TYPE = "node.kubernetes.io/instance-type"

  /**
   * The roles that mark a control plane, as a label or as the key of a taint: `control-plane`
   * as kubeadm, kind, k3s and RKE2 write it, `master` as they did before Kubernetes 1.24, and
   * `controlplane` as RKE writes it
   * (https://github.com/rancher/rke/blob/release/v1.8/cluster/hosts.go).
   */
  val CONTROL_PLANE_KEYS = setOf(ROLE_PREFIX + "control-plane", ROLE_PREFIX + "master", ROLE_PREFIX + "controlplane")

  /**
   * The labels a provider or a provisioner puts on a node to name its pool, in the order they
   * are tried: the first a node carries with a value names its pool. Each was read in the
   * provider's documentation or source, on the Node itself. A label only a Machine carries is
   * not here: Cluster API's `cluster.x-k8s.io/deployment-name`, `set-name` and `pool-name`, and
   * with them what is built on it (Rancher's machine pools, Tanzu's node pools), reach a node
   * through [owner]. kind, k3s, RKE2 and RKE write no pool label: their nodes go by name. A provisioner that adds
   * nodes to a managed cluster (Karpenter) goes before the cluster's own label; labels that
   * name the pool go before those that give its id; the bare `nodepool` goes last, as the
   * least specific key.
   */
  val LABELS: List<PoolLabel> =
    listOf(
      // https://karpenter.sh/docs/concepts/scheduling/ (well-known labels)
      PoolLabel("karpenter.sh/nodepool", "Karpenter"),
      // https://github.com/kubernetes-sigs/karpenter/blob/v0.31.0/pkg/apis/v1alpha5/labels.go (ProvisionerNameLabelKey)
      PoolLabel("karpenter.sh/provisioner-name", "Karpenter before v0.32"),
      // https://cloud.google.com/kubernetes-engine/docs/concepts/node-pools
      PoolLabel("cloud.google.com/gke-nodepool", "GKE"),
      // https://github.com/eksctl-io/eksctl/blob/main/pkg/apis/eksctl.io/v1alpha5/types.go (the node selector of a managed node group)
      PoolLabel("eks.amazonaws.com/nodegroup", "EKS managed node groups"),
      // https://github.com/eksctl-io/eksctl/blob/main/pkg/apis/eksctl.io/v1alpha5/defaults.go (setDefaultNodeLabels)
      PoolLabel("alpha.eksctl.io/nodegroup-name", "eksctl"),
      // https://learn.microsoft.com/en-us/azure/aks/use-labels (reserved system labels)
      PoolLabel("kubernetes.azure.com/agentpool", "AKS"),
      // https://learn.microsoft.com/en-us/azure/aks/use-labels (deprecated labels)
      PoolLabel("agentpool", "AKS, deprecated"),
      // https://docs.digitalocean.com/products/kubernetes/details/managed/
      PoolLabel("doks.digitalocean.com/node-pool", "DigitalOcean"),
      // https://github.com/scaleway/docs-content/blob/main/pages/kubernetes/how-to/manage-node-pools.mdx
      PoolLabel("k8s.scaleway.com/pool-name", "Scaleway Kapsule"),
      // https://github.com/kubernetes/kops/blob/master/pkg/apis/kops/instancegroup.go (NodeLabelInstanceGroup)
      PoolLabel("kops.k8s.io/instancegroup", "kOps"),
      // https://github.com/gardener/gardener/blob/master/pkg/apis/core/v1beta1/constants/types_constants.go (LabelWorkerPool)
      PoolLabel("worker.gardener.cloud/pool", "Gardener"),
      // https://github.com/IBM-Cloud/cloud-provider-ibm/blob/master/pkg/vpcctl/vpc_config.go (memberNodeLabelsAllowed)
      PoolLabel("ibm-cloud.kubernetes.io/worker-pool-name", "IBM Cloud"),
      // https://github.com/civo/node-agent/blob/main/pkg/watcher/watcher.go
      PoolLabel("kubernetes.civo.com/civo-node-pool", "Civo", id = true),
      // https://github.com/linode/lke-ai-conformance/blob/main/README.md (the labels of an LKE node; its name, lke<cluster>-<pool>-<hash>, holds the same id)
      PoolLabel("lke.linode.com/pool-id", "Linode LKE", id = true),
      // https://www.alibabacloud.com/help/en/ack/ack-managed-and-ack-dedicated/user-guide/schedule-an-application-pod-to-a-specific-node-pool
      PoolLabel("alibabacloud.com/nodepool-id", "Alibaba ACK", id = true),
      // https://docs.ovhcloud.com/en/guides/public-cloud/containers-orchestration/managed-kubernetes/label-nodeaffinity-node-pools.md
      PoolLabel("nodepool", "OVHcloud"),
    )

  /**
   * Whether the label [key] is carried among [nodes], with a value: by a worker, or by any node
   * of a cluster that has no worker (kind, a single Talos node). A label only the control planes
   * carry (RKE's `node-role.kubernetes.io/controlplane`) would leave every worker without a pool.
   */
  fun carried(nodes: List<PoolSubject>, key: String): Boolean {
    val workers = nodes.filter { !it.controlPlane }
    return workers.ifEmpty { nodes }.any { !it.labels[key].isNullOrEmpty() }
  }

  /** Whether [labels] mark a control plane; a node may also say it by a taint ([CONTROL_PLANE_KEYS]). */
  fun controlPlane(labels: Map<String, String>): Boolean = CONTROL_PLANE_KEYS.any { it in labels }

  /** The roles [labels] give a node, as `kubectl get nodes` lists them, the control plane's left out. */
  fun roles(labels: Map<String, String>): List<String> =
    labels.keys.filter { it.startsWith(ROLE_PREFIX) && it !in CONTROL_PLANE_KEYS }.map { it.removePrefix(ROLE_PREFIX) }.filter { it.isNotEmpty() }.sorted()

  /**
   * The pool of each of [nodes] that has one, by its name. When the label [chosen] for the
   * cluster is [carried], it alone names the pools: a node without it, or with an empty value,
   * is of none. Otherwise, tried in order for each node: the labels of [LABELS], the owner
   * Cluster API names ([owner]), the start of its name when another node shares it
   * ([prefixes]), its role, its instance type. A name comes before a role: a role is often the
   * same on every worker, and a name that follows a pattern is the pool the provisioner drew it
   * from.
   */
  fun of(nodes: List<PoolSubject>, chosen: String? = null): Map<String, NodePool> {
    if (chosen != null && carried(nodes, chosen)) {
      val own = nodes.mapNotNull { n -> n.labels[chosen]?.takeIf(String::isNotEmpty)?.let { n.name to NodePool(it, PoolSource.CHOSEN, chosen) } }.toMap()
      return own
    }
    val byLabel = HashMap<String, NodePool>()
    for (n in nodes) {
      val pool = LABELS.firstNotNullOfOrNull { l -> n.labels[l.key]?.takeIf(String::isNotEmpty)?.let { NodePool(it, PoolSource.LABEL, l.key) } } ?: owner(n.annotations)?.let { NodePool(it, PoolSource.OWNER, OWNER_NAME) }
      if (pool != null) byLabel[n.name] = pool
    }
    val named = prefixes(nodes.filter { it.name !in byLabel }.map { it.name })
    val pools = HashMap<String, NodePool>(byLabel)
    for (n in nodes) {
      if (n.name in pools) continue
      val pool =
        named[n.name]?.let { NodePool(it, PoolSource.NAME) }
          ?: roles(n.labels).firstOrNull()?.let { NodePool(it, PoolSource.ROLE, ROLE_PREFIX + it) }
          ?: n.labels[INSTANCE_TYPE]?.takeIf(String::isNotEmpty)?.let { NodePool(it, PoolSource.INSTANCE_TYPE, INSTANCE_TYPE) }
      if (pool != null) pools[n.name] = pool
    }
    return pools
  }

  /**
   * The pool Cluster API tells of a node. It copies no pool label from a Machine to its Node
   * (https://cluster-api.sigs.k8s.io/reference/api/metadata-propagation), but annotates the
   * Node with the owner of its Machine
   * (https://cluster-api.sigs.k8s.io/reference/api/labels-and-annotations): a MachinePool,
   * whose name is the pool, or a MachineSet, named after its MachineDeployment with one
   * generated part more, which is left out. A control plane's owner names no pool.
   */
  fun owner(annotations: Map<String, String>): String? {
    val name = annotations[OWNER_NAME]?.takeIf(String::isNotEmpty) ?: return null
    return when (annotations[OWNER_KIND]) {
      "MachinePool" -> name
      "MachineSet" -> name.substringBeforeLast('-', name)
      else -> null
    }
  }

  const val OWNER_KIND = "cluster.x-k8s.io/owner-kind"
  const val OWNER_NAME = "cluster.x-k8s.io/owner-name"

  /**
   * The start that each of [names] shares with at least one other, by name; a name that shares
   * none is left out. The start of a name is the name without what makes it unique ([stem]):
   * `gke-prod-batch-1a2b3c4d-x7kq` and `gke-prod-batch-1a2b3c4d-m2pd` share `gke-prod-batch`.
   * A name whose own start no other has is tried once more without its last part, so
   * `db-primary` and `db-replica` share `db`.
   */
  fun prefixes(names: List<String>): Map<String, String> {
    val stems = names.mapNotNull { n -> stem(n)?.let { n to it } }.toMap()
    val counts = stems.values.groupingBy { it }.eachCount()
    val shared = HashMap<String, String>()
    val alone = ArrayList<Pair<String, String>>()
    for ((name, s) in stems) if ((counts[s] ?: 0) >= 2) shared[name] = s else alone += name to s
    val shorter = alone.mapNotNull { (name, s) -> s.substringBeforeLast('-', "").takeIf { it.isNotEmpty() }?.let { name to it } }
    val shorterCounts = shorter.groupingBy { it.second }.eachCount()
    for ((name, s) in shorter) if ((shorterCounts[s] ?: 0) + (counts[s] ?: 0) >= 2) shared[name] = s
    return shared
  }

  /**
   * [name] without what makes it unique: its domain, the parts at its end that are a number, a
   * hash or random letters, and the number that ends its last word (`worker2`). Null when
   * nothing of a name is left, or when the name is an address (`ip-10-0-1-23.ec2.internal`, as
   * EC2 names its instances): it says where the node is, not what it is.
   */
  fun stem(name: String): String? {
    val host = name.lowercase().substringBefore('.')
    if (ADDRESS.matches(host) || host.none { it.isLetter() }) return null
    val parts = host.split('-', '_').filter { it.isNotEmpty() }.toMutableList()
    var dropped = false
    while (parts.size > 1 && unique(parts.last(), last = !dropped)) {
      parts.removeAt(parts.lastIndex)
      dropped = true
    }
    if (unique(parts.last(), last = !dropped)) return null
    // `worker2` is the second worker; `arm64` in `worker-arm64-1` is what the pool is.
    if (!dropped) parts[parts.lastIndex] = parts.last().trimEnd { it.isDigit() }
    return parts.joinToString("-").takeIf { it.count(Char::isLetter) >= 2 }
  }

  /**
   * Whether [part] of a name tells one node from the next: a number, a hash, or the random
   * letters Kubernetes draws. A short number counts only as the [last] part of the name, where
   * it is an index (`worker-3`): before a hash it names the pool (`md-0` of Cluster API).
   */
  private fun unique(part: String, last: Boolean): Boolean {
    if (part.all { it.isDigit() }) return last || part.length >= SERIAL_DIGITS
    val digits = part.count { it.isDigit() }
    if (digits == 0) return part.length >= RANDOM_LENGTH && part.all { it in RANDOM_LETTERS }
    // A word then a long number is a serial (`vmss000003`); a word then a short one is read by the caller.
    val word = part.trimEnd { it.isDigit() }
    if (word.none { it.isDigit() }) return part.length - word.length >= SERIAL_DIGITS
    return part.length >= HASH_LENGTH
  }

  private val ADDRESS = Regex("""ip(-\d{1,3}){4}""")

  /** The letters of the names Kubernetes generates (`rand.String`): no vowel, so no word. */
  private const val RANDOM_LETTERS = "bcdfghjklmnpqrstvwxz"
  private const val RANDOM_LENGTH = 5
  private const val HASH_LENGTH = 4
  private const val SERIAL_DIGITS = 4

  /**
   * [typed] as a label key, trimmed, or null when it is not one: an optional DNS prefix and a
   * slash, then a name of at most 63 letters, digits, `-`, `_` and `.` that starts and ends with
   * a letter or a digit.
   */
  fun labelKey(typed: String): String? = typed.trim().takeIf { LABEL_KEY.matches(it) && it.substringBefore('/', "").length <= PREFIX_LENGTH }

  private val LABEL_KEY = Regex("""([a-z0-9]([-a-z0-9.]*[a-z0-9])?/)?[A-Za-z0-9]([-A-Za-z0-9_.]{0,61}[A-Za-z0-9])?""")
  private const val PREFIX_LENGTH = 253

  /**
   * The label keys of [nodes] that could group them, for the person to pick one: those of
   * [LABELS] first, in their order, then the others by name. A key groups nothing, and is left
   * out, when its value differs on every node (a hostname), when only one node of several
   * carries it, when every node carries it with the same value (the operating system), or when
   * no worker carries it (a label of the control planes alone, see [carried]).
   */
  fun candidates(nodes: List<PoolSubject>): List<String> {
    val values = HashMap<String, MutableList<String>>()
    nodes.forEach { n -> n.labels.forEach { (k, v) -> values.getOrPut(k) { ArrayList() } += v } }
    val grouping = values.filter { (_, vs) -> nodes.size == 1 || (vs.size >= 2 && vs.distinct().size.let { kinds -> kinds < vs.size && !(kinds == 1 && vs.size == nodes.size) }) }.keys.filter { carried(nodes, it) }
    val known = LABELS.map { it.key }.filter { it in grouping }
    return known + (grouping - known.toSet()).sorted()
  }
}
