package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** How a node was installed, as far as its Node tells: by whom, the version it runs, its system and its cloud. */
data class NodeOrigin(
  /** Null when nothing tells. */
  val distribution: Distribution?,
  /** The Talos version for Talos, else the kubelet's; null when the Node names none. */
  val version: String?,
  /** The system the Node names, cut to its name and version; null when it names none. */
  val os: String?,
  /** The cloud its provider ID names, when the distribution does not already say it. */
  val cloud: Cloud?,
) {
  /** The distribution and its version, as the Machines row and the machine page both open with: null when unknown. */
  val title: Txt?
    get() = distribution?.let { d -> version?.let { txt(R.string.node_distribution, txt(d.label), it) } ?: txt(d.label) }

  /** The line under a machine's headline: the distribution and version, the system, the cloud. */
  val line: Txt
    get() =
      joined(
        SEPARATOR,
        title ?: txt(R.string.node_distribution_unknown),
        version?.takeIf { distribution == null }?.let(::raw),
        os?.let(::raw),
        cloud?.let { txt(it.label) },
      )!!

  /** Where a line tells the kubelet's version, a list of details leaves it out. */
  val tellsKubelet: Boolean
    get() = distribution != Distribution.TALOS && version != null

  companion object {
    private const val SEPARATOR = " · "

    /**
     * What [node] tells of its install. [kubeadm] is whether the cluster holds kubeadm's
     * `kubeadm-config` ConfigMap, null while unknown: the one sign a kubeadm node keeps since
     * kubeadm stopped annotating its nodes.
     */
    fun of(node: KubeNode, kubeadm: Boolean? = null): NodeOrigin =
      of(node.status.nodeInfo.kubeletVersion, node.status.nodeInfo.osImage, node.spec.providerID, node.metadata.labels, node.metadata.annotations, kubeadm)

    fun of(kubelet: String, osImage: String, providerId: String, labels: Map<String, String>, annotations: Map<String, String>, kubeadm: Boolean? = null): NodeOrigin {
      val cloud = Cloud.of(providerId)
      val distribution = distribution(kubelet, osImage, providerId, labels.keys + annotations.keys, cloud, kubeadm)
      val version = if (distribution == Distribution.TALOS) osImage.substringAfter('(', "").substringBefore(')').ifEmpty { null } else kubelet.ifEmpty { null }
      return NodeOrigin(distribution, version, os(osImage).takeUnless { distribution == Distribution.TALOS }, cloud?.takeIf { distribution?.cloud != it })
    }

    private fun distribution(kubelet: String, osImage: String, providerId: String, keys: Set<String>, cloud: Cloud?, kubeadm: Boolean?): Distribution? {
      fun has(prefix: String) = keys.any { it.startsWith(prefix) }
      return when {
        osImage.startsWith("Talos") -> Distribution.TALOS
        // The kubelet's own version suffix first: a label another tool left (a k3s.io key on an RKE2 node) cannot outrank it.
        "+k3s" in kubelet -> Distribution.K3S
        "+rke2" in kubelet -> Distribution.RKE2
        "-eks-" in kubelet -> Distribution.EKS
        "-gke." in kubelet -> Distribution.GKE
        has("rke2.io/") -> Distribution.RKE2
        has("k3s.io/") -> Distribution.K3S
        has("eks.amazonaws.com/") -> Distribution.EKS
        has("cloud.google.com/gke-") -> Distribution.GKE
        has("kubernetes.azure.com/") -> Distribution.AKS
        has("node.openshift.io/") || has("machineconfiguration.openshift.io/") || osImage.startsWith(RHCOS) -> Distribution.OPENSHIFT
        has("doks.digitalocean.com/") -> Distribution.DOKS
        has("lke.linode.com/") -> Distribution.LKE
        has("k8s.scaleway.com/") -> Distribution.KAPSULE
        has("minikube.k8s.io/") -> Distribution.MINIKUBE
        has("microk8s.io/") -> Distribution.MICROK8S
        providerId.startsWith("kind://") -> Distribution.KIND
        osImage.startsWith("Bottlerocket") && cloud == Cloud.AWS -> Distribution.EKS
        osImage.startsWith("Container-Optimized OS") && cloud == Cloud.GOOGLE -> Distribution.GKE
        KUBEADM_SOCKET in keys || kubeadm == true -> Distribution.KUBEADM
        else -> null
      }
    }

    /** The system's name and version, without what a release adds to it (LTS, a code name in parentheses). */
    fun os(osImage: String): String? {
      val image = osImage.trim().ifEmpty { return null }
      var name = image.replace(CODE_NAME, "").removeSuffix(" LTS").trim()
      name =
        when {
          name.startsWith(RHCOS) -> "RHCOS" + name.removePrefix(RHCOS)
          name.startsWith("Debian GNU/Linux") -> "Debian" + name.removePrefix("Debian GNU/Linux")
          name.startsWith("Flatcar Container Linux by Kinvolk") -> "Flatcar" + name.removePrefix("Flatcar Container Linux by Kinvolk")
          name.startsWith("Flatcar Container Linux") -> "Flatcar" + name.removePrefix("Flatcar Container Linux")
          name.startsWith("Bottlerocket OS") -> "Bottlerocket" + name.removePrefix("Bottlerocket OS")
          name.startsWith("Container-Optimized OS from Google") -> "Container-Optimized OS"
          else -> name
        }
      return name.ifEmpty { image }
    }

    private const val RHCOS = "Red Hat Enterprise Linux CoreOS"
    private const val KUBEADM_SOCKET = "kubeadm.alpha.kubernetes.io/cri-socket"

    /** A trailing code name: "(bookworm)", "(aws-k8s-1.36)". */
    private val CODE_NAME = Regex("""\s*\([^)]*\)\s*$""")
  }
}

