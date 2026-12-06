package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What is wrong with an object, and whether it already fails ([failing]) or is about to. */
data class Trouble(val message: String, val failing: Boolean)

/**
 * Designed pages for the kinds of integrations that have no screen of their own: cert-manager,
 * CloudNativePG, Gateway API, the VictoriaMetrics and Prometheus operators, Flux. Each reads one
 * object's JSON; kinds are told apart by API group, since several operators name a kind Cluster,
 * Backup or Gateway.
 */
object IntegrationPages {
  const val CERT_MANAGER = "cert-manager.io"
  const val CNPG = "postgresql.cnpg.io"
  const val GATEWAY = "gateway.networking.k8s.io"
  const val VICTORIA_METRICS = "operator.victoriametrics.com"
  const val PROMETHEUS = "monitoring.coreos.com"
  const val FLUX_KUSTOMIZE = "kustomize.toolkit.fluxcd.io"
  const val FLUX_HELM = "helm.toolkit.fluxcd.io"
  private const val FLUX_SOURCE = "source.toolkit.fluxcd.io"

  /** A certificate this close to its end should have been renewed already. */
  val EXPIRY_WARNING: Duration = Duration.ofDays(7)

  /** An object this young is still being set up: no certificate issued yet, no primary elected yet. */
  val SETUP_GRACE: Duration = Duration.ofMinutes(5)

  /** A Flux object suspended for less than this is a change under way. */
  val SUSPEND_GRACE: Duration = Duration.ofHours(24)

  /** The page of [kind] in [group], or null when Lookout has none for it. */
  fun of(group: String, kind: String, obj: JsonObject, now: Instant = Instant.now()): KindPage? =
    when (group) {
      CERT_MANAGER ->
        when (kind) {
          "Certificate" -> certificate(obj, now)
          "Issuer", "ClusterIssuer" -> issuer(obj)
          "CertificateRequest" -> certificateRequest(obj)
          else -> null
        }
      CNPG ->
        when (kind) {
          "Cluster" -> database(obj, now)
          "Backup" -> databaseBackup(obj, now)
          else -> null
        }
      GATEWAY ->
        when (kind) {
          "Gateway" -> gateway(obj)
          "GatewayClass" -> gatewayClass(obj)
          "HTTPRoute" -> httpRoute(obj)
          else -> null
        }
      VICTORIA_METRICS ->
        when (kind) {
          "VMSingle", "VMCluster", "VMAgent", "VMAlert" -> metricsComponent(obj, kind)
          "VMRule" -> rules(obj)
          else -> null
        }
      PROMETHEUS -> if (kind == "PrometheusRule") rules(obj) else null
      FLUX_KUSTOMIZE -> if (kind == "Kustomization") kustomization(obj) else null
      FLUX_HELM -> if (kind == "HelmRelease") helmRelease(obj) else null
      else -> null
    }

  // cert-manager

  /**
   * Why a Certificate needs a person: it is not Ready, it expired, or it is within
   * [EXPIRY_WARNING] of its end with its renewal time already past. A short-lived certificate
   * whose renewal is still ahead is working as planned.
   */
  fun certificateTrouble(obj: JsonObject, now: Instant): Trouble? {
    val notAfter = time(obj.at("status", "notAfter"))
    if (notAfter != null && !notAfter.isAfter(now)) return Trouble("Expired ${ago(notAfter, now)}", failing = true)
    val ready = obj.condition("Ready")
    val failure = obj.condition("Issuing")?.takeIf { it.at("reason")?.text() == "Failed" }?.at("message")?.text()
    if (!ready.isTrue()) {
      if (settingUp(obj, now)) return null
      // A failed issuance says why; the Ready condition only says that there is no certificate.
      return Trouble(failure ?: why(ready) ?: "Not ready", failing = true)
    }
    val renewal = time(obj.at("status", "renewalTime"))
    if (notAfter != null && Duration.between(now, notAfter) <= EXPIRY_WARNING && (renewal == null || !renewal.isAfter(now))) {
      return Trouble("Expires in ${ObjectFacts.age(Duration.between(now, notAfter))}, not renewed" + failure?.let { ": $it" }.orEmpty(), failing = false)
    }
    return null
  }

