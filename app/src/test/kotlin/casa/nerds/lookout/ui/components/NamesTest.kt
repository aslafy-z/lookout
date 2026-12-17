package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {

  private val z = "​"

  @Test
  fun aLineMayEndAfterEachSeparatorOfAName() {
    assertEquals("storage.${z}rbd.${z}csi.${z}example.${z}com-${z}ctrlplugin", breakable("storage.rbd.csi.example.com-ctrlplugin"))
    assertEquals("dns-${z}edge-${z}k8s-${z}gateway", breakable("dns-edge-k8s-gateway"))
    assertEquals("kube_${z}state:${z}metrics/${z}v2", breakable("kube_state:metrics/v2"))
  }

  @Test
  fun aNameWithoutSeparatorStaysAsItIs() {
    assertEquals("polaris", breakable("polaris"))
    assertEquals("", breakable(""))
  }

  @Test
  fun theNameItselfIsUnchangedOnceTheBreaksAreTakenOut() {
    val name = "vmselect-vm-stack-victoria-metrics-k8s-stack-1"
    assertEquals(name, breakable(name).replace(z, ""))
  }

  @Test
  fun aKindMayBreakBetweenItsWords() {
    assertEquals("Persistent${z}Volume${z}Claim", breakableKind("PersistentVolumeClaim"))
    assertEquals("Pod", breakableKind("Pod"))
    // An initialism stays whole: only a lower-case letter then a capital starts a word.
    assertEquals("CSIDriver", breakableKind("CSIDriver"))
  }
}
