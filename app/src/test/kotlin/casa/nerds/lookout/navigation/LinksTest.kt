package casa.nerds.lookout.navigation

import casa.nerds.lookout.store.StoredCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
  private val lab = StoredCluster("f1", "lab", "https://10.0.0.1:6443", null)
  private val prod = StoredCluster("f2", "admin@prod", "https://prod.example.com:6443/", null)
  private val stored = listOf(lab, prod)

  private fun target(link: String) = Links.parse(link)?.target

  @Test
  fun pagesWithoutNames() {
    assertEquals(DeepLink(LinkTarget.Now), Links.parse("lookout://now"))
    assertEquals(DeepLink(LinkTarget.Alerts), Links.parse("lookout://alerts"))
    assertEquals(LinkTarget.Now, target("lookout://now/"))
    assertEquals(LinkTarget.Alerts, target("  LOOKOUT://Alerts\n"))
    assertEquals(LinkTarget.Machines, target("lookout://machines"))
    assertEquals(LinkTarget.Events, target("lookout://events"))
  }

  @Test
  fun aSearchOnWhatItsFieldTakes() {
    assertEquals(LinkTarget.Search(), target("lookout://search"))
    assertEquals(LinkTarget.Search(), target("lookout://search?q="))
    assertEquals(DeepLink(LinkTarget.Search("ns:media is:failing"), "lab"), Links.parse("lookout://search?q=ns:media%20is:failing&cluster=lab"))
    assertEquals("a template writes a space as a plus", LinkTarget.Search("kind:pod image:web:1.2+b"), target("lookout://search?q=kind%3Apod+image%3Aweb%3A1.2%2Bb"))
    assertNull("a line break", target("lookout://search?q=a%0Ab"))
    assertNull("a bare & would cut the words", target("lookout://search?q=app=web&tier=db"))
    assertEquals(LinkTarget.Search("app=web&tier=db"), target("lookout://search?q=app=web%26tier=db"))
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(SearchKey("is:failing "))), Links.route(LinkTarget.Search("is:failing")))
    assertEquals(LinkRoute(TopLevel.SEARCH, emptyList(), typing = true), Links.route(LinkTarget.Search()))
  }

  @Test
  fun theIconOffersEachTabButTheOneItOpens() {
    assertEquals(TopLevel.entries.toSet() - TopLevel.NOW, IconShortcut.entries.map { Links.route(it.target).tab }.toSet())
    assertTrue(IconShortcut.entries.all { Links.parse(Links.text(it.target))?.target == it.target && Links.route(it.target).stack.isEmpty() })
  }

  @Test
  fun alertByFingerprint() {
    assertEquals(LinkTarget.Alert("3c8f1e0a9b7d2c45"), target("lookout://alert/3c8f1e0a9b7d2c45"))
  }

  @Test
  fun namespacedAndClusterScopedObjects() {
    assertEquals(LinkTarget.Object("Deployment", "media", "jellyfin"), target("lookout://object/Deployment/media/jellyfin"))
    assertEquals(LinkTarget.Object("Node", null, "worker-1"), target("lookout://object/Node/worker-1"))
  }

  @Test
  fun builtInKindsAreTakenInAnyCaseAndInThePlural() {
    assertEquals(LinkTarget.Object("Pod", "media", "jellyfin-0"), target("lookout://object/pod/media/jellyfin-0"))
    assertEquals(LinkTarget.Object("StatefulSet", "media", "jellyfin"), target("lookout://object/statefulsets/media/jellyfin"))
    assertEquals(LinkTarget.Object("Deployment", "media", "jellyfin"), target("lookout://object/deployment.apps/media/jellyfin"))
  }

  @Test
  fun otherKindsKeepTheirSpellingAndTheirGroup() {
    assertEquals(LinkTarget.Object("Certificate", "media", "tls", "cert-manager.io"), target("lookout://object/Certificate.cert-manager.io/media/tls"))
    assertEquals(LinkTarget.Object("Certificate", "media", "tls"), target("lookout://object/Certificate/media/tls"))
    // A kind named like a built-in one, of another group, is not the built-in one.
    assertEquals(LinkTarget.Object("Ingress", "media", "web", "example.com"), target("lookout://object/Ingress.example.com/media/web"))
  }

  @Test
  fun logsAndMachines() {
    assertEquals(LinkTarget.Logs("media", "jellyfin-0"), target("lookout://logs/media/jellyfin-0"))
    assertEquals(LinkTarget.Machine("talos-cp-1"), target("lookout://machine/talos-cp-1"))
  }

  @Test
  fun everyObjectOfAKind() {
    assertEquals(LinkTarget.Kind("Certificate", "cert-manager.io"), target("lookout://kind/Certificate.cert-manager.io"))
    // A built-in kind is Search's to list.
    assertNull(target("lookout://kind/deployments"))
    assertEquals(LinkTarget.Kind("Ingress", "example.com"), target("lookout://kind/Ingress.example.com"))
    assertNull(target("lookout://kind/Certificate.cert-manager.io/media"))
    assertEquals("lookout://kind/Certificate.cert-manager.io?cluster=lab", Links.text(LinkTarget.Kind("Certificate", "cert-manager.io"), "lab"))
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(KindKey("Certificate", "cert-manager.io"))), Links.route(LinkTarget.Kind("Certificate", "cert-manager.io")))
  }

  @Test
  fun theSchemaOfAKind() {
    assertEquals(LinkTarget.Explain("Deployment"), target("lookout://explain/deployments"))
    assertEquals(LinkTarget.Explain("Deployment", null, "v1"), target("lookout://explain/Deployment.apps/v1"))
    assertEquals(LinkTarget.Explain("Certificate", "cert-manager.io", "v1", "spec.secretTemplate.labels"), target("lookout://explain/Certificate.cert-manager.io/v1?field=spec.secretTemplate.labels"))
    assertNull(target("lookout://explain"))
    assertNull(target("lookout://explain/Pod/v1/extra"))
    val deep = LinkTarget.Explain("Deployment", null, "v1", "spec.template.spec.containers[].image")
    val text = Links.text(deep, "lab")
    assertEquals("lookout://explain/Deployment/v1?field=spec.template.spec.containers%5B%5D.image&cluster=lab", text)
    assertEquals(DeepLink(deep, "lab"), Links.parse(text))
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(ExplainKey("Widget", "example.com", null, null))), Links.route(LinkTarget.Explain("Widget", "example.com")))
  }

  @Test
  fun theClusterIsAQueryOfAnyLink() {
    assertEquals(DeepLink(LinkTarget.Now, "lab"), Links.parse("lookout://now?cluster=lab"))
    assertEquals(DeepLink(LinkTarget.Alert("ab"), "admin@prod"), Links.parse("lookout://alert/ab?cluster=admin%40prod"))
    assertEquals(DeepLink(LinkTarget.Object("Certificate", "media", "tls", "cert-manager.io"), "https://10.0.0.1:6443"), Links.parse("lookout://object/Certificate.cert-manager.io/media/tls?cluster=https://10.0.0.1:6443"))
    assertEquals(DeepLink(LinkTarget.Now), Links.parse("lookout://now?cluster="))
    // Parameters Lookout does not know are left aside, and the first of a name counts.
    assertEquals(DeepLink(LinkTarget.Now, "lab"), Links.parse("lookout://now?utm=x&cluster=lab&cluster=prod"))
  }

  @Test
  fun escapedNamesAreDecoded() {
    assertEquals(LinkTarget.Alert("a b"), target("lookout://alert/a%20b"))
    assertEquals(LinkTarget.Machine("nœud"), target("lookout://machine/n%C5%93ud"))
  }

  @Test
  fun whatIsNotALinkIsRefused() {
    val refused =
      listOf(
        "",
        "lookout",
        "lookout:now",
        "lookout:///now",
        "https://lookout.example.com/alerts",
        "casa.nerds.lookout:/oidc",
        "lookout://shell/media/jellyfin-0",
        "lookout://restart/Deployment/media/jellyfin",
        "lookout://now/extra",
        "lookout://search/web",
        "lookout://machines/worker-1",
        "lookout://events/media",
        "lookout://alert",
        "lookout://alert/a/b",
        "lookout://object/Pod",
        "lookout://object/Pod//jellyfin-0",
        "lookout://object/Pod/a/b/c",
        "lookout://logs/jellyfin-0",
        "lookout://machine",
        "lookout://alert/a%2Fb",
        "lookout://alert/a%0Ab",
        "lookout://alert/%zz",
        "lookout://object/Service/tools/web%3A80%252Fproxy%252Fadmin",
        "lookout://object/Service/tools/web%3Fwatch",
        "lookout://object/Service/tools/web%23a",
        "lookout://object/Service/tools/a%5Cb",
        "lookout://object/Pod/tools/%2E%2E",
        "lookout://object/Pod/%2E/web",
        "lookout://logs/tools/%2E%2E",
        "lookout://machine/%2E%2E",
        "lookout://alert/a b",
        "lookout://alert:80/ab",
        "lookout://alert/" + "a".repeat(3000),
      )
    for (link in refused) assertNull(link, Links.parse(link))
  }

  @Test
  fun aLinkWrittenIsReadBack() {
    val links =
      listOf(
        DeepLink(LinkTarget.Now),
        DeepLink(LinkTarget.Alerts, "lab"),
        DeepLink(LinkTarget.Machines),
        DeepLink(LinkTarget.Events, "lab"),
        DeepLink(LinkTarget.Search()),
        DeepLink(LinkTarget.Search("ns:media app=web+b & more"), "lab"),
        DeepLink(LinkTarget.Alert("3c8f1e0a9b7d2c45"), "admin@prod"),
        DeepLink(LinkTarget.Alert("3c8f", "Disk full & hot", LinkTarget.Object("Certificate", "media", "tls", "cert-manager.io")), "lab"),
        DeepLink(LinkTarget.Alert("3c8f", "KubeNodeNotReady", LinkTarget.Object("Node", null, "worker-1"))),
        DeepLink(LinkTarget.Object("Pod", "media", "jellyfin-0"), "kind lab & co"),
        DeepLink(LinkTarget.Object("Node", null, "worker-1")),
        DeepLink(LinkTarget.Object("Certificate", "media", "tls", "cert-manager.io"), "lab"),
        DeepLink(LinkTarget.Logs("media", "jellyfin-0"), "lab"),
        DeepLink(LinkTarget.Machine("talos-cp-1"), "lab"),
      )
    for (link in links) assertEquals(link, Links.parse(Links.text(link.target, link.cluster)))
  }

  @Test
  fun aLinkToAnAlertSaysWhatItWasAbout() {
    val link = Links.parse("lookout://alert/3c8f?cluster=lab&name=KubePodCrashLooping&object=pod/media/jellyfin-0")!!
    val target = LinkTarget.Alert("3c8f", "KubePodCrashLooping", LinkTarget.Object("Pod", "media", "jellyfin-0"))
    assertEquals(DeepLink(target, "lab"), link)
    assertEquals(listOf(AlertLinkKey("3c8f", "KubePodCrashLooping", ObjectKey("Pod", "media", "jellyfin-0"))), Links.route(link.target).stack)
    assertEquals("the alert has no pod: the link still opens", LinkTarget.Alert("3c8f", "Watchdog"), target("lookout://alert/3c8f?name=Watchdog&object=pod//"))
    assertEquals(LinkTarget.Alert("3c8f"), target("lookout://alert/3c8f?name=&object=media"))
    assertEquals("only an alert is told by name", LinkTarget.Alerts, target("lookout://alerts?name=x&object=pod/a/b"))
  }

  @Test
  fun anAlertOpensWhateverItsNameHolds() {
    val about = LinkTarget.Object("Pod", "media", "jellyfin-0")
    assertEquals("as a template writes it", DeepLink(LinkTarget.Alert("3c8f", "Disk > 90", about), "lab"), Links.parse("lookout://alert/3c8f?cluster=lab&name=Disk > 90&object=pod/media/jellyfin-0"))
    assertEquals("as urlquery encodes it", LinkTarget.Alert("3c8f", "Disk full + hot"), target("lookout://alert/3c8f?name=Disk+full+%2B+hot"))
    assertEquals("a name that does not read", DeepLink(LinkTarget.Alert("3c8f", null, about), "lab"), Links.parse("lookout://alert/3c8f?cluster=lab&name=Disk > 90%&object=pod/media/jellyfin-0"))
    assertEquals(DeepLink(LinkTarget.Alert("3c8f", "Disk full"), "my lab"), Links.parse("lookout://alert/3c8f?name=Disk full&object=%zz&cluster=my lab"))
    assertNull("not in the cluster in use when another may be meant", Links.parse("lookout://alert/3c8f?cluster=lab%"))
  }

  @Test
  fun linksReadAsTheDocsShowThem() {
    assertEquals("lookout://alert/3c8f1e0a9b7d2c45?cluster=lab", Links.text(LinkTarget.Alert("3c8f1e0a9b7d2c45"), "lab"))
    assertEquals("lookout://object/Certificate.cert-manager.io/media/tls?cluster=admin@prod", Links.text(ObjectKey("Certificate", "media", "tls", "cert-manager.io"), "admin@prod"))
    assertEquals("lookout://object/Node/worker-1", Links.text(ObjectKey("Node", null, "worker-1"), null))
    assertEquals("lookout://machine/talos-cp-1?cluster=my%20lab", Links.text(LinkTarget.Machine("talos-cp-1"), "my lab"))
  }

  @Test
  fun everyPageOpensOverTheTabItBelongsTo() {
    assertEquals(LinkRoute(TopLevel.NOW, emptyList()), Links.route(LinkTarget.Now))
    assertEquals(LinkRoute(TopLevel.NOW, listOf(AlertsKey)), Links.route(LinkTarget.Alerts))
    assertEquals(LinkRoute(TopLevel.ORBIT, emptyList()), Links.route(LinkTarget.Machines))
    assertEquals(LinkRoute(TopLevel.EVENTS, emptyList()), Links.route(LinkTarget.Events))
    assertEquals(LinkRoute(TopLevel.NOW, listOf(AlertLinkKey("ab"))), Links.route(LinkTarget.Alert("ab")))
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(ObjectKey("Deployment", "media", "jellyfin"))), Links.route(LinkTarget.Object("Deployment", "media", "jellyfin")))
  }

  @Test
  fun aNodeLinkAndAMachineLinkOpenTheSamePage() {
    assertEquals(LinkRoute(TopLevel.ORBIT, listOf(MachineKey(null, "worker-1"))), Links.route(LinkTarget.Object("Node", null, "worker-1")))
    assertEquals(LinkRoute(TopLevel.ORBIT, listOf(MachineKey(null, "worker-1"))), Links.route(LinkTarget.Machine("worker-1")))
    assertEquals(Links.route(Links.parse("lookout://object/nodes/worker-1")!!.target), Links.route(Links.parse("lookout://machine/worker-1")!!.target))
  }

  @Test
  fun logsOpenOverTheirPod() {
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(ObjectKey("Pod", "media", "jellyfin-0"), LogsKey("media", "jellyfin-0"))), Links.route(LinkTarget.Logs("media", "jellyfin-0")))
  }

  @Test
  fun objectsOfAnIntegrationOpenItsScreen() {
    val vmAlertmanager = ObjectKey("VMAlertmanager", "monitoring", "main", "operator.victoriametrics.com")
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(vmAlertmanager)), Links.route(LinkTarget.Object(vmAlertmanager.kind, vmAlertmanager.namespace, vmAlertmanager.name, vmAlertmanager.group)))
  }

  @Test
  fun argoAppsAndCephObjectsOpenTheirObjectPage() {
    val app = ObjectKey("Application", "argocd", "media", "argoproj.io")
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(app)), Links.route(LinkTarget.Object(app.kind, app.namespace, app.name, app.group)))
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(ObjectKey("CephCluster", "rook-ceph", "rook-ceph"))), Links.route(LinkTarget.Object("CephCluster", "rook-ceph", "rook-ceph")))
    val pool = ObjectKey("CephBlockPool", "rook-ceph", "safe-fast", "ceph.rook.io")
    assertEquals(LinkRoute(TopLevel.SEARCH, listOf(pool)), Links.route(LinkTarget.Object(pool.kind, pool.namespace, pool.name, pool.group)))
  }

  @Test
  fun noLinkOpensAShell() {
    val links = listOf("lookout://now", "lookout://alerts", "lookout://alert/ab", "lookout://object/Pod/media/jellyfin-0", "lookout://object/Node/worker-1", "lookout://logs/media/jellyfin-0", "lookout://machine/talos-cp-1", "lookout://machines", "lookout://events", "lookout://search?q=shell")
    for (link in links) assertTrue(link, Links.route(Links.parse(link)!!.target).stack.none { it is ShellKey })
  }

  @Test
  fun aClusterIsNamedByItsContextOrItsServer() {
    assertEquals(lab, Links.cluster("lab", stored, prod))
    assertEquals(prod, Links.cluster("admin@prod", stored, lab))
    assertEquals(lab, Links.cluster("https://10.0.0.1:6443", stored, prod))
    assertEquals(lab, Links.cluster("10.0.0.1:6443/", stored, prod))
    assertEquals(prod, Links.cluster("HTTPS://PROD.example.com:6443", stored, lab))
    // A cluster given another address here is known by both.
    val moved = lab.copy(server = "https://192.168.1.20:6443", address = "https://10.0.0.1:6443")
    assertEquals(moved, Links.cluster("https://10.0.0.1:6443", listOf(moved, prod), prod))
    assertEquals(moved, Links.cluster("lab", listOf(moved, prod), prod, at = "192.168.1.20:6443"))
    assertNull(Links.cluster("staging", stored, lab))
    assertNull(Links.cluster("Lab", stored, lab))
  }

  @Test
  fun ofTwoClustersOfOneNameTheOneInUseWins() {
    val other = StoredCluster("f3", "lab", "https://10.0.0.9:6443", null)
    assertEquals(other, Links.cluster("lab", stored + other, other))
    assertEquals(lab, Links.cluster("lab", stored + other, prod))
    // Its server tells which one is named.
    assertEquals(lab, Links.cluster("lab", stored + other, other, "10.0.0.1:6443"))
    assertNull(Links.cluster("lab", stored + other, other, "10.0.0.7:6443"))
    assertEquals(DeepLink(LinkTarget.Now, "lab", "10.0.0.1:6443"), Links.parse(Links.text(LinkTarget.Now, "lab", "10.0.0.1:6443")))
  }

  @Test
  fun aLinkOpensInTheClusterInUse() {
    val route = Links.route(LinkTarget.Alert("ab"))
    assertEquals(LinkPlan.Open(route), Links.plan("lookout://alert/ab", stored, lab))
    assertEquals(LinkPlan.Open(route), Links.plan("lookout://alert/ab?cluster=lab", stored, lab))
  }

  @Test
  fun anotherStoredClusterIsAskedFor() {
    assertEquals(LinkPlan.Ask(prod, Links.route(LinkTarget.Alert("ab"))), Links.plan("lookout://alert/ab?cluster=admin@prod", stored, lab))
    assertEquals(LinkPlan.Ask(lab, Links.route(LinkTarget.Now)), Links.plan("lookout://now?cluster=lab", stored, null))
  }

  @Test
  fun aClusterThatIsNotStoredIsSaid() {
    assertEquals(LinkPlan.NoCluster("staging"), Links.plan("lookout://alert/ab?cluster=staging", stored, lab))
  }

  @Test
  fun withoutAClusterInUseALinkOpensNow() {
    assertEquals(LinkPlan.Open(Links.route(LinkTarget.Now)), Links.plan("lookout://alert/ab", emptyList(), null))
  }

  @Test
  fun anUnknownLinkIsSaidCutShort() {
    assertEquals(LinkPlan.Unknown("lookout://shell/media/jellyfin-0"), Links.plan("lookout://shell/media/jellyfin-0", stored, lab))
    val long = Links.plan("lookout://nowhere/" + "a".repeat(500), stored, lab) as LinkPlan.Unknown
    assertEquals(121, long.link.length)
  }
}