  /** A Certificate: whether it is Ready, when it ends and renews, its names, issuer and secret. */
  fun certificate(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val ready = obj.condition("Ready").isTrue()
    val notAfter = time(status?.at("notAfter"))
    val renewal = time(status?.at("renewalTime"))
    val trouble = certificateTrouble(obj, now)
    val expired = notAfter != null && !notAfter.isAfter(now)
    val stats =
      listOfNotNull(
        Stat(if (ready) "Ready" else "Not ready", "status", !ready),
        notAfter?.let { if (expired) Stat(ago(it, now), "expired", true) else Stat(ObjectFacts.age(Duration.between(now, it)), "to expiry", trouble != null && ready) },
        renewal?.takeIf { !expired }?.let {
          if (it.isAfter(now)) Stat(ObjectFacts.age(Duration.between(now, it)), "to renewal") else Stat(ago(it, now), "renewal due", trouble != null)
        },
      )
    val issuer = issuerRef(spec?.at("issuerRef"), ns)
    val secret = spec?.at("secretName")?.text()
    val key = listOfNotNull(spec?.at("privateKey", "algorithm")?.text(), spec?.at("privateKey", "size")?.text()).joinToString(" ")
    val rows =
      listOfNotNull(
        notAfter?.let { "Not after" to it.toString() },
        renewal?.let { "Renewal time" to it.toString() },
        time(status?.at("notBefore"))?.let { "Not before" to it.toString() },
        issuer?.let { "Issuer" to "${it.kind}/${it.name}" },
        secret?.let { "Secret" to it },
        spec?.at("commonName")?.text()?.let { "Common name" to it },
        spec?.at("duration")?.text()?.let { d -> "Duration" to d + spec.at("renewBefore")?.text()?.let { " · renewed $it before the end" }.orEmpty() },
        key.takeIf { it.isNotEmpty() }?.let { "Key" to it },
        status?.at("revision")?.text()?.let { "Revision" to it },
        status?.at("failedIssuanceAttempts")?.text()?.takeIf { it != "0" }?.let { n -> "Failed attempts" to n + time(status.at("lastFailureTime"))?.let { " · last ${ago(it, now)}" }.orEmpty() },
      )
    val names = listOf("dnsNames", "ipAddresses", "uris", "emailAddresses").flatMap { k -> spec.list(k).mapNotNull { it.text() } }
    return KindPage(
      stats,
      rows,
      "Names",
      names.map { Entry(it) },
      headline =
        when {
          expired -> "Expired"
          !ready -> if (trouble == null) "Issuing" else "Not ready"
          trouble != null -> "Expiring"
          else -> "Ready"
        },
      problem = trouble?.message,
      links = listOfNotNull(issuer?.let { "issuer" to it }, secret?.let { "secret" to Ref("Secret", ns, it) }),
    )
  }

  /** An Issuer or ClusterIssuer: whether it is Ready, and what kind of authority it asks. */
  fun issuer(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec") as? JsonObject
    val type = ISSUER_TYPES.firstOrNull { spec?.containsKey(it.first) == true }
    val conf = type?.let { spec?.get(it.first) }
    val ready = obj.condition("Ready")
    val ok = ready.isTrue()
    val solvers =
      conf.list("solvers").mapNotNull { s ->
        listOf("dns01", "http01").firstNotNullOfOrNull { challenge -> (s.at(challenge) as? JsonObject)?.let { c -> "$challenge ${c.keys.filter { it != "cnameStrategy" }.joinToString()}".trim() } }
      }
    val rows =
      listOfNotNull(
        conf?.at("server")?.text()?.let { "Server" to it },
        conf?.at("email")?.text()?.let { "Email" to it },
        solvers.takeIf { it.isNotEmpty() }?.let { "Solvers" to it.joinToString("\n") },
        conf?.at("secretName")?.text()?.let { "CA secret" to it },
        conf?.at("path")?.text()?.let { "Path" to it },
        conf?.at("zone")?.text()?.let { "Zone" to it },
        obj.at("status", "acme", "uri")?.text()?.let { "ACME account" to it },
      )
    // A ClusterIssuer keeps its secrets in the namespace cert-manager is set up with, which its object does not say.
    val links =
      if (ns == null) emptyList()
      else
        listOfNotNull(
          conf?.at("secretName")?.text()?.let { "ca" to Ref("Secret", ns, it) },
          conf?.at("privateKeySecretRef", "name")?.text()?.let { "account key" to Ref("Secret", ns, it) },
        )
    return KindPage(
      listOf(Stat(if (ok) "Ready" else "Not ready", "status", !ok), Stat(type?.second ?: "Unknown", "type")),
      rows,
      headline = if (ok) "Ready" else "Not ready",
      problem = if (ok) null else why(ready) ?: "It reports no Ready condition.",
      links = links,
    )
  }

  /** A CertificateRequest: whether it was approved, whether the certificate was issued, and for whom. */
  fun certificateRequest(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val denied = obj.condition("Denied")
    val invalid = obj.condition("InvalidRequest")
    val ready = obj.condition("Ready")
    val approved = obj.condition("Approved").isTrue()
    val issued = ready.isTrue()
    val failed = ready?.at("reason")?.text() == "Failed" || invalid.isTrue()
    val issuer = issuerRef(spec?.at("issuerRef"), ns)
    val owners = obj.list("metadata", "ownerReferences").filter { it.at("kind")?.text() == "Certificate" }.mapNotNull { it.at("name")?.text() }
    val rows =
      listOfNotNull(
        issuer?.let { "Issuer" to "${it.kind}/${it.name}" },
        spec?.at("username")?.text()?.let { "Requested by" to it },
        spec?.at("duration")?.text()?.let { "Duration" to it },
        spec.list("usages").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { "Usages" to it.joinToString() },
        spec?.at("isCA")?.text()?.takeIf { it == "true" }?.let { "Certificate authority" to "yes" },
      )
    return KindPage(
      listOf(
        Stat(if (denied.isTrue()) "Denied" else if (approved) "Approved" else "Pending", "approval", denied.isTrue()),
        Stat(if (issued) "Issued" else ready?.at("reason")?.text() ?: "Pending", "certificate", failed || denied.isTrue()),
      ),
      rows,
      headline =
        when {
          denied.isTrue() -> "Denied"
          failed -> "Failed"
          issued -> "Issued"
          approved -> "Approved, not issued yet"
          else -> "Waiting for approval"
        },
      problem =
        when {
          denied.isTrue() -> why(denied) ?: "The request was denied."
          failed -> (if (invalid.isTrue()) why(invalid) else why(ready)) ?: "The issuer failed the request."
          else -> null
        },
      links = owners.map { "certificate" to Ref("Certificate", ns, it, CERT_MANAGER) } + listOfNotNull(issuer?.let { "issuer" to it }),
    )
  }

