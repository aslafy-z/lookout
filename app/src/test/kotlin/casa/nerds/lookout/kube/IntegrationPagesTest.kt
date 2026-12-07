package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrationPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val now = Instant.parse("2026-12-05T12:00:00Z")

  private fun certificate(notAfter: String, renewal: String, ready: String = "True", extra: String = "") =
    json(
      """{"metadata":{"namespace":"media","name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},
      "spec":{"secretName":"tv-tls","dnsNames":["tv.lab","*.tv.lab"],"issuerRef":{"name":"letsencrypt","kind":"ClusterIssuer"},"duration":"2160h","renewBefore":"720h"},
      "status":{"notAfter":"$notAfter","renewalTime":"$renewal","notBefore":"2026-10-01T00:00:00Z",
      "conditions":[{"type":"Ready","status":"$ready","reason":"Because","message":"said so"}$extra]}}"""
    )

  @Test
  fun aHealthyCertificate() {
    val page = IntegrationPages.certificate(certificate("2027-02-05T12:00:00Z", "2027-01-06T12:00:00Z"), now).en()
    assertEquals("Ready", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("Ready", "status"), Stat("62 d", "to expiry"), Stat("32 d", "to renewal")), page.stats)
    assertEquals(listOf("tv.lab", "*.tv.lab"), page.entries.map { it.title })
    assertEquals(
      listOf("issuer" to Ref("ClusterIssuer", null, "letsencrypt", "cert-manager.io"), "secret" to Ref("Secret", "media", "tv-tls")),
      page.links,
    )
    assertEquals("2160h · renewed 720h before the end", page.rows.first { it.first == "Duration" }.second)
  }

  @Test
  fun aCertificateThatIsNotReady() {
    val cert = certificate("2027-02-05T12:00:00Z", "2027-01-06T12:00:00Z", ready = "False")
    assertEquals(Trouble("Because: said so", failing = true), IntegrationPages.certificateTrouble(cert, now)?.en())
    val page = IntegrationPages.certificate(cert, now).en()
    assertEquals("Not ready", page.headline)
    assertEquals(Stat("Not ready", "status", true), page.stats[0])
  }

  @Test
  fun aCertificateJustCreatedIsStillBeingIssued() {
    val cert = json("""{"metadata":{"namespace":"media","name":"new","creationTimestamp":"2026-12-05T11:58:00Z"},"spec":{"secretName":"new-tls"},"status":{"conditions":[{"type":"Ready","status":"False","reason":"DoesNotExist"}]}}""")
    assertNull(IntegrationPages.certificateTrouble(cert, now)?.en())
    assertEquals("Issuing", IntegrationPages.certificate(cert, now).en().headline)
  }

  @Test
  fun aCertificateCloseToItsEndWithRenewalOverdue() {
    val cert = certificate("2026-12-08T12:00:00Z", "2026-11-08T12:00:00Z", extra = """,{"type":"Issuing","status":"False","reason":"Failed","message":"acme: rate limited"}""")
    assertEquals(Trouble("Expires in 3 d, not renewed: acme: rate limited", failing = false), IntegrationPages.certificateTrouble(cert, now)?.en())
    val page = IntegrationPages.certificate(cert, now).en()
    assertEquals("Expiring", page.headline)
    assertEquals(Stat("3 d", "to expiry", true), page.stats[1])
    assertEquals(Stat("27 d ago", "renewal due", true), page.stats[2])
  }

  @Test
  fun aShortLivedCertificateWithRenewalAheadIsFine() {
    assertNull(IntegrationPages.certificateTrouble(certificate("2026-12-06T12:00:00Z", "2026-12-06T04:00:00Z"), now)?.en())
  }

  @Test
  fun anExpiredCertificate() {
    val cert = certificate("2026-12-03T12:00:00Z", "2026-11-03T12:00:00Z")
    assertEquals(Trouble("Expired 2 d ago", failing = true), IntegrationPages.certificateTrouble(cert, now)?.en())
    assertEquals(Stat("2 d ago", "expired", true), IntegrationPages.certificate(cert, now).en().stats[1])
  }

  @Test
  fun anAcmeIssuerAndOneThatIsNotReady() {
    val acme =
      IntegrationPages.issuer(
        json(
          """{"metadata":{"name":"letsencrypt"},"spec":{"acme":{"server":"https://acme-v02.api.letsencrypt.org/directory","email":"ops@example.com",
          "privateKeySecretRef":{"name":"le-key"},"solvers":[{"dns01":{"cloudflare":{}}},{"http01":{"ingress":{}}}]}},
          "status":{"acme":{"uri":"https://acme/acct/1"},"conditions":[{"type":"Ready","status":"True"}]}}"""
        )
      ).en()
    assertEquals(listOf(Stat("Ready", "status"), Stat("ACME", "type")), acme.stats)
    assertEquals("dns01 cloudflare\nhttp01 ingress", acme.rows.first { it.first == "Solvers" }.second)
    assertTrue(acme.links.isEmpty())
    val ca =
      IntegrationPages.issuer(
        json("""{"metadata":{"name":"internal","namespace":"pki"},"spec":{"ca":{"secretName":"root-ca"}},"status":{"conditions":[{"type":"Ready","status":"False","reason":"ErrGetKeyPair","message":"secret pki/root-ca not found"}]}}""")
      ).en()
    assertEquals("Not ready", ca.headline)
    assertEquals("ErrGetKeyPair: secret pki/root-ca not found", ca.problem)
    assertEquals(listOf("ca" to Ref("Secret", "pki", "root-ca")), ca.links)
  }

  @Test
  fun certificateRequestsApprovedIssuedAndDenied() {
    val issued =
      IntegrationPages.certificateRequest(
        json(
          """{"metadata":{"namespace":"media","ownerReferences":[{"kind":"Certificate","name":"tv"}]},"spec":{"issuerRef":{"name":"internal"},"username":"system:serviceaccount:cert-manager:cert-manager"},
          "status":{"conditions":[{"type":"Approved","status":"True"},{"type":"Ready","status":"True","reason":"Issued"}]}}"""
        )
      ).en()
    assertEquals("Issued", issued.headline)
    assertEquals(listOf(Stat("Approved", "approval"), Stat("Issued", "certificate")), issued.stats)
    assertEquals(listOf("certificate" to Ref("Certificate", "media", "tv", "cert-manager.io"), "issuer" to Ref("Issuer", "media", "internal", "cert-manager.io")), issued.links)
    val denied = IntegrationPages.certificateRequest(json("""{"metadata":{"namespace":"media"},"status":{"conditions":[{"type":"Denied","status":"True","reason":"policy","message":"no wildcard"}]}}""")).en()
    assertEquals("Denied", denied.headline)
    assertEquals("policy: no wildcard", denied.problem)
    val waiting = IntegrationPages.certificateRequest(json("""{"metadata":{"namespace":"media"}}""")).en()
    assertEquals("Waiting for approval", waiting.headline)
    assertNull(waiting.problem)
  }

  private fun database(status: String, annotations: String = "") =
    json("""{"metadata":{"namespace":"media","name":"pg-main","creationTimestamp":"2026-01-01T00:00:00Z"$annotations},"spec":{"instances":3,"storage":{"size":"20Gi","storageClass":"fast"},"backup":{"barmanObjectStore":{}}},"status":$status}""")

  @Test
  fun aHealthyDatabase() {
    val page =
      IntegrationPages.database(
        database(
          """{"instances":3,"readyInstances":3,"currentPrimary":"pg-main-1","targetPrimary":"pg-main-1","phase":"Cluster in healthy state",
          "instanceNames":["pg-main-1","pg-main-2","pg-main-3"],"instancesStatus":{"healthy":["pg-main-1","pg-main-2","pg-main-3"]},
          "lastSuccessfulBackup":"2026-12-05T02:00:00Z","writeService":"pg-main-rw","readService":"pg-main-ro",
          "conditions":[{"type":"ContinuousArchiving","status":"True"}]}"""
        ),
        now,
      ).en()
    assertEquals("Healthy", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("3/3", "instances ready"), Stat("pg-main-1", "primary"), Stat("10 h ago", "last backup")), page.stats)
    assertEquals(Entry("pg-main-1", "primary · healthy", ok = true, target = Ref("Pod", "media", "pg-main-1")), page.entries[0])
    assertEquals("replica · healthy", page.entries[1].detail)
    assertEquals(listOf("read-write" to Ref("Service", "media", "pg-main-rw"), "read-only" to Ref("Service", "media", "pg-main-ro")), page.links)
    assertEquals("20Gi · fast", page.rows.first { it.first == "Storage" }.second)
    assertFalse(page.rows.any { it.first == "Target primary" })
  }

  @Test
  fun aDatabaseWithoutAPrimary() {
    val obj = database("""{"instances":3,"readyInstances":0,"phase":"Setting up primary"}""")
    assertEquals(Trouble("No primary: Setting up primary", failing = true), IntegrationPages.databaseTrouble(obj, now)?.en())
    val page = IntegrationPages.database(obj, now).en()
    assertEquals("No primary", page.headline)
    assertEquals(Stat("none", "primary", true), page.stats[1])
    assertEquals(Stat("never", "last backup", true), page.stats[2])
  }

  @Test
  fun aDatabaseFailingOver() {
    val obj = database("""{"instances":3,"readyInstances":2,"currentPrimary":"pg-main-1","targetPrimary":"pending","phase":"Failing over"}""")
    assertEquals(Trouble("No primary: pg-main-1 is lost, a failover is choosing its replacement", failing = true), IntegrationPages.databaseTrouble(obj, now)?.en())
  }

  @Test
  fun aDatabaseWithAnInstanceDown() {
    val obj =
      database(
        """{"instances":3,"readyInstances":2,"currentPrimary":"pg-main-1","targetPrimary":"pg-main-1","phase":"Waiting for the instances to become active",
        "instanceNames":["pg-main-1","pg-main-2","pg-main-3"],"instancesStatus":{"healthy":["pg-main-1","pg-main-2"],"failed":["pg-main-3"]}}"""
      )
    assertEquals(Trouble("2 of 3 instances ready: Waiting for the instances to become active", failing = false), IntegrationPages.databaseTrouble(obj, now)?.en())
    val page = IntegrationPages.database(obj, now).en()
    assertEquals("Degraded", page.headline)
    assertEquals(Stat("2/3", "instances ready", true), page.stats[0])
    assertEquals(false, page.entries[2].ok)
  }

  @Test
  fun aHibernatedOrNewDatabaseIsLeftAlone() {
    assertNull(IntegrationPages.databaseTrouble(database("""{"instances":3,"readyInstances":0}""", ""","annotations":{"cnpg.io/hibernation":"on"}"""), now)?.en())
    val new = json("""{"metadata":{"namespace":"media","name":"pg-new","creationTimestamp":"2026-12-05T11:57:00Z"},"spec":{"instances":3},"status":{}}""")
    assertNull(IntegrationPages.databaseTrouble(new, now)?.en())
    assertEquals("Setting up", IntegrationPages.database(new, now).en().headline)
  }

  @Test
  fun aBackupThatFailed() {
    val page =
      IntegrationPages.databaseBackup(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"cluster":{"name":"pg-main"},"method":"barmanObjectStore"},
          "status":{"phase":"failed","startedAt":"2026-12-05T02:00:00Z","stoppedAt":"2026-12-05T02:03:00Z","error":"exit status 4","instanceID":{"podName":"pg-main-2"}}}"""
        ),
        now,
      ).en()
    assertEquals("Failed", page.headline)
    assertEquals("exit status 4", page.problem)
    assertEquals(listOf(Stat("failed", "phase", true), Stat("3 min", "took"), Stat("barmanObjectStore", "method")), page.stats)
    assertEquals(listOf("cluster" to Ref("Cluster", "media", "pg-main", "postgresql.cnpg.io"), "pod" to Ref("Pod", "media", "pg-main-2")), page.links)
  }

  @Test
  fun aGatewayWithAListenerWhoseCertificateIsMissing() {
    val page =
      IntegrationPages.gateway(
        json(
          """{"metadata":{"namespace":"edge"},"spec":{"gatewayClassName":"cilium","listeners":[
          {"name":"http","port":80,"protocol":"HTTP"},
          {"name":"https","port":443,"protocol":"HTTPS","hostname":"*.lab","tls":{"certificateRefs":[{"name":"lab-tls"}]}}]},
          "status":{"addresses":[{"type":"IPAddress","value":"192.168.0.240"}],
          "conditions":[{"type":"Accepted","status":"True"},{"type":"Programmed","status":"True"}],
          "listeners":[{"name":"http","attachedRoutes":3,"conditions":[{"type":"Accepted","status":"True"},{"type":"Programmed","status":"True"},{"type":"Conflicted","status":"False"}]},
          {"name":"https","attachedRoutes":1,"conditions":[{"type":"ResolvedRefs","status":"False","reason":"InvalidCertificateRef","message":"Secret lab-tls not found"},{"type":"Programmed","status":"False","reason":"Invalid"}]}]}}"""
        )
      ).en()
    assertEquals("Programmed", page.headline)
    assertEquals("Listener https: ResolvedRefs False · InvalidCertificateRef: Secret lab-tls not found\nProgrammed False · Invalid", page.problem)
    assertEquals(listOf(Stat("yes", "programmed"), Stat("1/2", "listeners ready", true), Stat("4", "routes attached")), page.stats)
    assertEquals(Entry("http · HTTP :80", "any host · 3 routes", ok = true), page.entries[0])
    assertEquals(false, page.entries[1].ok)
    assertEquals(listOf("class" to Ref("GatewayClass", null, "cilium", "gateway.networking.k8s.io"), "tls" to Ref("Secret", "edge", "lab-tls")), page.links)
    assertEquals("192.168.0.240", page.rows.first { it.first == "Address" }.second)
  }

  @Test
  fun aGatewayNoControllerPickedUp() {
    val page = IntegrationPages.gateway(json("""{"metadata":{"namespace":"edge"},"spec":{"gatewayClassName":"none","listeners":[{"name":"http","port":80,"protocol":"HTTP"}]}}""")).en()
    assertEquals("No status", page.headline)
    assertEquals(Stat("none", "status", true), page.stats[0])
    assertNull(page.entries.single().ok)
    assertTrue(page.problem!!.startsWith("No controller"))
  }

  @Test
  fun gatewayClassesAcceptedOrNot() {
    val ok = IntegrationPages.gatewayClass(json("""{"spec":{"controllerName":"io.cilium/gateway-controller"},"status":{"conditions":[{"type":"Accepted","status":"True"}]}}""")).en()
    assertEquals("Accepted", ok.headline)
    assertEquals("io.cilium/gateway-controller", ok.rows.single().second)
    val waiting = IntegrationPages.gatewayClass(json("""{"spec":{"controllerName":"example.com/none"},"status":{"conditions":[{"type":"Accepted","status":"Unknown","reason":"Pending","message":"Waiting for controller"}]}}""")).en()
    assertEquals("Not accepted", waiting.headline)
    assertEquals("Pending: Waiting for controller", waiting.problem)
  }

  @Test
  fun anHttpRouteTellsWhatEachGatewaySaid() {
    val page =
      IntegrationPages.httpRoute(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"hostnames":["tv.lab"],"parentRefs":[{"name":"main","namespace":"edge","sectionName":"https"},{"name":"internal"}],
          "rules":[{"matches":[{"path":{"value":"/"}}],"backendRefs":[{"name":"jellyfin","port":8096}]}]},
          "status":{"parents":[
          {"parentRef":{"name":"main","namespace":"edge","sectionName":"https"},"conditions":[{"type":"Accepted","status":"True"},{"type":"ResolvedRefs","status":"True"}]},
          {"parentRef":{"name":"internal"},"conditions":[{"type":"Accepted","status":"True"},{"type":"ResolvedRefs","status":"False","reason":"BackendNotFound","message":"service jellyfin not found"}]}]}}"""
        )
      ).en()
    assertEquals("Backends not resolved", page.headline)
    assertEquals("internal: accepted, backends not resolved (BackendNotFound: service jellyfin not found)", page.problem)
    assertEquals(Stat("1/2", "gateways ok", true), page.stats[1])
    assertEquals("main/https: accepted · backends resolved", page.rows.first { it.first == "Gateway" }.second)
    assertEquals(
      listOf("gateway" to Ref("Gateway", "edge", "main", "gateway.networking.k8s.io"), "gateway" to Ref("Gateway", "media", "internal", "gateway.networking.k8s.io")),
      page.links,
    )
    assertEquals(Entry("/", "→ jellyfin:8096", target = Ref("Service", "media", "jellyfin")), page.entries.single())
    // No Gateway was read: the hostname opens on https.
    assertEquals(mapOf("tv.lab" to "https://tv.lab"), page.urls)
  }

  @Test
  fun anHttpRouteHostnameOpensOnTheSchemeOfItsListener() {
    val gateway =
      json(
        """{"metadata":{"namespace":"edge","name":"main"},"spec":{"listeners":[
        {"name":"http","port":80,"protocol":"HTTP"},
        {"name":"https","port":443,"protocol":"HTTPS","hostname":"*.lab.example.com"},
        {"name":"admin","port":8443,"protocol":"HTTPS","hostname":"admin.lab.example.com"},
        {"name":"tcp","port":5432,"protocol":"TCP"}]}}"""
      )
    fun route(parent: String) =
      IntegrationPages.httpRoute(
        json("""{"metadata":{"namespace":"media"},"spec":{"hostnames":["tv.lab.example.com","admin.lab.example.com","*.lab.example.com","tv.example.org"],"parentRefs":[$parent]}}"""),
        listOf(gateway),
      ).en()
    val any = route("""{"name":"main","namespace":"edge"}""")
    assertEquals(listOf("Hostname" to "tv.lab.example.com", "Hostname" to "admin.lab.example.com", "Hostname" to "*.lab.example.com", "Hostname" to "tv.example.org"), any.rows)
    assertEquals(
      mapOf("tv.lab.example.com" to "https://tv.lab.example.com", "admin.lab.example.com" to "https://admin.lab.example.com", "tv.example.org" to "http://tv.example.org"),
      any.urls,
    )
    assertEquals("http://tv.lab.example.com", route("""{"name":"main","namespace":"edge","sectionName":"http"}""").urls["tv.lab.example.com"])
    assertEquals("https://admin.lab.example.com:8443", route("""{"name":"main","namespace":"edge","port":8443}""").urls["admin.lab.example.com"])
    // A Gateway of the route's own namespace is another one: nothing is known of the parent.
    assertEquals("https://tv.example.org", route("""{"name":"main"}""").urls["tv.example.org"])
  }

  @Test
  fun anHttpRouteNoGatewayReportedOn() {
    val page = IntegrationPages.httpRoute(json("""{"metadata":{"namespace":"media"},"spec":{"parentRefs":[{"name":"gone"}]}}""")).en()
    assertEquals("No gateway", page.headline)
    assertEquals(Stat("0/1", "gateways ok", true), page.stats[1])
    assertTrue(page.problem!!.startsWith("No gateway reported"))
  }

  @Test
  fun aVmClusterAndAFailedVmAgent() {
    val cluster =
      IntegrationPages.metricsComponent(
        json(
          """{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"retentionPeriod":"6","replicationFactor":2,
          "vmstorage":{"replicaCount":3,"storage":{"volumeClaimTemplate":{"spec":{"resources":{"requests":{"storage":"50Gi"}}}}}},
          "vmselect":{"replicaCount":2},"vminsert":{"replicaCount":2,"image":{"tag":"v1.130.0-cluster"}}},"status":{"updateStatus":"operational"}}"""
        ),
        "VMCluster",
      ).en()
    assertEquals("Operational", cluster.headline)
    assertEquals(listOf(Stat("ok", "status"), Stat("6", "retention"), Stat("2", "replication factor")), cluster.stats)
    assertEquals(Entry("vmstorage", "3 replicas · 50Gi", target = Ref("StatefulSet", "monitoring", "vmstorage-main")), cluster.entries[0])
    assertEquals(Entry("vminsert", "2 replicas · v1.130.0-cluster", target = Ref("Deployment", "monitoring", "vminsert-main")), cluster.entries[2])
    val agent =
      IntegrationPages.metricsComponent(
        json("""{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"remoteWrite":[{"url":"http://vminsert-main:8480/insert/0/prometheus/api/v1/write"}],"scrapeInterval":"30s"},"status":{"updateStatus":"failed","reason":"cannot parse scrape config"}}"""),
        "VMAgent",
      ).en()
    assertEquals("cannot parse scrape config", agent.problem)
    assertEquals(Stat("failed", "status", true), agent.stats[0])
    assertEquals(listOf("deployment" to Ref("Deployment", "monitoring", "vmagent-main")), agent.links)
    assertEquals("http://vminsert-main:8480/insert/0/prometheus/api/v1/write", agent.entries.single().title)
  }

  @Test
  fun aVmSingleAndAVmAlert() {
    val single = IntegrationPages.metricsComponent(json("""{"metadata":{"namespace":"monitoring","name":"lookout"},"spec":{"retentionPeriod":"1y","image":{"tag":"v1.130.0"},"storage":{"resources":{"requests":{"storage":"10Gi"}},"storageClassName":"fast"}},"status":{"updateStatus":"expanding"}}"""), "VMSingle").en()
    assertEquals(listOf(Stat("expanding", "status"), Stat("1y", "retention"), Stat("10Gi", "storage")), single.stats)
    assertEquals(listOf("Version" to "v1.130.0", "Storage" to "10Gi · fast"), single.rows)
    val alert = IntegrationPages.metricsComponent(json("""{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"evaluationInterval":"30s","datasource":{"url":"http://vmselect:8481"},"notifiers":[{"url":"http://am:9093"}]}}"""), "VMAlert").en()
    assertEquals("VMAlert", alert.headline)
    assertEquals(listOf(Stat("1", "replicas"), Stat("30s", "evaluation")), alert.stats)
    assertEquals(listOf("Datasource" to "http://vmselect:8481", "Notifiers" to "http://am:9093"), alert.rows)
  }

  @Test
  fun vmWorkloadNamesFollowTheOperatorsNaming() {
    fun targets(spec: String, kind: String) =
      IntegrationPages.metricsComponent(json("""{"metadata":{"namespace":"m","name":"lab"},"spec":$spec}"""), kind).en().let { p -> p.links.map { it.second.name } + p.entries.mapNotNull { it.target?.name } }
    assertEquals(listOf("vmsingle-lab", "vmsingle-lab"), targets("{}", "VMSingle"))
    assertEquals(listOf("lab", "lab"), targets("""{"useLegacyNaming":true}""", "VMSingle"))
    assertEquals(listOf("vmselect-lab"), targets("""{"vmselect":{}}""", "VMCluster"))
    assertEquals(listOf("lab-vmselect"), targets("""{"useLegacyNaming":true,"vmselect":{}}""", "VMCluster"))
    assertEquals(listOf("vmalert-lab"), targets("{}", "VMAlert"))
    assertEquals(listOf("lab"), targets("""{"useLegacyNaming":true}""", "VMAgent"))
  }

  @Test
  fun ruleKindsCountTheirGroupsAndRules() {
    val page =
      IntegrationPages.rules(
        json(
          """{"spec":{"groups":[{"name":"kubernetes-apps","interval":"30s","rules":[
          {"alert":"KubePodCrashLooping","expr":"x","for":"15m","labels":{"severity":"warning"}},{"alert":"KubePodNotReady","expr":"y"},{"record":"pod:restarts:rate5m","expr":"z"}]},
          {"name":"empty","rules":[]}]}}"""
        )
      ).en()
    assertEquals("3 rules in 2 groups", page.headline)
    assertEquals(listOf(Stat("2", "groups"), Stat("2", "alerts"), Stat("1", "records")), page.stats)
    assertEquals(Entry("kubernetes-apps", "2 alerts · 1 record · every 30s", lines = "KubePodCrashLooping · warning · for 15m\nKubePodNotReady\npod:restarts:rate5m (record)"), page.entries[0])
    assertEquals(Entry("empty", ""), page.entries[1])
  }

  @Test
  fun aKustomizationReadyFailingAndSuspended() {
    val ready =
      IntegrationPages.kustomization(
        json(
          """{"metadata":{"namespace":"flux-system"},"spec":{"path":"./apps","interval":"10m","prune":true,"sourceRef":{"kind":"GitRepository","name":"homelab"},"dependsOn":[{"name":"infra"}]},
          "status":{"lastAppliedRevision":"main@sha1:4be1a7f0c2d9e1","lastAttemptedRevision":"main@sha1:4be1a7f0c2d9e1","inventory":{"entries":[{},{}]},"conditions":[{"type":"Ready","status":"True"}]}}"""
        )
      ).en()
    assertEquals(listOf(Stat("Ready", "status"), Stat("4be1a7f", "applied revision"), Stat("2", "objects")), ready.stats)
    assertEquals(
      listOf("source" to Ref("GitRepository", "flux-system", "homelab", "source.toolkit.fluxcd.io"), "depends on" to Ref("Kustomization", "flux-system", "infra", "kustomize.toolkit.fluxcd.io")),
      ready.links,
    )
    val failing =
      IntegrationPages.kustomization(
        json(
          """{"metadata":{"namespace":"flux-system"},"spec":{"sourceRef":{"kind":"GitRepository","name":"homelab"}},
          "status":{"lastAppliedRevision":"main@sha1:4be1a7f0","lastAttemptedRevision":"main@sha1:99aa00bb","conditions":[{"type":"Ready","status":"False","reason":"BuildFailed","message":"kustomize build failed"}]}}"""
        )
      ).en()
    assertEquals("Not ready", failing.headline)
    assertEquals("BuildFailed: kustomize build failed", failing.problem)
    assertEquals(Stat("4be1a7f", "applied revision", true), failing.stats[1])
    assertEquals("main@sha1:99aa00bb", failing.rows.first { it.first == "Attempted revision" }.second)
    val suspended = IntegrationPages.kustomization(json("""{"spec":{"suspend":true},"status":{"conditions":[{"type":"Ready","status":"False","reason":"x"}]}}""")).en()
    assertEquals("Suspended", suspended.headline)
    assertNull(suspended.problem)
  }

  @Test
  fun aHelmReleaseWhoseUpgradeFailed() {
    val page =
      IntegrationPages.helmRelease(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"interval":"30m","chart":{"spec":{"chart":"jellyfin","version":"2.x","sourceRef":{"kind":"HelmRepository","name":"charts","namespace":"flux-system"}}}},
          "status":{"lastAttemptedRevision":"2.4.0","upgradeFailures":3,"history":[{"name":"jellyfin","namespace":"media","version":7,"chartName":"jellyfin","chartVersion":"2.3.1","appVersion":"10.10.3","status":"deployed"}],
          "conditions":[{"type":"Ready","status":"False","reason":"UpgradeFailed","message":"timed out waiting for the condition"}]}}"""
        )
      ).en()
    assertEquals("Not ready", page.headline)
    assertEquals("UpgradeFailed: timed out waiting for the condition", page.problem)
    assertEquals(listOf(Stat("Not ready", "status", true), Stat("2.3.1", "chart version", true), Stat("7", "release revision")), page.stats)
    assertEquals("jellyfin · 2.x", page.rows.first { it.first == "Chart" }.second)
    assertEquals("media/jellyfin · deployed", page.rows.first { it.first == "Release" }.second)
    assertEquals("3 upgrade", page.rows.first { it.first == "Failures" }.second)
    assertEquals(listOf("source" to Ref("HelmRepository", "flux-system", "charts", "source.toolkit.fluxcd.io")), page.links)
  }

  @Test
  fun revisionsAreShortened() {
    assertEquals("main@4be1a7f", IntegrationPages.shortRevision("main@sha1:4be1a7f0c2d9e1"))
    assertEquals("4be1a7f", IntegrationPages.shortRevision("sha256:4be1a7f0c2d9e1"))
    assertEquals("6.1.0", IntegrationPages.shortRevision("6.1.0"))
  }

  @Test
  fun kindsAreToldApartByGroup() {
    val cluster = json("""{"metadata":{"name":"x"},"spec":{},"status":{}}""")
    assertTrue(IntegrationPages.of("postgresql.cnpg.io", "Cluster", cluster, now)?.en() != null)
    assertNull(IntegrationPages.of("cluster.x-k8s.io", "Cluster", cluster, now)?.en())
    assertNull(IntegrationPages.of("networking.istio.io", "Gateway", cluster, now)?.en())
    assertTrue(IntegrationPages.of("monitoring.coreos.com", "PrometheusRule", cluster, now)?.en() != null)
    assertNull(IntegrationPages.of("cert-manager.io", "Order", cluster, now)?.en())
  }
}