/** Who installed Kubernetes on a node; [cloud] is the cloud a managed one runs in. */
enum class Distribution(@param:StringRes val label: Int, val cloud: Cloud? = null) {
  TALOS(R.string.machine_talos_unknown),
  K3S(R.string.distribution_k3s),
  RKE2(R.string.distribution_rke2),
  EKS(R.string.distribution_eks, Cloud.AWS),
  GKE(R.string.distribution_gke, Cloud.GOOGLE),
  AKS(R.string.distribution_aks, Cloud.AZURE),
  OPENSHIFT(R.string.distribution_openshift),
  DOKS(R.string.distribution_doks, Cloud.DIGITALOCEAN),
  LKE(R.string.distribution_lke, Cloud.LINODE),
  KAPSULE(R.string.distribution_kapsule, Cloud.SCALEWAY),
  MINIKUBE(R.string.distribution_minikube),
  MICROK8S(R.string.distribution_microk8s),
  KIND(R.string.distribution_kind),
  KUBEADM(R.string.distribution_kubeadm),
}

/** The cloud a node's provider ID names. */
enum class Cloud(@param:StringRes val label: Int, private val scheme: String) {
  AWS(R.string.cloud_name_aws, "aws"),
  GOOGLE(R.string.cloud_name_google, "gce"),
  AZURE(R.string.cloud_name_azure, "azure"),
  DIGITALOCEAN(R.string.cloud_name_digitalocean, "digitalocean"),
  HETZNER(R.string.cloud_name_hetzner, "hcloud"),
  LINODE(R.string.cloud_name_linode, "linode"),
  ORACLE(R.string.cloud_name_oracle, "oci"),
  SCALEWAY(R.string.cloud_name_scaleway, "scaleway"),
  OPENSTACK(R.string.cloud_name_openstack, "openstack"),
  VSPHERE(R.string.cloud_name_vsphere, "vsphere");

  companion object {
    fun of(providerId: String): Cloud? = providerId.substringBefore("://", "").let { s -> entries.firstOrNull { it.scheme == s } }
  }
}

/**
 * Whether the cluster holds kubeadm's `kubeadm-config` ConfigMap, asked for its metadata only:
 * null when the API server answers anything but the ConfigMap or its absence (credentials that
 * may not read it), so a missing sign never fails the pages that ask.
 */
suspend fun KubeClient.kubeadmConfigured(): Boolean? =
  try {
    raw("/api/v1/namespaces/kube-system/configmaps/kubeadm-config", "application/json;as=PartialObjectMetadata;g=meta.k8s.io;v=v1,application/json")
    true
  } catch (e: KubeApiException) {
    if (e.code == 404) false else null
  }