  private fun issuerRef(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    val kind = ref.at("kind")?.text() ?: "Issuer"
    return Ref(kind, ns.takeIf { kind != "ClusterIssuer" }, name, ref.at("group")?.text()?.ifEmpty { null } ?: CERT_MANAGER)
  }

  private val ISSUER_TYPES = listOf("acme" to "ACME", "ca" to "CA", "selfSigned" to "Self-signed", "vault" to "Vault", "venafi" to "Venafi")

  // CloudNativePG

  /**
   * Why a CloudNativePG Cluster needs a person: it has no primary, a failover is under way, or
   * fewer instances are ready than asked for. A hibernated cluster is stopped on purpose.
   */
  fun databaseTrouble(obj: JsonObject, now: Instant): Trouble? {
    if (hibernated(obj) || settingUp(obj, now)) return null
    val status = obj.at("status")
    val phase = status?.at("phase")?.text()
    val primary = status?.at("currentPrimary")?.text().orEmpty()
    if (primary.isEmpty()) return Trouble("No primary" + phase?.let { ": $it" }.orEmpty(), failing = true)
    val target = status?.at("targetPrimary")?.text().orEmpty()
    // The operator writes "pending" as the target while it picks the replica to promote.
    if (target == "pending") return Trouble("No primary: $primary is lost, a failover is choosing its replacement", failing = true)
    if (target.isNotEmpty() && target != primary) return Trouble("The primary is moving from $primary to $target", failing = false)
    val want = obj.at("spec").int("instances") ?: status.int("instances") ?: 0
    val ready = status.int("readyInstances") ?: 0
    if (ready < want) return Trouble("$ready of $want instances ready" + phase?.let { ": $it" }.orEmpty(), failing = ready == 0)
    return null
  }

  /** A CloudNativePG Cluster: its primary, how many instances are ready, its last backup, and each instance. */
  fun database(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val primary = status?.at("currentPrimary")?.text()?.ifEmpty { null }
    val target = status?.at("targetPrimary")?.text()?.ifEmpty { null }
    val want = spec.int("instances") ?: status.int("instances") ?: 0
    val ready = status.int("readyInstances") ?: 0
    val trouble = databaseTrouble(obj, now)
    val asleep = hibernated(obj)
    val backup = time(status?.at("lastSuccessfulBackup"))
    val failedBackup = time(status?.at("lastFailedBackup"))
    val archiving = obj.condition("ContinuousArchiving")
    val stats =
      listOfNotNull(
        Stat("$ready/$want", "instances ready", ready < want && !asleep),
        Stat(primary ?: "none", "primary", primary == null && !asleep),
        when {
          backup != null -> Stat(ago(backup, now), "last backup", failedBackup != null && failedBackup.isAfter(backup))
          // The status only tells about backups to an object store set in the cluster itself.
          spec?.at("backup", "barmanObjectStore") != null -> Stat("never", "last backup", true)
          else -> null
        },
      )
    val storage = listOfNotNull(spec?.at("storage", "size")?.text(), spec?.at("storage", "storageClass")?.text()).joinToString(" · ")
    val rows =
      listOfNotNull(
        status?.at("phase")?.text()?.let { p -> "Phase" to p + status.at("phaseReason")?.text()?.let { " · $it" }.orEmpty() },
        primary?.let { p -> "Current primary" to p + time(status.at("currentPrimaryTimestamp"))?.let { " · since ${ago(it, now)}" }.orEmpty() },
        target?.takeIf { it != primary }?.let { "Target primary" to it },
        backup?.let { "Last successful backup" to it.toString() },
        failedBackup?.let { "Last failed backup" to it.toString() },
        time(status?.at("firstRecoverabilityPoint"))?.let { "Recoverable from" to it.toString() },
        archiving?.let { c -> "WAL archiving" to if (c.isTrue()) "working" else "failing" + why(c)?.let { " · $it" }.orEmpty() },
        (status?.at("image")?.text() ?: spec?.at("imageName")?.text())?.let { "Image" to it },
        storage.takeIf { it.isNotEmpty() }?.let { "Storage" to it },
        status?.at("timelineID")?.text()?.let { "Timeline" to it },
      )
    val states = (status?.at("instancesStatus") as? JsonObject).orEmpty().flatMap { (state, names) -> (names as? JsonArray).orEmpty().mapNotNull { it.text() }.map { it to state } }.toMap()
    val instances = status.list("instanceNames").mapNotNull { it.text() }.ifEmpty { states.keys.sorted() }
    val entries =
      instances.map { name ->
        val state = states[name]
        Entry(
          name,
          listOfNotNull(if (name == primary) "primary" else "replica", state).joinToString(" · "),
          ok = when (state) {
            "healthy" -> true
            "failed" -> false
            else -> null
          },
          target = Ref("Pod", ns, name),
        )
      }
    return KindPage(
      stats,
      rows,
      "Instances",
      entries,
      headline =
        when {
          asleep -> "Hibernated"
          primary == null && trouble != null -> "No primary"
          trouble != null -> "Degraded"
          primary == null -> "Setting up"
          else -> "Healthy"
        },
      problem = trouble?.message ?: archiving?.takeIf { !it.isTrue() }?.let { "WAL archiving is failing" + why(it)?.let { w -> ": $w" }.orEmpty() },
      links =
        listOfNotNull(
          status?.at("writeService")?.text()?.let { "read-write" to Ref("Service", ns, it) },
          status?.at("readService")?.text()?.let { "read-only" to Ref("Service", ns, it) },
        ),
    )
  }

