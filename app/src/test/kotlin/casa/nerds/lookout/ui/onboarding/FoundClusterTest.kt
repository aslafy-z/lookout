package casa.nerds.lookout.ui.onboarding

import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundClusterTest {
  private fun found(text: String, vararg stored: StoredCluster) = FoundCluster.of(ConfigPreview.of(text.trimIndent()) as ConfigPreview.Kube, stored.toList())

  /** A context for each namespace of one person, as many teams get their file, and one of another person. */
  private val team =
    """
    current-context: billing
    clusters: [{name: prod, cluster: {server: "https://192.0.2.10:6443"}}]
    users: [{name: ana, user: {token: a}}, {name: bob, user: {token: b}}]
    contexts:
    - {name: shop, context: {cluster: prod, user: ana, namespace: shop}}
    - {name: billing, context: {cluster: prod, user: ana, namespace: billing}}
    - {name: audit, context: {cluster: prod, user: bob, namespace: shop}}
    """

  private fun onDevice(context: String) = StoredCluster("f", context, "https://192.0.2.10:6443", problem = null)

  @Test
  fun tellsWhatOpensAndWhatSignsIn() {
    val clusters =
      found(
        """
        clusters: [{name: c, cluster: {server: "https://192.0.2.10:6443"}}]
        users:
        - {name: me, user: {token: t}}
        - {name: sso, user: {exec: {command: kubelogin, args: [get-token, --oidc-issuer-url=https://sso.example.com, --oidc-client-id=k]}}}
        - {name: script, user: {exec: {command: /opt/corp/get-creds}}}
        contexts:
        - {name: admin@homelab, context: {cluster: c, user: me}}
        - {name: staging, context: {cluster: c, user: sso}}
        - {name: old, context: {cluster: c, user: script}}
        - {name: gone, context: {cluster: nowhere, user: me}}
        """
      )
    assertEquals(listOf("homelab", "staging", "old", "gone"), clusters.map { it.name })
    // What cannot open is never ticked, so it is not stored.
    assertEquals(listOf(true, true, false, false), clusters.map { it.ticked })
    assertTrue(clusters[1].auth is Auth.Oidc)
    assertEquals("get-creds", clusters[2].execProgram)
    assertNull(clusters[3].execProgram)
  }

  @Test
  fun theContextsOfOnePersonInOneClusterAreOneRow() {
    val rows = found(team)
    assertEquals(listOf("prod", "audit"), rows.map { it.name })
    assertEquals("the one in use", "billing", rows[0].line.name)
    assertEquals(listOf("shop", "billing"), rows[0].namespaces)
    assertEquals("a context alone names nothing more", emptyList<String>(), rows[1].namespaces)
    assertEquals("2 namespaces · shop, billing", namespacesLine(rows[0].namespaces, more = false).en())
    assertEquals("1 more namespace · shop", namespacesLine(listOf("shop"), more = true).en())
  }

  @Test
  fun aRowOfSeveralContextsIsToldApartOnDemand() {
    val rows = found(team)
    val apart = FoundCluster.split(rows, rows[0])
    assertEquals(listOf("shop", "billing", "audit"), apart.map { it.name })
    assertEquals(listOf(emptyList<String>(), emptyList(), emptyList()), apart.map { it.namespaces })
  }

  @Test
  fun aContextWithoutNamespaceIsTheOneItsClusterGoesBy() {
    val row =
      found(
          """
          current-context: homelab-media
          clusters: [{name: kubernetes, cluster: {server: "https://192.0.2.10:6443"}}]
          users: [{name: me, user: {token: t}}]
          contexts:
          - {name: homelab-media, context: {cluster: kubernetes, user: me, namespace: media}}
          - {name: homelab, context: {cluster: kubernetes, user: me}}
          """
        )
        .single()
    assertEquals("homelab", row.line.name)
    assertEquals("homelab", row.name)
    assertEquals(listOf("media"), row.namespaces)
  }

  @Test
  fun aClusterAlreadyOnTheDeviceKeepsItsContext() {
    assertEquals(listOf("shop", "audit"), found(team, onDevice("shop")).map { it.line.name })
    // Kept apart before: each takes its new credentials.
    assertEquals(listOf("shop", "billing", "audit"), found(team, onDevice("shop"), onDevice("billing")).map { it.line.name })
  }

  @Test
  fun noTwoRowsHaveOneName() {
    val rows =
      found(
        """
        clusters: [{name: prod, cluster: {server: "https://192.0.2.10:6443"}}]
        users: [{name: ana, user: {token: a}}, {name: bob, user: {token: b}}]
        contexts:
        - {name: ana@prod, context: {cluster: prod, user: ana}}
        - {name: bob@prod, context: {cluster: prod, user: bob}}
        """
      )
    assertEquals(listOf("ana@prod", "bob@prod"), rows.map { it.name })
  }

  @Test
  fun tellsAnAddressThatIsTheDeviceItself() {
    val (k3s, tunneled) =
      found(
        """
        clusters:
        - {name: k3s, cluster: {server: "https://127.0.0.1:6443"}}
        - {name: tunneled, cluster: {server: "https://127.0.0.1:6443", proxy-url: "socks5://bastion.example.com:1080"}}
        users: [{name: me, user: {token: t}}]
        contexts:
        - {name: k3s, context: {cluster: k3s, user: me}}
        - {name: tunneled, context: {cluster: tunneled, user: me}}
        """
      )
    assertEquals("127.0.0.1", k3s.here)
    assertNull(k3s.given)
    k3s.address = "https://192.168.1.20:6443"
    assertNull(k3s.here)
    assertEquals("https://192.168.1.20:6443", k3s.given)
    // Through a proxy, that address is the proxy's own machine.
    assertNull(tunneled.here)
  }

  @Test
  fun namesACloudClusterByItsOwnName() {
    assertEquals("shop", proposedName("arn:aws:eks:eu-west-3:111122223333:cluster/shop"))
    assertEquals("shop", proposedName("gke_my-project_europe-west1-b_shop"))
    assertEquals("kind-lookout", proposedName("kind-lookout"))
    assertEquals("a@b@c", proposedName("a@b@c"))
  }
}
