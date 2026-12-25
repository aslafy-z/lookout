package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KindPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  @Test
  fun aWorkloadSaysHowLongItsPodsTakeToCountAndToStop() {
    val spec = json("""{"metadata":{},"spec":{"replicas":1,"minReadySeconds":30,"template":{"spec":{"terminationGracePeriodSeconds":120,"containers":[]}}}}""")
    assertEquals(listOf("Strategy" to "RollingUpdate · counts once ready for 30 s", "Time to stop" to "2 min"), KindPages.workload(spec, "Deployment").details.en())
  }

  @Test
  fun aDeploymentMidRollout() {
    val read =
      KindPages.workload(
        json(
          """{"metadata":{"generation":4,"annotations":{"deployment.kubernetes.io/revision":"7"}},
          "spec":{"replicas":3,"strategy":{"type":"RollingUpdate","rollingUpdate":{"maxSurge":"25%","maxUnavailable":0}},
          "template":{"spec":{"containers":[{"name":"web","image":"nginx:1.27","resources":{"requests":{"cpu":"100m","memory":"70Mi"},"limits":{"cpu":"1"}},
          "ports":[{"containerPort":53,"protocol":"UDP","name":"dns"},{"containerPort":8080,"protocol":"TCP"}]}]}}},
          "status":{"observedGeneration":3,"readyReplicas":2,"updatedReplicas":1,"availableReplicas":2}}"""
        ),
        "Deployment",
      )
    val page = read.en()
    // Its headline says how many are ready, its rollout block how many are up to date.
    assertEquals(emptyList<StatEn>(), page.stats)
    assertEquals(listOf("Strategy" to "RollingUpdate · max surge 25% · max unavailable 0"), read.details.en())
    assertEquals("7", page.rows.first { it.first == "Revision" }.second)
    assertEquals("nginx:1.27", page.entries.single().detail)
    assertEquals("nginx:1.27", page.entries.single().image)
    assertEquals(listOf("Ports" to "53/UDP\u00A0dns · 8080"), page.entries.single().more)
    assertEquals(listOf("Revision"), page.rows.map { it.first })
  }

  @Test
  fun whereThePodsOfAWorkloadMayRunIsAmongItsDetails() {
    val template =
      """{"metadata":{"labels":{"app":"web"}},"spec":{"nodeSelector":{"disktype":"ssd"},
      "affinity":{"podAntiAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":[{"topologyKey":"kubernetes.io/hostname","labelSelector":{"matchLabels":{"app":"web"}}}]}},
      "topologySpreadConstraints":[{"maxSkew":1,"topologyKey":"topology.kubernetes.io/zone","whenUnsatisfiable":"DoNotSchedule"}]}}"""
    val said = listOf("Only on" to "disktype=ssd", "Placement" to "One per node (app=web) · Spread by zone, max skew 1")
    val spec = json("""{"spec":{"template":$template}}""")
    assertEquals(said, KindPages.workload(spec, "StatefulSet").details.en().drop(1))
    assertEquals(said, KindPages.replicaSet(spec).details.en())
    assertEquals(said, KindPages.job(spec).details.en())
    assertEquals(said, KindPages.cronJob(json("""{"spec":{"jobTemplate":{"spec":{"template":$template}}}}"""), emptyList()).details.en())
    assertEquals(emptyList<Pair<String, String>>(), KindPages.replicaSet(json("""{"spec":{"template":{"spec":{"containers":[]}}}}""")).details.en())
  }

  @Test
  fun aStrategyThatHoldsPodsBackComesFirst() {
    fun page(kind: String, spec: String, status: String) = KindPages.workload(json("""{"spec":$spec,"status":$status}"""), kind)
    val partition = """{"replicas":3,"serviceName":"db","updateStrategy":{"type":"RollingUpdate","rollingUpdate":{"partition":2}}}"""
    val held = page("StatefulSet", partition, """{"updatedReplicas":1}""")
    assertEquals(listOf("Strategy" to "RollingUpdate · partition 2 · 1 of 3 pods updated"), held.en().rows)
    assertEquals(listOf("Service" to "db"), held.details.en())
    val done = page("StatefulSet", partition, """{"updatedReplicas":3}""")
    assertEquals(emptyList<Pair<String, String>>(), done.en().rows)
    assertEquals(listOf("Strategy", "Service"), done.details.en().map { it.first })
    val onDelete = page("DaemonSet", """{"updateStrategy":{"type":"OnDelete"}}""", """{"desiredNumberScheduled":5,"updatedNumberScheduled":2}""")
    assertEquals(listOf("Strategy" to "OnDelete · 2 of 5 pods updated"), onDelete.en().rows)
  }

  @Test
  fun containersReadOnOneLineEachInitAndSidecarsFirst() {
    val digest = "sha256:b0523f0a244ddc4c8e055aa335c040d3d78b3ead5528f4544395f7f9f69c7b68"
    val page =
      KindPages.job(
        json(
          """{"spec":{"template":{"spec":{
          "initContainers":[{"name":"migrate","image":"docker.io/library/postgres:16"},{"name":"proxy","image":"ghcr.io/acme/proxy:1.2","restartPolicy":"Always"}],
          "containers":[{"name":"backup","image":"docker.io/alpine/k8s:1.33.4@$digest"}]}}}}"""
        )
      ).en()
    assertEquals(listOf("migrate", "proxy", "backup"), page.entries.map { it.title })
    assertEquals(listOf("init · postgres:16", "sidecar · ghcr.io/acme/proxy:1.2", "alpine/k8s:1.33.4"), page.entries.map { it.detail })
    assertEquals("docker.io/alpine/k8s:1.33.4@$digest", page.entries.last().image)
  }

  @Test
  fun anImageReadsWithoutItsDefaultRegistryNorItsDigest() {
    assertEquals("nginx:1.27", KindPages.shortImage("docker.io/library/nginx:1.27"))
    assertEquals("grafana/grafana:11.2", KindPages.shortImage("grafana/grafana:11.2@sha256:00ff"))
    assertEquals("quay.io/acme/app@0123456789ab", KindPages.shortImage("quay.io/acme/app@sha256:0123456789abcdef0123"))
    assertEquals("localhost:5000/app:dev", KindPages.shortImage("localhost:5000/app:dev"))
  }

  @Test
  fun aSecretKeepsItsValuesHidden() {
    val page = KindPages.secret(json("""{"type":"kubernetes.io/tls","data":{"tls.crt":"aGVsbG8=","bin":"AAEC"}}""")).en()
    assertEquals(listOf("tls.crt", "bin"), page.values.map { it.key })
    assertEquals(KeyValueEn("tls.crt", "hello", "5 B", hidden = true), page.values[0])
    // A binary value is given back as base64.
    assertEquals("AAEC", page.values[1].value)
    assertEquals("tls", page.stats[1].value)
  }

  private val today = Instant.now().truncatedTo(ChronoUnit.SECONDS)

  /** The page of a TLS Secret whose certificate lasts [days] and has [left], for [names]. */
  private fun tls(days: Long, left: Duration, vararg names: String, annotations: String = ""): KindPage {
    val end = today.plus(left)
    val certificate = HeldCertificate.Builder().commonName("tv").validityInterval(end.minus(Duration.ofDays(days)).toEpochMilli(), end.toEpochMilli())
    names.forEach(certificate::addSubjectAlternativeName)
    fun b64(pem: String) = Base64.getEncoder().encodeToString(pem.toByteArray())
    return certificate.build().let { KindPages.secret(json("""{"type":"kubernetes.io/tls","metadata":{"annotations":{$annotations}},"data":{"tls.crt":"${b64(it.certificatePem())}","tls.key":"${b64(it.privateKeyPkcs8Pem())}"}}""")) }
  }

  @Test
  fun aTlsSecretSaysWhenItsCertificateEndsAndForWhichNames() {
    val left = Duration.ofHours(40 * 24 + 12)
    val page = tls(90, left, "tv.lab", "*.apps.lab", "192.0.2.7")
    val en = page.en()
    assertEquals(listOf(Stat("2", "keys"), Stat("tls", "type"), Stat("40 d", "to expiry")), en.stats)
    assertEquals(listOf("Names" to "tv.lab, *.apps.lab, 192.0.2.7", "Not after" to clockOf(today.plus(left), today).en()), en.rows)
    assertNull("all is well: the page says nothing of its state", page.health)
    assertNull(en.headline)
    assertTrue("the values stay hidden", page.values.all { it.hidden })
    assertEquals("a certificate for no other name", "tv", tls(90, left).en().rows.first { it.first == "Names" }.second)
  }

  @Test
  fun aCertificateNearItsEndAsksForALookAndOneThatEndedIsBroken() {
    val soon = tls(90, Duration.ofHours(13 * 24 + 12), "tv.lab")
    assertEquals(PageHealth.WARN to "Expiring", soon.health to soon.en().headline)
    assertEquals(Stat("13 d", "to expiry", warn = true), soon.en().stats.last())
    val over = tls(90, Duration.ofHours(-(3 * 24 + 12)), "tv.lab")
    assertEquals(PageHealth.FAIL to "Expired 3 d ago", over.health to over.en().headline)
    assertEquals("the headline says since when", Stat("tls", "type"), over.en().stats.last())
    // One made for a week is renewed in its last days: it is late only past three quarters of its life.
    assertNull(tls(8, Duration.ofHours(3 * 24 + 12), "tv.lab").health)
    assertEquals(PageHealth.WARN, tls(8, Duration.ofHours(24 + 12), "tv.lab").health)
  }

  @Test
  fun aCertificateThatAnObjectRenewsIsLeftToThatObjectUntilItsLastDays() {
    val renewed = """"cert-manager.io/certificate-name":"tv-tls""""
    fun health(days: Long) = tls(90, Duration.ofHours(days * 24 + 12), "tv.lab", annotations = renewed).health
    assertNull("one with renewBefore: 240h is not due yet", health(12))
    assertEquals("its Certificate may be gone", PageHealth.WARN, health(6))
  }

  @Test
  fun aConfigMapShowsItsValues() {
    val page = KindPages.configMap(json("""{"data":{"app.conf":"a=1\nb=2"},"binaryData":{"logo.png":"AAEC"}}""")).en()
    assertEquals(listOf(KeyValueEn("app.conf", "a=1\nb=2", "7 B · 2 lines"), KeyValueEn("logo.png", null, "binary · 3 B")), page.values)
    assertEquals("Keys", page.listTitle)
  }

  @Test
  fun anIngressListsHostsToServices() {
    val page =
      IngressPages.page(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"ingressClassName":"nginx","tls":[{"hosts":["tv.lab"]}],
          "rules":[{"host":"tv.lab","http":{"paths":[{"path":"/","backend":{"service":{"name":"jellyfin","port":{"number":8096}}}}]}}]}}"""
        )
      ).en()
    assertEquals(Entry("tv.lab/", "→ jellyfin:8096", target = Ref("Service", "media", "jellyfin"), url = "https://tv.lab"), page.entries.single())
    assertEquals("nginx", page.rows.first { it.first == "Class" }.second)
  }

  @Test
  fun anIngressHostOpensWhereItIsPublished() {
    val page =
      IngressPages.page(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"tls":[{"hosts":["tv.lab"]}],"rules":[
          {"host":"tv.lab","http":{"paths":[{"path":"/web","backend":{"service":{"name":"jellyfin","port":{"number":8096}}}}]}},
          {"host":"photos.lab","http":{"paths":[{"backend":{"service":{"name":"immich","port":{"name":"http"}}}}]}},
          {"host":"*.apps.lab","http":{"paths":[{"path":"/","backend":{"service":{"name":"apps"}}}]}},
          {"http":{"paths":[{"path":"/","backend":{"service":{"name":"fallback"}}}]}}]}}"""
        )
      ).en()
    assertEquals(listOf("https://tv.lab/web", "http://photos.lab", null, null), page.entries.map { it.url })
    assertEquals(listOf("tv.lab/web", "photos.lab/", "*.apps.lab/", "*/"), page.entries.map { it.title })
  }

  @Test
  fun aCronJobWhoseLastRunFailed() {
    val page =
      KindPages.cronJob(
        json(
          """{"metadata":{"namespace":"mb"},"spec":{"schedule":"0 * * * *"},
          "status":{"lastScheduleTime":"2026-12-04T10:00:00Z","lastSuccessfulTime":"2026-12-04T08:00:00Z"}}"""
        ),
        listOf(json("""{"metadata":{"name":"mb-1"},"status":{"failed":1,"conditions":[{"type":"Failed","status":"True"}]}}""")),
        Instant.parse("2026-12-04T10:30:00Z"),
      ).en()
    assertEquals(listOf(Stat("30 min ago", "last run", true)), page.stats)
    assertEquals(Entry("mb-1", "failed", ok = false, target = Ref("Job", "mb", "mb-1")), page.entries.single())
  }

  @Test
  fun aShortRunSaysWhenItEndedAlone() {
    val now = Instant.parse("2026-12-05T10:00:00Z")
    fun moments(start: String, end: String) =
      KindPages.job(json("""{"status":{"startTime":"$start","completionTime":"$end","conditions":[{"type":"Complete","status":"True","lastTransitionTime":"$end"}]}}"""), now).en().rows.map { it.first }.filter { it in setOf("Started", "Finished") }
    assertEquals(listOf("Finished"), moments("2026-12-05T08:00:01Z", "2026-12-05T08:00:09Z"))
    assertEquals(listOf("Started", "Finished"), moments("2026-12-05T08:00:01Z", "2026-12-05T09:30:00Z"))
  }

  @Test
  fun aCronJobSaysItsScheduleInWords() {
    fun page(spec: String) = KindPages.cronJob(json("""{"metadata":{"namespace":"mb"},"spec":{$spec}}"""), emptyList()).en()
    val daily = page(""""schedule":"0 3 * * *","timeZone":"Europe/Paris"""")
    assertEquals(listOf("Schedule" to "Every day at 03:00 Europe/Paris \u00b7 0 3 * * *"), daily.rows)
    assertTrue("its row says it, and that none runs is the headline", daily.stats.isEmpty())
    // Written as it is when the words would not say it all, with its zone.
    val twice = page(""""schedule":"0 3,15 * * *","timeZone":"Europe/Paris"""")
    assertEquals(listOf("Time zone" to "Europe/Paris"), twice.rows)
    assertEquals(listOf(Stat("0 3,15 * * *", "schedule")), twice.stats)
  }

  @Test
  fun quantitiesReadAsBytes() {
    assertEquals("15.6 GiB", KindPages.bytes("16323848Ki"))
    assertEquals("2 KiB", KindPages.bytes("2048"))
    assertEquals("500m", KindPages.bytes("500m"))
    assertEquals("0 B", KindPages.bytes("0"))
    // Decimal units, and the thousandths of a byte the API server writes.
    assertEquals("14.9 GiB", KindPages.bytes("16G"))
    assertEquals("477 MiB", KindPages.bytes("500M"))
    assertEquals("123 MiB", KindPages.bytes("128974848000m"))
    assertEquals("a lot", KindPages.bytes("a lot"))
    assertEquals("12 cores", KindPages.cores("11950m").en())
    assertEquals("0.5 cores", KindPages.cores("500m").en())
    assertEquals("4 cores", KindPages.cores("4").en())
  }

  @Test
  fun aNodeLeavesOutWhatItsMachinePageTellsElsewhere() {
    val page =
      KindPages.node(
        json(
          """{"metadata":{"name":"talos-cp-1","labels":{"node-role.kubernetes.io/control-plane":"","topology.kubernetes.io/zone":"paris"}},
          "spec":{"unschedulable":true,"taints":[{"key":"node-role.kubernetes.io/control-plane","effect":"NoSchedule"},{"key":"dedicated","value":"db","effect":"NoExecute"}]},
          "status":{"addresses":[{"type":"InternalIP","address":"10.5.0.2"},{"type":"InternalIP","address":"fd00::2"},{"type":"Hostname","address":"talos-cp-1"}],
          "capacity":{"cpu":"4","memory":"8Gi","pods":"110"},"allocatable":{"cpu":"3500m","memory":"7Gi","pods":"110"},
          "nodeInfo":{"osImage":"Talos (v1.14.6)","kernelVersion":"6.12.1-talos","kubeletVersion":"v1.33.1","containerRuntimeVersion":"containerd://2.0.5","architecture":"amd64"},
          "conditions":[{"type":"Ready","status":"True"}]}}"""
        )
      ).en()
    assertEquals(
      listOf(
        "Roles" to "control-plane",
        "Zone" to "paris",
        // The first internal address is the header's, the hostname is the machine's name.
        "InternalIP" to "fd00::2",
        "Kubelet" to "v1.33.1",
        "Runtime" to "containerd://2.0.5",
        "Kernel" to "6.12.1-talos",
        "Architecture" to "amd64",
      ),
      page.rows,
    )
    assertTrue(page.stats.isEmpty())
    assertEquals("Taints", page.listTitle)
    assertEquals(listOf("node-role.kubernetes.io/control-plane:NoSchedule", "dedicated=db:NoExecute"), page.entries.map { it.title })
  }

  @Test
  fun aNodeWithoutTalosLeavesItsImageAndKubeletToTheLineUnderItsHeadline() {
    val page =
      KindPages.node(
        json(
          """{"metadata":{"name":"kind-1"},"spec":{"providerID":"kind://docker/lab/kind-1"},
          "status":{"nodeInfo":{"osImage":"Debian GNU/Linux 12 (bookworm)","kubeletVersion":"v1.37.0","kernelVersion":"6.18.0"}}}"""
        )
      ).en()
    assertEquals(listOf("Roles" to "worker", "Kernel" to "6.18.0"), page.rows)
    assertTrue(page.entries.isEmpty())
  }

  @Test
  fun aClaimLinksItsClassAndItsVolume() {
    fun page(spec: String) = KindPages.pvc(json("""{"metadata":{"name":"data","namespace":"media"},"spec":$spec,"status":{"phase":"Bound"}}"""), emptyList())
    val bound = page("""{"storageClassName":"fast","volumeName":"pvc-1"}""")
    assertEquals(listOf(Ref("StorageClass", null, "fast", "storage.k8s.io"), Ref("PersistentVolume", null, "pvc-1")), bound.links.map { it.second })
    assertEquals("the chips name them", emptyList<Any>(), bound.en().rows)
    assertEquals(listOf("Storage class" to "default"), page("{}").en().rows)
    // An empty class asks for a volume made by hand.
    val byHand = page("""{"storageClassName":""}""")
    assertEquals(listOf("Storage class" to "none"), byHand.en().rows)
    assertEquals(emptyList<Any>(), byHand.links)
  }

  @Test
  fun aClaimSaysHowTheChangeOfItsAttributesClassGoes() {
    fun page(status: String) =
      KindPages.pvc(json("""{"metadata":{"name":"data","namespace":"media"},"spec":{"storageClassName":"fast","volumeAttributesClassName":"gold"},"status":{"phase":"Bound"$status}}"""), emptyList())
    fun of(page: KindPage) = page.links.last().second.name to page.en().rows
    val change = ""","currentVolumeAttributesClassName":"silver","modifyVolumeStatus":{"targetVolumeAttributesClassName":"gold","status":"""
    assertEquals("silver" to listOf("Attributes class" to "changing to gold"), of(page("""$change"InProgress"}""")))
    assertEquals("silver" to listOf("Attributes class" to "gold asked, not applied yet"), of(page("""$change"Pending"}""")))
    assertEquals("silver" to listOf("Attributes class" to "gold refused by its driver"), of(page("""$change"Infeasible"}""")))
    assertEquals("the chip names it", "gold" to emptyList<Any>(), of(page("")))
  }

  @Test
  fun aClaimSaysWhatItAskedForWhenItGotAnotherSize() {
    fun rows(asked: String) =
      KindPages.pvc(json("""{"metadata":{"name":"data","namespace":"media"},"spec":{"storageClassName":"fast","resources":{"requests":{"storage":"$asked"}}},"status":{"phase":"Bound","capacity":{"storage":"10Gi"}}}"""), null).en().rows
    assertEquals(emptyList<Any>(), rows("10Gi"))
    assertEquals(listOf("Requested" to "20Gi"), rows("20Gi"))
  }

  @Test
  fun aRowThatRepeatsAChipIsLeftOut() {
    val issuer = Ref("ClusterIssuer", null, "letsencrypt", "cert-manager.io")
    val page =
      KindPage(
        rows = listOf(raw("Issuer") to raw("ClusterIssuer/letsencrypt"), raw("Secret") to raw("tv-tls"), raw("Taken from") to raw("tv-tls"), raw("Secret") to raw("another")),
        links = listOf(raw("issuer") to issuer, raw("secret") to Ref("Secret", "media", "tv-tls")),
      )
    val shown = page.withoutLinked { it.en() }
    assertEquals("another label or another object is a fact of its own", page.rows.drop(2), shown.rows)
    assertEquals("the chip says the kind the row did", listOf("clusterissuer" to issuer, "secret" to page.links[1].second), shown.links.map { (label, ref) -> label.en() to ref })
  }

  @Test
  fun aClaimWhosePodsAreRefusedCountsNoneThatMountIt() {
    val claim = json("""{"metadata":{"name":"data","namespace":"media"},"status":{"phase":"Bound","capacity":{"storage":"10Gi"}}}""")
    assertEquals("they are listed", listOf("Bound", "10Gi"), KindPages.pvc(claim, listOf("app-0", "app-1")).en().stats.map { it.value })
    assertEquals(Stat("0", "pods mount it"), KindPages.pvc(claim, emptyList()).en().stats.last())
    // Not "0 pods mount it": the section of the pods that mount it says why.
    assertEquals(listOf("Bound", "10Gi"), KindPages.pvc(claim, null).en().stats.map { it.value })
  }
}