  /** A CloudNativePG Backup: how it went, when, how long it took, and where it was written. */
  fun databaseBackup(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val status = obj.at("status")
    val phase = status?.at("phase")?.text()
    val failed = phase == "failed" || phase == "walArchivingFailing"
    val started = time(status?.at("startedAt"))
    val stopped = time(status?.at("stoppedAt"))
    val cluster = obj.at("spec", "cluster", "name")?.text()
    val pod = status?.at("instanceID", "podName")?.text()
    val wal = listOfNotNull(status?.at("beginWal")?.text(), status?.at("endWal")?.text()).joinToString(" → ")
    val stats =
      listOfNotNull(
        Stat(phase ?: "pending", "phase", failed),
        started?.let { Stat(ObjectFacts.age(Duration.between(it, stopped ?: now)), if (stopped != null) "took" else "running for") },
        (status?.at("method")?.text() ?: obj.at("spec", "method")?.text())?.let { Stat(it, "method") },
      )
    val rows =
      listOfNotNull(
        cluster?.let { "Cluster" to it },
        started?.let { "Started" to "${ago(it, now)} · $it" },
        stopped?.let { "Stopped" to "${ago(it, now)} · $it" },
        status?.at("destinationPath")?.text()?.let { "Destination" to it },
        (status?.at("backupId")?.text() ?: status?.at("backupName")?.text())?.let { "Backup ID" to it },
        wal.takeIf { it.isNotEmpty() }?.let { "WAL" to it },
        pod?.let { "Taken from" to it },
        obj.at("spec", "target")?.text()?.let { "Target" to it },
      )
    return KindPage(
      stats,
      rows,
      headline = phase?.replaceFirstChar { it.uppercase() } ?: "Pending",
      problem = if (failed) status?.at("error")?.text() ?: "The backup failed." else null,
      links = listOfNotNull(cluster?.let { "cluster" to Ref("Cluster", ns, it, CNPG) }, pod?.let { "pod" to Ref("Pod", ns, it) }),
    )
  }

  private fun hibernated(obj: JsonObject) = obj.at("metadata", "annotations", "cnpg.io/hibernation")?.text() == "on"

  // Gateway API

  /** A Gateway: its class and addresses, each listener with its state, and how many routes attached. */
  fun gateway(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val cls = obj.at("spec", "gatewayClassName")?.text()
    val reported = obj.list("status", "listeners").associateBy { it.at("name")?.text() }
    var attached = 0
    val listeners =
      obj.list("spec", "listeners").map { l ->
        val name = l.at("name")?.text().orEmpty()
        val status = reported[name]
        val unmet = status?.let { unmet(it.list("conditions")) }
        val routes = status.int("attachedRoutes")
        attached += routes ?: 0
        val facts = listOfNotNull(l.at("hostname")?.text() ?: "any host", routes?.let { if (it == 1) "1 route" else "$it routes" }, if (status == null) "no status" else null).joinToString(" · ")
        name to Entry("$name · ${l.at("protocol")?.text().orEmpty()} :${l.at("port")?.text().orEmpty()}", (listOf(facts) + unmet.orEmpty()).joinToString("\n"), ok = unmet?.isEmpty())
      }
    val accepted = obj.condition("Accepted")
    val programmed = obj.condition("Programmed")
    val headline =
      when {
        accepted == null && programmed == null -> "No status"
        !accepted.isTrue() -> "Not accepted"
        !programmed.isTrue() -> "Not programmed"
        else -> "Programmed"
      }
    val broken = listeners.firstOrNull { it.second.ok == false }
    val problem =
      when (headline) {
        "No status" -> "No controller reported on this Gateway: check that its class has one running."
        "Not accepted" -> why(accepted) ?: "Its class did not accept it."
        "Not programmed" -> why(programmed) ?: "It is not programmed in the data plane yet."
        else -> broken?.let { (name, entry) -> "Listener $name: ${entry.detail.orEmpty().substringAfter('\n')}" }
      }
    val addresses = obj.list("status", "addresses").ifEmpty { obj.list("spec", "addresses") }.mapNotNull { it.at("value")?.text() }
    val secrets =
      obj.list("spec", "listeners").flatMap { it.list("tls", "certificateRefs") }
        .filter { (it.at("kind")?.text() ?: "Secret") == "Secret" }
        .mapNotNull { r -> r.at("name")?.text()?.let { Ref("Secret", r.at("namespace")?.text() ?: ns, it) } }
        .distinct()
    val ok = listeners.count { it.second.ok == true }
    return KindPage(
      listOf(
        // A tile holds about nine characters: the long words stay in the headline.
        when (headline) {
          "No status" -> Stat("none", "status", true)
          "Not accepted" -> Stat("no", "accepted", true)
          else -> Stat(if (headline == "Programmed") "yes" else "no", "programmed", headline != "Programmed")
        },
        Stat("$ok/${listeners.size}", "listeners ready", ok < listeners.size),
        Stat("$attached", "routes attached"),
      ),
      listOfNotNull(cls?.let { "Class" to it }, addresses.takeIf { it.isNotEmpty() }?.let { "Address" to it.joinToString() }),
      "Listeners",
      listeners.map { it.second },
      headline = headline,
      problem = problem,
      links = listOfNotNull(cls?.let { "class" to Ref("GatewayClass", null, it, GATEWAY) }) + secrets.map { "tls" to it },
    )
  }

