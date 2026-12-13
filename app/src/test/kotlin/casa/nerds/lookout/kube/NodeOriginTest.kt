package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nodes as each distribution writes them: kubelet version, image, provider ID, labels and annotations. */
class NodeOriginTest {

  private fun node(kubelet: String, osImage: String, providerId: String = "", labels: Map<String, String> = emptyMap(), annotations: Map<String, String> = emptyMap()) =
    KubeNode(NodeMeta("worker-1", labels, annotations), NodeSpec(providerID = providerId), NodeStatus(nodeInfo = NodeSystemInfo(osImage, kubelet)))

  private fun line(n: KubeNode, kubeadm: Boolean? = null) = NodeOrigin.of(n, kubeadm).line.en()

  @Test
  fun k3sByItsKubeletAndAnnotations() {
    val n = node("v1.33.4+k3s1", "Ubuntu 24.04.1 LTS", "k3s://worker-1", mapOf("node.kubernetes.io/instance-type" to "k3s"), mapOf("k3s.io/hostname" to "worker-1", "k3s.io/node-args" to "[]"))
    assertEquals("k3s v1.33.4+k3s1 · Ubuntu 24.04.1", line(n))
    assertEquals("k3s v1.33.4+k3s1", NodeOrigin.of(n).title?.en())
  }

  @Test
  fun k3sOnACloudNamesTheCloud() {
    val n = node("v1.32.6+k3s1", "Debian GNU/Linux 12 (bookworm)", "hcloud://51234567", annotations = mapOf("k3s.io/hostname" to "worker-1"))
    assertEquals("k3s v1.32.6+k3s1 · Debian 12 · Hetzner Cloud", line(n))
  }

  @Test
  fun rke2() {
    val n = node("v1.31.5+rke2r1", "SUSE Linux Enterprise Server 15 SP6", annotations = mapOf("rke2.io/hostname" to "worker-1", "rke2.io/node-args" to "[]"))
    assertEquals("RKE2 v1.31.5+rke2r1 · SUSE Linux Enterprise Server 15 SP6", line(n))
    // A k3s.io key left by a tool on an RKE2 node: the kubelet's suffix decides.
    val mixed = node("v1.31.5+rke2r1", "Ubuntu 24.04.1 LTS", labels = mapOf("k3s.io/hostname" to "worker-1"))
    assertEquals("RKE2 v1.31.5+rke2r1 · Ubuntu 24.04.1", line(mixed))
  }

  @Test
  fun eksOnBottlerocketLeavesOutTheCloudItImplies() {
    val n =
      node(
        "v1.36.0-eks-1a2b3c4",
        "Bottlerocket OS 1.32.0 (aws-k8s-1.36)",
        "aws:///eu-west-3a/i-0123456789abcdef0",
        mapOf("eks.amazonaws.com/nodegroup" to "general", "eks.amazonaws.com/capacityType" to "ON_DEMAND", "node.kubernetes.io/instance-type" to "m6i.large"),
      )
    assertEquals("EKS v1.36.0-eks-1a2b3c4 · Bottlerocket 1.32.0", line(n))
  }

  @Test
  fun eksByItsKubeletAlone() {
    assertEquals("EKS v1.35.2-eks-9f8e7d6 · Amazon Linux 2023.6.20250115", line(node("v1.35.2-eks-9f8e7d6", "Amazon Linux 2023.6.20250115", "aws:///eu-west-3b/i-0fedcba9876543210")))
  }

  @Test
  fun bottlerocketOnAwsIsEks() {
    assertEquals("EKS v1.36.0 · Bottlerocket 1.32.0", line(node("v1.36.0", "Bottlerocket OS 1.32.0 (aws-k8s-1.36)", "aws:///eu-west-3a/i-0123456789abcdef0")))
  }

  @Test
  fun gke() {
    val n = node("v1.34.1-gke.1234000", "Container-Optimized OS from Google", "gce://sample-project/europe-west1-b/gke-lab-default-pool-1a2b3c4d-x7k2", mapOf("cloud.google.com/gke-nodepool" to "default-pool", "cloud.google.com/gke-os-distribution" to "cos"))
    assertEquals("GKE v1.34.1-gke.1234000 · Container-Optimized OS", line(n))
  }

  @Test
  fun aks() {
    val n =
      node(
        "v1.33.2",
        "Ubuntu 22.04.5 LTS",
        "azure:///subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/mc_lab/providers/Microsoft.Compute/virtualMachineScaleSets/aks-system-12345678-vmss/virtualMachines/0",
        mapOf("kubernetes.azure.com/cluster" to "mc_lab", "kubernetes.azure.com/agentpool" to "system"),
      )
    assertEquals("AKS v1.33.2 · Ubuntu 22.04.5", line(n))
  }

