package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodePoolsTest {

  private fun node(name: String, vararg labels: Pair<String, String>) = PoolSubject(name, mapOf(*labels))

  private fun names(nodes: List<PoolSubject>, chosen: String? = null) = NodePools.of(nodes, chosen).mapValues { it.value.name }

  /** Two nodes of each provider, named as it names them, carrying the label it writes: both are of the pool the label says. */
  @Test
  fun eachProvidersLabelNamesThePool() {
    val sets =
      mapOf(
        "karpenter.sh/nodepool" to listOf("ip-10-0-41-7.eu-west-3.compute.internal", "ip-10-0-52-19.eu-west-3.compute.internal"),
        "karpenter.sh/provisioner-name" to listOf("ip-10-0-41-8.eu-west-3.compute.internal", "ip-10-0-52-20.eu-west-3.compute.internal"),
        "cloud.google.com/gke-nodepool" to listOf("gke-shop-batch-1a2b3c4d-x7kq", "gke-shop-batch-1a2b3c4d-m2pd"),
        "eks.amazonaws.com/nodegroup" to listOf("ip-192-168-12-4.ec2.internal", "ip-192-168-77-31.ec2.internal"),
        "alpha.eksctl.io/nodegroup-name" to listOf("ip-192-168-12-5.ec2.internal", "ip-192-168-77-32.ec2.internal"),
        "kubernetes.azure.com/agentpool" to listOf("aks-batch-31415926-vmss000000", "aks-batch-31415926-vmss000001"),
        "agentpool" to listOf("aks-batch-27182818-vmss000000", "aks-batch-27182818-vmss000001"),
        "doks.digitalocean.com/node-pool" to listOf("batch-3i745", "batch-3i74p"),
        "k8s.scaleway.com/pool-name" to listOf("scw-shop-batch-0f1e2d3c4b5a69788796a5b4c3d2e1f0", "scw-shop-batch-00112233445566778899aabbccddeeff"),
        "kops.k8s.io/instancegroup" to listOf("i-0a1b2c3d4e5f60718", "i-0f9e8d7c6b5a41302"),
        "worker.gardener.cloud/pool" to listOf("shoot--shop--main-batch-z1-6c7d8-9xk2p", "shoot--shop--main-batch-z1-6c7d8-b4tq7"),
        "ibm-cloud.kubernetes.io/worker-pool-name" to listOf("10.240.0.12", "10.240.64.9"),
        "kubernetes.civo.com/civo-node-pool" to listOf("k3s-shop-1f2e-node-pool-3d4c-abcde", "k3s-shop-1f2e-node-pool-3d4c-fghij"),
        "lke.linode.com/pool-id" to listOf("lke529760-766837-0a634ab30000", "lke529760-766837-1b745bc40000"),
        "alibabacloud.com/nodepool-id" to listOf("cn-hangzhou.10.0.3.11", "cn-hangzhou.10.0.3.12"),
        "nodepool" to listOf("batch-node-23e81b", "batch-node-8e4db2"),
      )
    assertEquals("a set for every label of the table", NodePools.LABELS.map { it.key }.toSet(), sets.keys)
    for ((key, nodes) in sets) {
      val pools = NodePools.of(nodes.map { node(it, key to "batch", "node.kubernetes.io/instance-type" to "std-8", "node-role.kubernetes.io/worker" to "") })
      assertEquals(key, nodes.associateWith { NodePool("batch", PoolSource.LABEL, key) }, pools)
    }
  }

  private val controlPlane = "node-role.kubernetes.io/control-plane"

  /** The groups of "By pool" for [nodes], the control planes first under the name null. */
  private fun byPool(nodes: List<PoolSubject>): List<Pair<String?, List<String>>> {
    val pools = NodePools.of(nodes)
    val (control, others) = nodes.partition { NodePools.controlPlane(it.labels) }
    return listOfNotNull(control.takeIf { it.isNotEmpty() }?.let { null to it.map { n -> n.name } }) + others.groupBy { pools[it.name]?.name }.map { (pool, ns) -> pool to ns.map { it.name } }
  }

  @Test
  fun linodeNamesThePoolByItsIdOnTheLabelAndInTheName() {
    // As LKE labels a node: the id of its pool, which its name holds too.
    fun lke(name: String, pool: String) = node(name, "lke.linode.com/pool-id" to pool, "node.kubernetes.io/instance-type" to "g6-standard-4", "topology.kubernetes.io/region" to "fr-par")
    val nodes = listOf(lke("lke529760-766837-0a634ab30000", "766837"), lke("lke529760-766837-1b745bc40000", "766837"), lke("lke529760-766901-2c856cd50000", "766901"))
    assertEquals(listOf("766837" to listOf("lke529760-766837-0a634ab30000", "lke529760-766837-1b745bc40000"), "766901" to listOf("lke529760-766901-2c856cd50000")), byPool(nodes))
    assertEquals(PoolSource.LABEL, NodePools.of(nodes).values.first().source)
  }

  @Test
  fun kindWorkersAreOneGroupAndItsControlPlanesAnother() {
    // kind names a node <cluster>-<role> and numbers the next ones; kubeadm labels the control planes alone.
    val nodes =
      listOf(
        node("lookout-control-plane", controlPlane to ""),
        node("lookout-control-plane2", controlPlane to ""),
        node("lookout-worker"),
        node("lookout-worker2"),
        node("lookout-worker3"),
      )
    assertEquals(listOf(null to listOf("lookout-control-plane", "lookout-control-plane2"), "lookout-worker" to listOf("lookout-worker", "lookout-worker2", "lookout-worker3")), byPool(nodes))
  }

  @Test
  fun k3sAndRke2GoByRoleAndByName() {
    // A server is labeled control-plane, and etcd when it is a member; an agent carries no role.
    val servers = listOf("control-plane", "etcd").associate { "node-role.kubernetes.io/$it" to "true" }
    val nodes =
      listOf(
        PoolSubject("k3s-server-1", servers),
        PoolSubject("k3s-server-2", servers),
        node("k3s-agent-1"),
        node("k3s-agent-2"),
        node("k3s-agent-gpu-1"),
        node("k3s-agent-gpu-2"),
      )
    assertEquals(listOf(null to listOf("k3s-server-1", "k3s-server-2"), "k3s-agent" to listOf("k3s-agent-1", "k3s-agent-2"), "k3s-agent-gpu" to listOf("k3s-agent-gpu-1", "k3s-agent-gpu-2")), byPool(nodes))
    // Before Kubernetes 1.24 a server was a `master`.
    assertTrue(NodePools.controlPlane(mapOf("node-role.kubernetes.io/master" to "true")))
  }

  @Test
  fun rkeNodesGoByTheRolesRkeWrites() {
    // RKE labels each host with its roles, "true": controlplane, etcd, worker.
    fun rke(name: String, vararg roles: String) = PoolSubject(name, roles.associate { "node-role.kubernetes.io/$it" to "true" })
    val nodes = listOf(rke("alpha", "controlplane", "etcd"), rke("beta", "etcd"), rke("gamma", "worker"), rke("delta", "worker"))
    assertTrue(NodePools.controlPlane(nodes[0].labels))
    // Names of their own share nothing: the role groups them.
    assertEquals(listOf(null to listOf("alpha"), "etcd" to listOf("beta"), "worker" to listOf("gamma", "delta")), byPool(nodes))
  }

  @Test
  fun clusterApiNamesThePoolThroughTheOwnerOfTheMachine() {
    // Cluster API copies no pool label to a Node: it annotates it with the owner of its Machine.
    fun capi(name: String, kind: String, owner: String, vararg labels: Pair<String, String>) =
      PoolSubject(name, mapOf(*labels), mapOf("cluster.x-k8s.io/cluster-name" to "shop", "cluster.x-k8s.io/machine" to name, "cluster.x-k8s.io/owner-kind" to kind, "cluster.x-k8s.io/owner-name" to owner))
    val nodes =
      listOf(
        capi("shop-vs89t-gmbld", "KubeadmControlPlane", "shop-vs89t", controlPlane to ""),
        // A MachineSet is named after its MachineDeployment, with one generated part more.
        capi("shop-md-0-55x6t-8tq9v", "MachineSet", "shop-md-0-55x6t"),
        capi("shop-md-0-55x6t-zk4mw", "MachineSet", "shop-md-0-55x6t"),
        // A rollout makes a new MachineSet of the same MachineDeployment: the same pool.
        capi("shop-md-0-b7c2d-q9wz4", "MachineSet", "shop-md-0-b7c2d"),
        capi("shop-md-1-k4m8p-t4hn2", "MachineSet", "shop-md-1-k4m8p"),
        capi("shop-mp-0-x7kq2", "MachinePool", "shop-mp-0"),
      )
    assertEquals(
      listOf(null to listOf("shop-vs89t-gmbld"), "shop-md-0" to listOf("shop-md-0-55x6t-8tq9v", "shop-md-0-55x6t-zk4mw", "shop-md-0-b7c2d-q9wz4"), "shop-md-1" to listOf("shop-md-1-k4m8p-t4hn2"), "shop-mp-0" to listOf("shop-mp-0-x7kq2")),
      byPool(nodes),
    )
    assertEquals(NodePool("shop-md-0", PoolSource.OWNER, NodePools.OWNER_NAME), NodePools.of(nodes)["shop-md-0-55x6t-8tq9v"])
    // A control plane's owner is no pool, and a label goes before the owner.
    assertNull(NodePools.owner(nodes[0].annotations))
    assertEquals("spot", NodePools.of(listOf(capi("a", "MachineSet", "shop-md-0-55x6t", "karpenter.sh/nodepool" to "spot")))["a"]?.name)
    // Without the annotations (read through an older Cluster API), the names tell the same pools.
    assertEquals(
      mapOf("shop-md-0-55x6t-8tq9v" to "shop-md-0", "shop-md-0-55x6t-zk4mw" to "shop-md-0", "shop-md-1-k4m8p-t4hn2" to "shop-md-1", "shop-md-1-k4m8p-b2c4d" to "shop-md-1"),
      NodePools.prefixes(listOf("shop-md-0-55x6t-8tq9v", "shop-md-0-55x6t-zk4mw", "shop-md-1-k4m8p-t4hn2", "shop-md-1-k4m8p-b2c4d")),
    )
  }

  @Test
  fun whatIsBuiltOnClusterApiIsGroupedTheSameWay() {
    // Tanzu and Rancher's machine pools make Cluster API MachineDeployments named <cluster>-<pool>: the owner tells the pool.
    fun owned(name: String, set: String) = PoolSubject(name, emptyMap(), mapOf("cluster.x-k8s.io/owner-kind" to "MachineSet", "cluster.x-k8s.io/owner-name" to set))
    val tanzu = listOf(owned("tkc-shop-workers-n7k2p-5d8f9c6b7-x7kq2", "tkc-shop-workers-n7k2p-5d8f9c6b7"), owned("tkc-shop-workers-n7k2p-5d8f9c6b7-m2pd4", "tkc-shop-workers-n7k2p-5d8f9c6b7"), owned("tkc-shop-gpu-b4t9z-6c7d8f5b9-q9wz4", "tkc-shop-gpu-b4t9z-6c7d8f5b9"))
    assertEquals(setOf("tkc-shop-workers-n7k2p", "tkc-shop-gpu-b4t9z"), NodePools.of(tanzu).values.map { it.name }.toSet())
    // Read without the annotations, the names group the same nodes under the pool's own name.
    assertEquals(
      mapOf("tkc-shop-workers-n7k2p-5d8f9c6b7-x7kq2" to "tkc-shop-workers", "tkc-shop-workers-n7k2p-5d8f9c6b7-m2pd4" to "tkc-shop-workers", "tkc-shop-gpu-b4t9z-6c7d8f5b9-q9wz4" to "tkc-shop-gpu", "tkc-shop-gpu-b4t9z-6c7d8f5b9-t4hn2" to "tkc-shop-gpu"),
      NodePools.prefixes(listOf("tkc-shop-workers-n7k2p-5d8f9c6b7-x7kq2", "tkc-shop-workers-n7k2p-5d8f9c6b7-m2pd4", "tkc-shop-gpu-b4t9z-6c7d8f5b9-q9wz4", "tkc-shop-gpu-b4t9z-6c7d8f5b9-t4hn2")),
    )
    // A Rancher machine pool: <cluster>-<pool>-<hash>-<id>.
    val rancher = listOf(owned("shop-pool1-7d9f8c6b5-x7kq2", "shop-pool1-7d9f8"), owned("shop-pool1-7d9f8c6b5-m2pd4", "shop-pool1-7d9f8"), owned("shop-pool2-5c6d7f8b9-q9wz4", "shop-pool2-5c6d7"))
    assertEquals(setOf("shop-pool1", "shop-pool2"), NodePools.of(rancher).values.map { it.name }.toSet())
  }

  @Test
  fun aProvisionersLabelGoesBeforeTheClustersOwn() {
    // A node Karpenter added to an EKS cluster may carry both.
    assertEquals(mapOf("a" to "spot"), names(listOf(node("a", "eks.amazonaws.com/nodegroup" to "system", "karpenter.sh/nodepool" to "spot"))))
    // On AKS the current label wins over the one it replaces.
    assertEquals(mapOf("a" to "new"), names(listOf(node("a", "agentpool" to "old", "kubernetes.azure.com/agentpool" to "new"))))
  }

  @Test
  fun theLabelChosenForTheClusterGoesFirst() {
    val nodes = listOf(node("a", "team" to "payments", "cloud.google.com/gke-nodepool" to "default-pool"), node("b", "cloud.google.com/gke-nodepool" to "default-pool"))
    val pools = NodePools.of(nodes, "team")
    assertEquals(NodePool("payments", PoolSource.CHOSEN, "team"), pools["a"])
    // Once a node carries the chosen label, a node without it is of no pool: the label alone groups.
    assertEquals(null, pools["b"])
    // An empty value names nothing; carried by no node, the label leaves the pools to the table.
    assertEquals("default-pool", names(listOf(node("a", "team" to "", "cloud.google.com/gke-nodepool" to "default-pool")), "team")["a"])
  }

  @Test
  fun withoutALabelNodesAreGroupedByWhatTheirNamesShare() {
    fun shared(vararg names: String) = NodePools.prefixes(names.toList())
    // GKE: gke-<cluster>-<pool>-<hash>-<id>.
    assertEquals(
      mapOf("gke-shop-batch-1a2b3c4d-x7kq" to "gke-shop-batch", "gke-shop-batch-1a2b3c4d-m2pd" to "gke-shop-batch", "gke-shop-web-5e6f7a8b-q9wz" to "gke-shop-web", "gke-shop-web-5e6f7a8b-t4hn" to "gke-shop-web"),
      shared("gke-shop-batch-1a2b3c4d-x7kq", "gke-shop-batch-1a2b3c4d-m2pd", "gke-shop-web-5e6f7a8b-q9wz", "gke-shop-web-5e6f7a8b-t4hn"),
    )
    // Talos and kubeadm: a word and an index.
    assertEquals(mapOf("worker-1" to "worker", "worker-3" to "worker", "cp-1" to "cp", "cp-2" to "cp"), shared("worker-1", "worker-3", "cp-1", "cp-2"))
    // kind: the first worker has no number.
    assertEquals(mapOf("lookout-worker" to "lookout-worker", "lookout-worker2" to "lookout-worker", "lookout-worker3" to "lookout-worker"), shared("lookout-worker", "lookout-worker2", "lookout-worker3", "lookout-control-plane"))
    // Generated names: worker-gpu-7f3k2.
    assertEquals(mapOf("worker-gpu-7f3k2" to "worker-gpu", "worker-gpu-9x1aa" to "worker-gpu"), shared("worker-gpu-7f3k2", "worker-gpu-9x1aa", "worker-cpu-b2c4d"))
    // AKS: aks-<pool>-<number>-vmss<serial>.
    assertEquals(mapOf("aks-batch-31415926-vmss000000" to "aks-batch", "aks-batch-31415926-vmss00000a" to "aks-batch"), shared("aks-batch-31415926-vmss000000", "aks-batch-31415926-vmss00000a"))
    // Cluster API: <cluster>-md-0-<suffix>-<hash>-<id>.
    assertEquals(setOf("shop-md-0"), shared("shop-md-0-55x6t-5649968bd7-8tq9v", "shop-md-0-55x6t-5649968bd7-zk4mw").values.toSet())
    // A number inside the name is part of what the pool is.
    assertEquals(mapOf("worker-arm64-1" to "worker-arm64", "worker-arm64-2" to "worker-arm64"), shared("worker-arm64-1", "worker-arm64-2"))
    // A name that shares its start only without its last word.
    assertEquals(mapOf("db-primary" to "db", "db-replica" to "db"), shared("db-primary", "db-replica", "jupiter"))
    // Domains are left out.
    assertEquals(mapOf("node1.lab.example" to "node", "node2.lab.example" to "node"), shared("node1.lab.example", "node2.lab.example"))
  }

  @Test
  fun namesThatSayNothingOfAPoolGroupNothing() {
    // EC2 names its instances by their address: no pool in it, and no group called "ip".
    assertNull(NodePools.stem("ip-10-0-1-23.ec2.internal"))
    assertNull(NodePools.stem("ip-192-168-77-31.eu-west-3.compute.internal"))
    assertNull(NodePools.stem("10.240.0.12"))
    assertNull(NodePools.stem("i-0a1b2c3d4e5f60718"))
    assertEquals(emptyMap<String, String>(), NodePools.prefixes(listOf("ip-10-0-1-23.ec2.internal", "ip-10-0-1-24.ec2.internal", "ip-10-0-2-7.ec2.internal")))
    // A homelab of machines with names of their own.
    assertEquals(emptyMap<String, String>(), NodePools.prefixes(listOf("jupiter", "saturn", "polaris", "wasabi")))
    // One machine alone is no pool.
    assertEquals(emptyMap<String, String>(), NodePools.prefixes(listOf("worker-1", "nas")))
  }

  @Test
  fun aNameComesBeforeARoleAndARoleBeforeAnInstanceType() {
    val nodes =
      listOf(
        node("edge-1", "node-role.kubernetes.io/worker" to "", "node.kubernetes.io/instance-type" to "m5.large"),
        node("edge-2", "node-role.kubernetes.io/worker" to "", "node.kubernetes.io/instance-type" to "m5.large"),
        node("jupiter", "node-role.kubernetes.io/storage" to "", "node.kubernetes.io/instance-type" to "m5.large"),
        node("saturn", "node.kubernetes.io/instance-type" to "c5.xlarge"),
        node("polaris"),
      )
    val pools = NodePools.of(nodes)
    assertEquals(NodePool("edge", PoolSource.NAME), pools["edge-1"])
    assertEquals(NodePool("edge", PoolSource.NAME), pools["edge-2"])
    assertEquals(NodePool("storage", PoolSource.ROLE, "node-role.kubernetes.io/storage"), pools["jupiter"])
    assertEquals(NodePool("c5.xlarge", PoolSource.INSTANCE_TYPE, NodePools.INSTANCE_TYPE), pools["saturn"])
    assertNull(pools["polaris"])
  }

  @Test
  fun eksNodesWithoutALabelFallToTheirInstanceType() {
    val nodes = listOf(node("ip-10-0-1-23.ec2.internal", NodePools.INSTANCE_TYPE to "m5.large"), node("ip-10-0-1-24.ec2.internal", NodePools.INSTANCE_TYPE to "m5.large"), node("ip-10-0-2-7.ec2.internal", NodePools.INSTANCE_TYPE to "g5.xlarge"))
    assertEquals(mapOf("ip-10-0-1-23.ec2.internal" to "m5.large", "ip-10-0-1-24.ec2.internal" to "m5.large", "ip-10-0-2-7.ec2.internal" to "g5.xlarge"), names(nodes))
  }

  @Test
  fun aControlPlaneIsToldByEitherRole() {
    assertTrue(NodePools.controlPlane(mapOf("node-role.kubernetes.io/control-plane" to "")))
    assertTrue(NodePools.controlPlane(mapOf("node-role.kubernetes.io/master" to "true")))
    assertTrue(NodePools.controlPlane(mapOf("node-role.kubernetes.io/controlplane" to "true")))
    assertEquals(false, NodePools.controlPlane(mapOf("node-role.kubernetes.io/worker" to "")))
    // The control plane's roles are not a role to group the others by.
    assertEquals(listOf("infra", "worker"), NodePools.roles(mapOf("node-role.kubernetes.io/worker" to "", "node-role.kubernetes.io/infra" to "", "node-role.kubernetes.io/master" to "")))
  }

  @Test
  fun aTypedLabelKeyIsCheckedAsKubernetesChecksIt() {
    assertEquals("team", NodePools.labelKey(" team "))
    assertEquals("example.com/node-pool", NodePools.labelKey("example.com/node-pool"))
    assertNull(NodePools.labelKey("node pool"))
    assertNull(NodePools.labelKey("a/b/c"))
    assertNull(NodePools.labelKey("-team"))
    assertNull(NodePools.labelKey("x".repeat(64)))
    assertNull(NodePools.labelKey(""))
  }

  @Test
  fun theLabelsOfferedAreThoseThatGroupTheNodes() {
    val nodes =
      listOf(
        node("a", "kubernetes.io/hostname" to "a", "team" to "payments", "cloud.google.com/gke-nodepool" to "p1", "kubernetes.io/os" to "linux"),
        node("b", "kubernetes.io/hostname" to "b", "team" to "payments", "cloud.google.com/gke-nodepool" to "p1", "kubernetes.io/os" to "linux", "only-here" to "x"),
        node("c", "kubernetes.io/hostname" to "c", "team" to "search", "cloud.google.com/gke-nodepool" to "p2", "kubernetes.io/os" to "linux"),
      )
    // The known label first; a hostname, a label of one node and one that is the same on every node group nothing.
    assertEquals(listOf("cloud.google.com/gke-nodepool", "team"), NodePools.candidates(nodes))
  }

  @Test
  fun aLabelOnlyTheControlPlanesCarryIsNotOffered() {
    val role = "node-role.kubernetes.io/controlplane"
    val nodes =
      listOf(
        PoolSubject("cp-1", mapOf(role to "true", "team" to "infra"), controlPlane = true),
        PoolSubject("cp-2", mapOf(role to "true", "team" to "infra"), controlPlane = true),
        PoolSubject("w-1", mapOf("team" to "payments")),
        PoolSubject("w-2", mapOf("team" to "payments")),
        PoolSubject("w-3", mapOf("team" to "search")),
      )
    // Picking the control planes' own label would group nothing: Machines only follows a label a worker carries.
    assertEquals(listOf("team"), NodePools.candidates(nodes))
  }
}
