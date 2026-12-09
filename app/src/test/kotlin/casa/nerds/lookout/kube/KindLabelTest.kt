package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KindLabelTest {

  @Test
  fun aKindWithAShortNameShowsIt() {
    assertEquals("deploy", KindLabel.of("Deployment"))
    assertEquals("pvc", KindLabel.of("PersistentVolumeClaim"))
    assertEquals("hpa", KindLabel.of("HorizontalPodAutoscaler"))
    assertEquals("bsl", KindLabel.of("BackupStorageLocation"))
  }

  @Test
  fun aKindThatFitsALineShowsInLowercase() {
    assertEquals("pod", KindLabel.of("Pod"))
    assertEquals("restore", KindLabel.of("Restore"))
    assertEquals("nodepool", KindLabel.of("NodePool"))
    assertEquals("tlsroute", KindLabel.of("TLSRoute"))
  }

  @Test
  fun threeWordsOrMoreShowTheirInitials() {
    assertEquals("vpa", KindLabel.of("VerticalPodAutoscaler"))
    assertEquals("crd", KindLabel.of("CustomResourceDefinition"))
    assertEquals("ccnp", KindLabel.of("CiliumClusterwideNetworkPolicy"))
    assertEquals("enc", KindLabel.of("EC2NodeClass"))
  }

  @Test
  fun twoWordsTakeALineEach() {
    assertEquals("cluster\nissuer", KindLabel.of("ClusterIssuer"))
    assertEquals("grpc\nroute", KindLabel.of("GRPCRoute"))
    assertEquals("csi\ndriver", KindLabel.of("CSIDriver"))
  }

  @Test
  fun aWordTooLongForALineIsCutAfterAConsonant() {
    assertEquals("applic.", KindLabel.of("Application"))
    assertEquals("certif.", KindLabel.of("Certificate"))
    assertEquals("prom.", KindLabel.of("Prometheus"))
    assertEquals("cluster\nrepos.", KindLabel.of("ClusterRepository"))
    assertEquals("applic.\nset", KindLabel.of("ApplicationSet"))
  }

  @Test
  fun everyLabelFitsTheColumn() {
    val kinds = listOf("Pod", "Application", "ClusterRepository", "VerticalPodAutoscaler", "RepositoryReplication", "ProvisioningRequest", "Kustomization", "CiliumClusterwideNetworkPolicy", "SnapshotSchedule", "DownloadRequest")
    for (kind in kinds) {
      val lines = KindLabel.of(kind).lines()
      assertTrue(kind, lines.size <= KindLabel.LINES && lines.all { it.length <= KindLabel.LETTERS })
    }
  }
}