  @Test
  fun openshift() {
    val n = node("v1.31.6", "Red Hat Enterprise Linux CoreOS 418.94.202501221327-0", labels = mapOf("node.openshift.io/os_id" to "rhcos"), annotations = mapOf("machineconfiguration.openshift.io/state" to "Done"))
    assertEquals("OpenShift v1.31.6 · RHCOS 418.94.202501221327-0", line(n))
  }

  @Test
  fun digitalOceanManagedOrNot() {
    assertEquals("DOKS v1.33.1 · Debian 12", line(node("v1.33.1", "Debian GNU/Linux 12 (bookworm)", "digitalocean://412345678", mapOf("doks.digitalocean.com/node-pool" to "pool-1"))))
    assertEquals("Distribution unknown · v1.33.1 · Debian 12 · DigitalOcean", line(node("v1.33.1", "Debian GNU/Linux 12 (bookworm)", "digitalocean://412345678")))
  }

  @Test
  fun kindByItsProviderIdOverKubeadmsConfigMap() {
    val n = node("v1.37.0", "Debian GNU/Linux 13 (trixie)", "kind://docker/lab/lab-control-plane", annotations = mapOf("node.alpha.kubernetes.io/ttl" to "0"))
    assertEquals("kind v1.37.0 · Debian 13", line(n, kubeadm = true))
  }

  @Test
  fun kubeadmByItsAnnotationOrItsConfigMap() {
    assertEquals("kubeadm v1.30.4 · Ubuntu 24.04.1", line(node("v1.30.4", "Ubuntu 24.04.1 LTS", annotations = mapOf("kubeadm.alpha.kubernetes.io/cri-socket" to "unix:///run/containerd/containerd.sock"))))
    val bare = node("v1.34.2", "Rocky Linux 9.5 (Blue Onyx)")
    assertEquals("kubeadm v1.34.2 · Rocky Linux 9.5", line(bare, kubeadm = true))
    assertEquals("Distribution unknown · v1.34.2 · Rocky Linux 9.5", line(bare, kubeadm = false))
    assertEquals("Distribution unknown · v1.34.2 · Rocky Linux 9.5", line(bare, kubeadm = null))
  }

  @Test
  fun aDistributionsOwnSignOutranksKubeadmsConfigMap() {
    assertEquals("k3s v1.33.4+k3s1 · Ubuntu 24.04.1", line(node("v1.33.4+k3s1", "Ubuntu 24.04.1 LTS"), kubeadm = true))
  }

  @Test
  fun minikubeAndMicrok8s() {
    assertEquals("minikube v1.34.0 · Ubuntu 22.04.5", line(node("v1.34.0", "Ubuntu 22.04.5 LTS", labels = mapOf("minikube.k8s.io/name" to "minikube"))))
    assertEquals("MicroK8s v1.32.3 · Ubuntu 24.04.2", line(node("v1.32.3", "Ubuntu 24.04.2 LTS", labels = mapOf("microk8s.io/cluster" to "true"))))
  }

  @Test
  fun unknownStillTellsTheVersionAndTheSystem() {
    val n = node("v1.33.4", "Flatcar Container Linux by Kinvolk 4152.2.1 (Oklo)", "openstack:///0a1b2c3d-4e5f-6a7b-8c9d-0e1f2a3b4c5d")
    assertEquals("Distribution unknown · v1.33.4 · Flatcar 4152.2.1 · OpenStack", line(n))
    assertNull(NodeOrigin.of(n).title)
    assertTrue(NodeOrigin.of(n).tellsKubelet)
  }

  @Test
  fun aNodeThatTellsNothing() {
    val n = node("", "")
    assertEquals("Distribution unknown", line(n))
    assertFalse(NodeOrigin.of(n).tellsKubelet)
  }

  @Test
  fun talosKeepsItsVersionAndLeavesTheKubeletToTheDetails() {
    val origin = NodeOrigin.of(node("v1.36.4", "Talos (v1.14.7)", labels = mapOf("node.kubernetes.io/instance-type" to "metal")))
    assertEquals(Distribution.TALOS, origin.distribution)
    assertEquals("Talos v1.14.7", origin.title?.en())
    assertFalse(origin.tellsKubelet)
  }

  @Test
  fun anUnknownSystemStaysAsTheNodeNamesIt() {
    assertEquals("Demo Linux 12", NodeOrigin.os("Demo Linux 12"))
    assertEquals("CBL-Mariner/Linux", NodeOrigin.os("CBL-Mariner/Linux"))
    assertNull(NodeOrigin.os(" "))
  }
}