  /** A GatewayClass: whether its controller accepted it. */
  fun gatewayClass(obj: JsonObject): KindPage {
    val accepted = obj.condition("Accepted")
    val ok = accepted.isTrue()
    val parameters = obj.at("spec", "parametersRef")
    val rows =
      listOfNotNull(
        obj.at("spec", "controllerName")?.text()?.let { "Controller" to it },
        obj.at("spec", "description")?.text()?.let { "Description" to it },
        parameters?.at("name")?.text()?.let { "Parameters" to "${parameters.at("kind")?.text().orEmpty()}/$it" },
        obj.condition("SupportedVersion")?.takeIf { !it.isTrue() }?.let { "Gateway API version" to (why(it) ?: "not supported") },
      )
    return KindPage(
      listOf(Stat(if (ok) "Accepted" else "Not accepted", "status", !ok)),
      rows,
      headline = if (ok) "Accepted" else "Not accepted",
      problem = if (ok) null else why(accepted) ?: "No controller accepted this class: check that its controller runs.",
    )
  }

  /** An HTTPRoute: hostnames, what each gateway said about it, and each rule to its backends. */
  fun httpRoute(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val hostnames = obj.list("spec", "hostnames").mapNotNull { it.text() }
    // Each parent as its name, what it reported in words, and whether that is all good.
    val parents =
      obj.list("status", "parents").map { p ->
        val name = listOfNotNull(p.at("parentRef", "name")?.text(), p.at("parentRef", "sectionName")?.text()).joinToString("/")
        val accepted = p.list("conditions").firstOrNull { it.at("type")?.text() == "Accepted" }
        val resolved = p.list("conditions").firstOrNull { it.at("type")?.text() == "ResolvedRefs" }
        when {
          !accepted.isTrue() -> Triple(name, "not accepted" + why(accepted)?.let { " ($it)" }.orEmpty(), false)
          resolved != null && !resolved.isTrue() -> Triple(name, "accepted, backends not resolved" + why(resolved)?.let { " ($it)" }.orEmpty(), false)
          else -> Triple(name, if (resolved != null) "accepted · backends resolved" else "accepted", true)
        }
      }
    val asked = obj.list("spec", "parentRefs")
    val entries =
      obj.list("spec", "rules").flatMap { rule ->
        val match = rule.list("matches").joinToString(", ") { m -> listOfNotNull(m.at("method")?.text(), m.at("path", "value")?.text()).joinToString(" ") }.ifEmpty { "/" }
        rule.list("backendRefs").mapNotNull { b ->
          val name = b.at("name")?.text() ?: return@mapNotNull null
          val weight = b.at("weight")?.text()?.let { " · weight $it" }.orEmpty()
          Entry(match, "→ $name${b.at("port")?.text()?.let { ":$it" }.orEmpty()}$weight", target = Ref(b.at("kind")?.text() ?: "Service", b.at("namespace")?.text() ?: ns, name, b.at("group")?.text()?.ifEmpty { null }))
        }
      }
    val refused = parents.firstOrNull { !it.third }
    return KindPage(
      listOf(Stat("${entries.size}", "backends"), Stat("${parents.count { it.third }}/${parents.size.coerceAtLeast(asked.size)}", "gateways ok", refused != null || parents.size < asked.size)),
      listOfNotNull(hostnames.takeIf { it.isNotEmpty() }?.let { "Hostnames" to it.joinToString() }) + parents.map { "Gateway" to "${it.first}: ${it.second}" },
      "Rules",
      entries,
      headline =
        when {
          refused != null -> if (refused.second.startsWith("accepted")) "Backends not resolved" else "Not accepted"
          parents.isEmpty() -> "No gateway"
          else -> "Accepted"
        },
      problem =
        when {
          refused != null -> "${refused.first}: ${refused.second}"
          parents.isEmpty() && asked.isNotEmpty() -> "No gateway reported on this route: check that the gateways it names exist and allow its namespace."
          else -> null
        },
      links =
        asked.mapNotNull { r ->
          val name = r.at("name")?.text() ?: return@mapNotNull null
          // An empty group is the core API (a Service as parent, in a mesh).
          "gateway" to Ref(r.at("kind")?.text() ?: "Gateway", r.at("namespace")?.text() ?: ns, name, (r.at("group")?.text() ?: GATEWAY).ifEmpty { null })
        },
    )
  }

  /** The conditions of a listener that are not as they should be, each as one line. */
  private fun unmet(conditions: List<JsonElement>): List<String> =
    conditions
      .filter { c -> if (c.at("type")?.text() == "Conflicted") c.isTrue() else c.at("type")?.text() in LISTENER_CONDITIONS && !c.isTrue() }
      .map { c -> "${c.at("type")?.text()} ${c.at("status")?.text()}" + why(c)?.let { " · $it" }.orEmpty() }

  private val LISTENER_CONDITIONS = setOf("Accepted", "Programmed", "ResolvedRefs")

  // VictoriaMetrics and Prometheus operators

  /** A VMSingle, VMCluster, VMAgent or VMAlert: what the operator says of it, and its main settings. */
  fun metricsComponent(obj: JsonObject, kind: String): KindPage {
    val ns = obj.namespace()
    val name = obj.at("metadata", "name")?.text().orEmpty()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val state = listOf("updateStatus", "clusterStatus", "singleStatus").firstNotNullOfOrNull { status?.at(it)?.text() }
    val failed = state == "failed"
    val stats = mutableListOf<Stat>()
    val rows = mutableListOf<Pair<String, String>>()
    val links = mutableListOf<Pair<String, Ref>>()
    var listTitle: String? = null
    var entries = emptyList<Entry>()
    state?.let { stats += Stat(if (it == "operational") "ok" else it, "status", failed) }
    spec?.at("image", "tag")?.text()?.let { rows += "Version" to it }
    // The operator names workloads "vmsingle-<name>", "vmselect-<name>" and so on, or with
    // spec.useLegacyNaming "<name>" and "<name>-vmselect".
    val legacy = spec?.at("useLegacyNaming")?.text() == "true"
    fun own(prefix: String) = if (legacy) name else "$prefix-$name"
    fun part(component: String) = if (legacy) "$name-$component" else "$component-$name"
    when (kind) {
      "VMSingle" -> {
        spec?.at("retentionPeriod")?.text()?.let { stats += Stat(it, "retention") }
        val storage = spec?.at("storage")
        storage?.at("resources", "requests", "storage")?.text()?.let { size ->
          stats += Stat(size, "storage")
          rows += "Storage" to listOfNotNull(size, storage.at("storageClassName")?.text()).joinToString(" · ")
        }
        links += "deployment" to Ref("Deployment", ns, own("vmsingle"))
        links += "svc" to Ref("Service", ns, own("vmsingle"))
      }
      "VMCluster" -> {
        spec?.at("retentionPeriod")?.text()?.let { stats += Stat(it, "retention") }
        spec?.at("replicationFactor")?.text()?.let { stats += Stat(it, "replication factor") }
        listTitle = "Components"
        entries =
          listOf("vmstorage" to "StatefulSet", "vmselect" to "StatefulSet", "vminsert" to "Deployment").mapNotNull { (component, workload) ->
            val c = spec?.at(component) ?: return@mapNotNull null
            val replicas = c.int("replicaCount") ?: 1
            val size = c.at("storage", "volumeClaimTemplate", "spec", "resources", "requests", "storage")?.text()
            Entry(component, listOfNotNull(if (replicas == 1) "1 replica" else "$replicas replicas", c.at("image", "tag")?.text(), size).joinToString(" · "), target = Ref(workload, ns, part(component)))
          }
      }
      "VMAgent" -> {
        val shards = spec.int("shardCount")
        stats += Stat("${spec.int("replicaCount") ?: 1}", if (shards != null) "replicas per shard" else "replicas")
        val targets = spec.list("remoteWrite").mapNotNull { it.at("url")?.text() }
        stats += Stat("${targets.size}", "remote writes", targets.isEmpty())
        shards?.let { rows += "Shards" to "$it" }
        spec?.at("scrapeInterval")?.text()?.let { rows += "Scrape interval" to it }
        (spec?.at("externalLabels") as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { l -> rows += "External labels" to l.entries.joinToString(", ") { (k, v) -> "$k=${v.text().orEmpty()}" } }
        listTitle = "Remote write"
        entries = targets.map { Entry(it) }
        // Shards each get a workload of their own, named after their number.
        if (shards == null) {
          val workload = if (spec?.at("statefulMode")?.text() == "true") "StatefulSet" else if (spec?.at("daemonSetMode")?.text() == "true") "DaemonSet" else "Deployment"
          links += workload.lowercase() to Ref(workload, ns, own("vmagent"))
        }
      }
      "VMAlert" -> {
        stats += Stat("${spec.int("replicaCount") ?: 1}", "replicas")
        spec?.at("evaluationInterval")?.text()?.let { stats += Stat(it, "evaluation") }
        spec?.at("datasource", "url")?.text()?.let { rows += "Datasource" to it }
        (listOfNotNull(spec?.at("notifier", "url")?.text()) + spec.list("notifiers").mapNotNull { it.at("url")?.text() }).takeIf { it.isNotEmpty() }?.let { rows += "Notifiers" to it.joinToString("\n") }
        spec?.at("remoteWrite", "url")?.text()?.let { rows += "Remote write" to it }
        spec?.at("remoteRead", "url")?.text()?.let { rows += "Remote read" to it }
        links += "deployment" to Ref("Deployment", ns, own("vmalert"))
      }
    }
    return KindPage(
      stats,
      rows,
      listTitle,
      entries,
      headline = state?.replaceFirstChar { it.uppercase() } ?: kind,
      problem = if (failed) status?.at("reason")?.text() ?: "The operator failed to apply it." else null,
      links = links,
    )
  }

  /** A VMRule or PrometheusRule: its groups, each unfolding to its alerting and recording rules. */
  fun rules(obj: JsonObject): KindPage {
    var alerts = 0
    var records = 0
    val entries =
      obj.list("spec", "groups").map { g ->
        val rules = g.list("rules")
        val alerting = rules.count { it.at("alert") != null }
        alerts += alerting
        records += rules.size - alerting
        val lines =
          rules.joinToString("\n") { r ->
            r.at("alert")?.text()?.let { a -> listOfNotNull(a, r.at("labels", "severity")?.text(), r.at("for")?.text()?.let { "for $it" }).joinToString(" · ") }
              ?: "${r.at("record")?.text().orEmpty()} (record)"
          }
        Entry(
          g.at("name")?.text().orEmpty(),
          listOfNotNull(count(alerting, "alert"), count(rules.size - alerting, "record"), g.at("interval")?.text()?.let { "every $it" }).joinToString(" · "),
          value = lines.takeIf { it.isNotEmpty() },
        )
      }
    val state = obj.at("status", "updateStatus")?.text()
    val failed = state == "failed"
    return KindPage(
      listOfNotNull(state?.let { Stat(if (it == "operational") "ok" else it, "status", failed) }, Stat("${entries.size}", "groups"), Stat("$alerts", "alerts"), Stat("$records", "records")),
      listTitle = "Groups",
      entries = entries,
      headline = listOfNotNull(count(alerts + records, "rule") ?: "No rule", count(entries.size, "group")?.let { "in $it" }).joinToString(" "),
      problem = if (failed) obj.at("status", "reason")?.text() ?: "The operator failed to apply it." else null,
    )
  }

  /** "3 alerts", "1 record"; null for none. */
  private fun count(n: Int, noun: String): String? = if (n == 0) null else if (n == 1) "1 $noun" else "$n ${noun}s"

  // Flux

  /** A Flux Kustomization: whether it is Ready, the revision it applied, and where that comes from. */
  fun kustomization(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val (headline, problem) = fluxState(obj)
    val applied = status?.at("lastAppliedRevision")?.text()
    val attempted = status?.at("lastAttemptedRevision")?.text()
    val source = fluxSource(spec?.at("sourceRef"), ns)
    val needs = spec.list("dependsOn").mapNotNull { d -> d.at("name")?.text()?.let { Ref("Kustomization", d.at("namespace")?.text() ?: ns, it, FLUX_KUSTOMIZE) } }
    val stats =
      listOfNotNull(
        Stat(if (headline == "Reconciling") "busy" else headline, "status", headline != "Ready"),
        // The commit alone fits a tile; the branch is in the row below.
        applied?.let { Stat(shortRevision(it).substringAfter('@'), "applied revision", attempted != null && attempted != it) },
        (status?.at("inventory", "entries") as? JsonArray)?.let { Stat("${it.size}", "objects") },
      )
    val rows =
      listOfNotNull(
        source?.let { "Source" to "${it.kind}/${it.name}" },
        spec?.at("path")?.text()?.let { "Path" to it },
        applied?.let { "Applied revision" to it },
        attempted?.takeIf { it != applied }?.let { "Attempted revision" to it },
        spec?.at("interval")?.text()?.let { "Interval" to it },
        spec?.at("prune")?.text()?.let { "Prune" to if (it == "true") "on" else "off" },
        spec?.at("targetNamespace")?.text()?.let { "Target namespace" to it },
        needs.takeIf { it.isNotEmpty() }?.let { n -> "Depends on" to n.joinToString { it.name } },
      )
    return KindPage(stats, rows, headline = headline, problem = problem, links = listOfNotNull(source?.let { "source" to it }) + needs.map { "depends on" to it })
  }

  /** A Flux HelmRelease: whether it is Ready, the chart version it runs, and where the chart comes from. */
  fun helmRelease(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val (headline, problem) = fluxState(obj)
    val chart = spec?.at("chart", "spec")
    val source = fluxSource(chart?.at("sourceRef") ?: spec?.at("chartRef"), ns)
    val current = status.list("history").firstOrNull()
    val version = current?.at("chartVersion")?.text() ?: status?.at("lastAppliedRevision")?.text()
    val attempted = status?.at("lastAttemptedRevision")?.text()
    val failures = listOf("installFailures" to "install", "upgradeFailures" to "upgrade", "failures" to "reconcile").mapNotNull { (k, what) -> status.int(k)?.takeIf { it > 0 }?.let { "$it $what" } }
    val stats =
      listOfNotNull(
        Stat(if (headline == "Reconciling") "busy" else headline, "status", headline != "Ready"),
        (version ?: attempted)?.let { Stat(it, "chart version", attempted != null && version != null && attempted != version) },
        current?.at("version")?.text()?.let { Stat(it, "release revision") },
      )
    val rows =
      listOfNotNull(
        (chart?.at("chart")?.text() ?: current?.at("chartName")?.text())?.let { c -> "Chart" to c + chart?.at("version")?.text()?.let { " · $it" }.orEmpty() },
        source?.let { "Source" to "${it.kind}/${it.name}" },
        current?.at("name")?.text()?.let { n -> "Release" to "${current.at("namespace")?.text()?.let { "$it/" }.orEmpty()}$n" + current.at("status")?.text()?.let { " · $it" }.orEmpty() },
        current?.at("appVersion")?.text()?.let { "App version" to it },
        attempted?.takeIf { it != version }?.let { "Attempted version" to it },
        spec?.at("interval")?.text()?.let { "Interval" to it },
        failures.takeIf { it.isNotEmpty() }?.let { "Failures" to it.joinToString() },
      )
    return KindPage(stats, rows, headline = headline, problem = problem, links = listOfNotNull(source?.let { "source" to it }))
  }

  /**
   * Why a Flux Kustomization or HelmRelease needs a person: its last reconciliation failed, or
   * it has been suspended for over [SUSPEND_GRACE]. Since when it is suspended is read from the
   * managed fields; a suspension they do not date is not reported. Reconciling, or not Ready
   * within [SETUP_GRACE] of its creation, is work under way.
   */
  fun fluxTrouble(obj: JsonObject, now: Instant): Trouble? {
    if (obj.at("spec", "suspend")?.text() == "true") {
      val since = ManagedFields.since(obj.at("metadata", "managedFields"), "spec", "suspend")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
      return if (Duration.between(since, now) > SUSPEND_GRACE) Trouble("Suspended for ${ObjectFacts.age(Duration.between(since, now))}", failing = false) else null
    }
    val ready = obj.condition("Ready")
    if (ready?.at("status")?.text() != "False" || settingUp(obj, now)) return null
    return Trouble(why(ready) ?: "Not ready", failing = true)
  }

  /** What a Flux object is doing in a word, and what is wrong when it is not Ready. */
  private fun fluxState(obj: JsonObject): Pair<String, String?> {
    val ready = obj.condition("Ready")
    return when {
      obj.at("spec", "suspend")?.text() == "true" -> "Suspended" to null
      ready.isTrue() -> "Ready" to null
      ready == null || ready.at("status")?.text() == "Unknown" -> "Reconciling" to null
      else -> "Not ready" to (why(ready) ?: "It reports no reason.")
    }
  }

  private fun fluxSource(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    return Ref(ref.at("kind")?.text() ?: return null, ref.at("namespace")?.text() ?: ns, name, FLUX_SOURCE)
  }

  /** `main@sha1:4be1a7f0c2d9` as `main@4be1a7f`; a version or a tag stays as it is. */
  fun shortRevision(revision: String): String {
    if (':' !in revision) return revision
    val digest = revision.substringAfterLast(':').take(7)
    return revision.substringBefore('@', "").let { if (it.isEmpty()) digest else "$it@$digest" }
  }

  // Reading JSON

  private fun settingUp(obj: JsonObject, now: Instant): Boolean = time(obj.at("metadata", "creationTimestamp"))?.let { Duration.between(it, now) < SETUP_GRACE } ?: false

  private fun ago(then: Instant, now: Instant) = "${ObjectFacts.age(Duration.between(then, now))} ago"

  private fun time(e: JsonElement?): Instant? = e?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }

  private fun JsonObject.namespace(): String? = at("metadata", "namespace")?.text()

  private fun JsonObject.condition(type: String): JsonElement? = list("status", "conditions").firstOrNull { it.at("type")?.text() == type }

  private fun JsonElement?.isTrue(): Boolean = this?.at("status")?.text() == "True"

  /** A condition's reason and message, as one line. */
  private fun why(condition: JsonElement?): String? = listOfNotNull(condition?.at("reason")?.text(), condition?.at("message")?.text()).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { null }

  private fun JsonElement?.list(vararg keys: String): List<JsonElement> = (this?.at(*keys) as? JsonArray).orEmpty()

  private fun JsonElement?.int(key: String): Int? = this?.at(key)?.text()?.toIntOrNull()

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}
