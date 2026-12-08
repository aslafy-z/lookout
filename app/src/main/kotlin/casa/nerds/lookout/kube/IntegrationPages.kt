package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What is wrong with an object, and whether it already fails ([failing]) or is about to. */
data class Trouble(val message: Txt, val failing: Boolean)

/**
 * Designed pages for the kinds of integrations that have no screen of their own: cert-manager,
 * CloudNativePG, Gateway API, the VictoriaMetrics and Prometheus operators, Flux, Karpenter's
 * NodeClaims and NodeClasses ([Karpenter]), Cluster Autoscaler's ProvisioningRequests and
 * CapacityBuffers. A NodePool reads its NodeClaims too: its page is [Karpenter.nodePool]. Each reads one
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
  /** Cluster Autoscaler's kinds: ProvisioningRequest, CapacityBuffer. */
  const val AUTOSCALING = "autoscaling.x-k8s.io"
  private const val FLUX_SOURCE = "source.toolkit.fluxcd.io"

  /** A certificate this close to its end should have been renewed already. */
  val EXPIRY_WARNING: Duration = Duration.ofDays(7)

  /** An object this young is still being set up: no certificate issued yet, no primary elected yet. */
  val SETUP_GRACE: Duration = Duration.ofMinutes(5)

  /** A Flux object suspended for less than this is a change under way. */
  val SUSPEND_GRACE: Duration = Duration.ofHours(24)

  /** The page of [kind] in [group], or null when Lookout has none for it. [gateways] are the Gateways an HTTPRoute names as parents. */
  fun of(group: String, kind: String, obj: JsonObject, now: Instant = Instant.now(), gateways: List<JsonObject> = emptyList()): KindPage? =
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
          "HTTPRoute" -> httpRoute(obj, gateways)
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
      Karpenter.GROUP -> if (kind == "NodeClaim") Karpenter.nodeClaim(obj, now) else null
      Karpenter.AWS -> if (kind == "EC2NodeClass") Karpenter.nodeClass(group, obj) else null
      Karpenter.AZURE -> if (kind == "AKSNodeClass") Karpenter.nodeClass(group, obj) else null
      AUTOSCALING ->
        when (kind) {
          "ProvisioningRequest" -> provisioningRequest(obj)
          "CapacityBuffer" -> capacityBuffer(obj)
          else -> null
        }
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
    if (notAfter != null && !notAfter.isAfter(now)) return Trouble(txt(R.string.intg_expired_ago, ago(notAfter, now)), failing = true)
    val ready = obj.condition("Ready")
    val failure = obj.condition("Issuing")?.takeIf { it.at("reason")?.text() == "Failed" }?.at("message")?.text()
    if (!ready.isTrue()) {
      if (settingUp(obj, now)) return null
      // A failed issuance says why; the Ready condition only says that there is no certificate.
      return Trouble((failure ?: why(ready))?.let(::raw) ?: txt(R.string.state_not_ready), failing = true)
    }
    val renewal = time(obj.at("status", "renewalTime"))
    if (notAfter != null && Duration.between(now, notAfter) <= EXPIRY_WARNING && (renewal == null || !renewal.isAfter(now))) {
      return Trouble(txt(R.string.intg_expires_not_renewed, ObjectFacts.age(Duration.between(now, notAfter))) + failure?.let { ": $it" }.orEmpty(), failing = false)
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
        stat(readiness(ready), R.string.stat_status, !ready),
        notAfter?.let { if (expired) stat(ago(it, now), R.string.stat_expired, true) else stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_to_expiry, trouble != null && ready) },
        renewal?.takeIf { !expired }?.let {
          if (it.isAfter(now)) stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_to_renewal) else stat(ago(it, now), R.string.stat_renewal_due, trouble != null)
        },
      )
    val issuer = issuerRef(spec?.at("issuerRef"), ns)
    val secret = spec?.at("secretName")?.text()
    val key = listOfNotNull(spec?.at("privateKey", "algorithm")?.text(), spec?.at("privateKey", "size")?.text()).joinToString(" ")
    val rows =
      listOfNotNull(
        notAfter?.let { row(R.string.label_not_after, it.toString()) },
        renewal?.let { row(R.string.label_renewal_time, it.toString()) },
        time(status?.at("notBefore"))?.let { row(R.string.label_not_before, it.toString()) },
        issuer?.let { row(R.string.label_issuer, "${it.kind}/${it.name}") },
        secret?.let { row(R.string.label_secret, it) },
        spec?.at("commonName")?.text()?.let { row(R.string.label_common_name, it) },
        spec?.at("duration")?.text()?.let { d -> row(R.string.label_duration, listOfNotNull(raw(d), spec.at("renewBefore")?.text()?.let { txt(R.string.intg_renewed_before_end, it) }).joined(" · ")) },
        key.takeIf { it.isNotEmpty() }?.let { row(R.string.label_key, it) },
        status?.at("revision")?.text()?.let { row(R.string.label_revision, it) },
        status?.at("failedIssuanceAttempts")?.text()?.takeIf { it != "0" }?.let { n ->
          row(R.string.label_failed_attempts, listOfNotNull(raw(n), time(status.at("lastFailureTime"))?.let { txt(R.string.intg_last, ago(it, now)) }).joined(" · "))
        },
      )
    val names = listOf("dnsNames", "ipAddresses", "uris", "emailAddresses").flatMap { k -> spec.list(k).mapNotNull { it.text() } }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_names),
      names.map { Entry(it) },
      headline =
        txt(
          when {
            expired -> R.string.state_expired
            !ready -> if (trouble == null) R.string.state_issuing else R.string.state_not_ready
            trouble != null -> R.string.state_expiring
            else -> R.string.state_ready
          }
        ),
      problem = trouble?.message,
      links = listOfNotNull(issuer?.let { txt(R.string.link_issuer) to it }, secret?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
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
        conf?.at("server")?.text()?.let { row(R.string.label_server, it) },
        conf?.at("email")?.text()?.let { row(R.string.label_email, it) },
        solvers.takeIf { it.isNotEmpty() }?.let { row(R.string.label_solvers, it.joinToString("\n")) },
        conf?.at("secretName")?.text()?.let { row(R.string.label_ca_secret, it) },
        conf?.at("path")?.text()?.let { row(R.string.label_path, it) },
        conf?.at("zone")?.text()?.let { row(R.string.label_zone, it) },
        obj.at("status", "acme", "uri")?.text()?.let { row(R.string.label_acme_account, it) },
      )
    // A ClusterIssuer keeps its secrets in the namespace cert-manager is set up with, which its object does not say.
    val links =
      if (ns == null) emptyList()
      else
        listOfNotNull(
          conf?.at("secretName")?.text()?.let { txt(R.string.link_ca) to Ref("Secret", ns, it) },
          conf?.at("privateKeySecretRef", "name")?.text()?.let { txt(R.string.link_account_key) to Ref("Secret", ns, it) },
        )
    return KindPage(
      listOf(stat(readiness(ok), R.string.stat_status, !ok), stat(type?.second ?: txt(R.string.state_unknown), R.string.stat_type)),
      rows,
      headline = readiness(ok),
      problem = if (ok) null else why(ready)?.let(::raw) ?: txt(R.string.intg_no_ready_condition),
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
        issuer?.let { row(R.string.label_issuer, "${it.kind}/${it.name}") },
        spec?.at("username")?.text()?.let { row(R.string.label_requested_by, it) },
        spec?.at("duration")?.text()?.let { row(R.string.label_duration, it) },
        spec.list("usages").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_usages, it.joinToString()) },
        spec?.at("isCA")?.text()?.takeIf { it == "true" }?.let { row(R.string.label_certificate_authority, txt(R.string.word_yes)) },
      )
    return KindPage(
      listOf(
        stat(txt(if (denied.isTrue()) R.string.state_denied else if (approved) R.string.state_approved else R.string.state_pending), R.string.stat_approval, denied.isTrue()),
        stat(if (issued) txt(R.string.state_issued) else ready?.at("reason")?.text()?.let(::raw) ?: txt(R.string.state_pending), R.string.stat_certificate, failed || denied.isTrue()),
      ),
      rows,
      headline =
        txt(
          when {
            denied.isTrue() -> R.string.state_denied
            failed -> R.string.state_failed
            issued -> R.string.state_issued
            approved -> R.string.intg_approved_not_issued
            else -> R.string.intg_waiting_for_approval
          }
        ),
      problem =
        when {
          denied.isTrue() -> why(denied)?.let(::raw) ?: txt(R.string.intg_request_denied)
          failed -> (if (invalid.isTrue()) why(invalid) else why(ready))?.let(::raw) ?: txt(R.string.intg_issuer_failed_request)
          else -> null
        },
      links = owners.map { txt(R.string.link_certificate) to Ref("Certificate", ns, it, CERT_MANAGER) } + listOfNotNull(issuer?.let { txt(R.string.link_issuer) to it }),
    )
  }

  private fun issuerRef(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    val kind = ref.at("kind")?.text() ?: "Issuer"
    return Ref(kind, ns.takeIf { kind != "ClusterIssuer" }, name, ref.at("group")?.text()?.ifEmpty { null } ?: CERT_MANAGER)
  }

  /** The kinds of authority an issuer asks, by the field of its spec; the names of products stay as they are. */
  private val ISSUER_TYPES = listOf("acme" to raw("ACME"), "ca" to raw("CA"), "selfSigned" to txt(R.string.intg_self_signed), "vault" to raw("Vault"), "venafi" to raw("Venafi"))

  private fun readiness(ready: Boolean): Txt = txt(if (ready) R.string.state_ready else R.string.state_not_ready)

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
    if (primary.isEmpty()) return Trouble(txt(R.string.state_no_primary) + phase?.let { ": $it" }.orEmpty(), failing = true)
    val target = status?.at("targetPrimary")?.text().orEmpty()
    // The operator writes "pending" as the target while it picks the replica to promote.
    if (target == "pending") return Trouble(txt(R.string.intg_primary_lost, primary), failing = true)
    if (target.isNotEmpty() && target != primary) return Trouble(txt(R.string.intg_primary_moving, primary, target), failing = false)
    val want = obj.at("spec").int("instances") ?: status.int("instances") ?: 0
    val ready = status.int("readyInstances") ?: 0
    if (ready < want) return Trouble(txt(R.string.intg_instances_ready, ready, want) + phase?.let { ": $it" }.orEmpty(), failing = ready == 0)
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
        stat("$ready/$want", R.string.stat_instances_ready, ready < want && !asleep),
        stat(primary?.let(::raw) ?: txt(R.string.word_none), R.string.stat_primary, primary == null && !asleep),
        when {
          backup != null -> stat(ago(backup, now), R.string.stat_last_backup, failedBackup != null && failedBackup.isAfter(backup))
          // The status only tells about backups to an object store set in the cluster itself.
          spec?.at("backup", "barmanObjectStore") != null -> stat(txt(R.string.word_never), R.string.stat_last_backup, true)
          else -> null
        },
      )
    val storage = listOfNotNull(spec?.at("storage", "size")?.text(), spec?.at("storage", "storageClass")?.text()).joinToString(" · ")
    val rows =
      listOfNotNull(
        status?.at("phase")?.text()?.let { p -> row(R.string.label_phase, p + status.at("phaseReason")?.text()?.let { " · $it" }.orEmpty()) },
        primary?.let { p -> row(R.string.label_current_primary, listOfNotNull(raw(p), time(status.at("currentPrimaryTimestamp"))?.let { txt(R.string.intg_since, ago(it, now)) }).joined(" · ")) },
        target?.takeIf { it != primary }?.let { row(R.string.label_target_primary, it) },
        backup?.let { row(R.string.label_last_successful_backup, it.toString()) },
        failedBackup?.let { row(R.string.label_last_failed_backup, it.toString()) },
        time(status?.at("firstRecoverabilityPoint"))?.let { row(R.string.label_recoverable_from, it.toString()) },
        archiving?.let { c -> row(R.string.label_wal_archiving, if (c.isTrue()) txt(R.string.intg_working) else txt(R.string.intg_failing) + why(c)?.let { " · $it" }.orEmpty()) },
        (status?.at("image")?.text() ?: spec?.at("imageName")?.text())?.let { row(R.string.label_image, it) },
        storage.takeIf { it.isNotEmpty() }?.let { row(R.string.label_storage, it) },
        status?.at("timelineID")?.text()?.let { row(R.string.label_timeline, it) },
      )
    val states = (status?.at("instancesStatus") as? JsonObject).orEmpty().flatMap { (state, names) -> (names as? JsonArray).orEmpty().mapNotNull { it.text() }.map { it to state } }.toMap()
    val instances = status.list("instanceNames").mapNotNull { it.text() }.ifEmpty { states.keys.sorted() }
    val entries =
      instances.map { name ->
        val state = states[name]
        Entry(
          name,
          listOfNotNull(txt(if (name == primary) R.string.stat_primary else R.string.intg_replica), state?.let(::raw)).joined(" · "),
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
      txt(R.string.list_instances),
      entries,
      headline =
        txt(
          when {
            asleep -> R.string.state_hibernated
            primary == null && trouble != null -> R.string.state_no_primary
            trouble != null -> R.string.state_degraded
            primary == null -> R.string.state_setting_up
            else -> R.string.state_healthy
          }
        ),
      problem = trouble?.message ?: archiving?.takeIf { !it.isTrue() }?.let { txt(R.string.intg_wal_archiving_failing) + why(it)?.let { w -> ": $w" }.orEmpty() },
      links =
        listOfNotNull(
          status?.at("writeService")?.text()?.let { txt(R.string.link_read_write) to Ref("Service", ns, it) },
          status?.at("readService")?.text()?.let { txt(R.string.link_read_only) to Ref("Service", ns, it) },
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
        stat(phase?.let(::raw) ?: txt(R.string.word_pending), R.string.stat_phase, failed),
        started?.let { stat(ObjectFacts.age(Duration.between(it, stopped ?: now)), if (stopped != null) R.string.stat_took else R.string.stat_running_for) },
        (status?.at("method")?.text() ?: obj.at("spec", "method")?.text())?.let { stat(it, R.string.stat_method) },
      )
    val rows =
      listOfNotNull(
        cluster?.let { row(R.string.label_cluster, it) },
        started?.let { row(R.string.label_started, ago(it, now) + " · $it") },
        stopped?.let { row(R.string.label_stopped, ago(it, now) + " · $it") },
        status?.at("destinationPath")?.text()?.let { row(R.string.label_destination, it) },
        (status?.at("backupId")?.text() ?: status?.at("backupName")?.text())?.let { row(R.string.label_backup_id, it) },
        wal.takeIf { it.isNotEmpty() }?.let { row(R.string.label_wal, it) },
        pod?.let { row(R.string.label_taken_from, it) },
        obj.at("spec", "target")?.text()?.let { row(R.string.label_target, it) },
      )
    return KindPage(
      stats,
      rows,
      headline = phase?.replaceFirstChar { it.uppercase() }?.let(::raw) ?: txt(R.string.state_pending),
      problem = if (failed) status?.at("error")?.text()?.let(::raw) ?: txt(R.string.intg_backup_failed) else null,
      links = listOfNotNull(cluster?.let { txt(R.string.link_cluster) to Ref("Cluster", ns, it, CNPG) }, pod?.let { txt(R.string.link_pod) to Ref("Pod", ns, it) }),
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
        val facts =
          listOfNotNull(
            l.at("hostname")?.text()?.let(::raw) ?: txt(R.string.intg_any_host),
            routes?.let { plural(R.plurals.intg_routes, it, it) },
            if (status == null) txt(R.string.intg_no_status) else null,
          ).joined(" · ")
        Listener(name, Entry("$name · ${l.at("protocol")?.text().orEmpty()} :${l.at("port")?.text().orEmpty()}", (listOf(facts) + unmet.orEmpty().map(::raw)).joined("\n"), ok = unmet?.isEmpty()), unmet.orEmpty())
      }
    val accepted = obj.condition("Accepted")
    val programmed = obj.condition("Programmed")
    val headline =
      when {
        accepted == null && programmed == null -> R.string.state_no_status
        !accepted.isTrue() -> R.string.state_not_accepted
        !programmed.isTrue() -> R.string.state_not_programmed
        else -> R.string.state_programmed
      }
    val broken = listeners.firstOrNull { it.entry.ok == false }
    val problem =
      when (headline) {
        R.string.state_no_status -> txt(R.string.intg_gateway_no_controller)
        R.string.state_not_accepted -> why(accepted)?.let(::raw) ?: txt(R.string.intg_gateway_not_accepted)
        R.string.state_not_programmed -> why(programmed)?.let(::raw) ?: txt(R.string.intg_gateway_not_programmed)
        else -> broken?.let { txt(R.string.intg_listener_problem, it.name, it.unmet.joinToString("\n")) }
      }
    val addresses = obj.list("status", "addresses").ifEmpty { obj.list("spec", "addresses") }.mapNotNull { it.at("value")?.text() }
    val secrets =
      obj.list("spec", "listeners").flatMap { it.list("tls", "certificateRefs") }
        .filter { (it.at("kind")?.text() ?: "Secret") == "Secret" }
        .mapNotNull { r -> r.at("name")?.text()?.let { Ref("Secret", r.at("namespace")?.text() ?: ns, it) } }
        .distinct()
    val ok = listeners.count { it.entry.ok == true }
    return KindPage(
      listOf(
        // A tile holds about nine characters: the long words stay in the headline.
        when (headline) {
          R.string.state_no_status -> stat(txt(R.string.word_none), R.string.stat_status, true)
          R.string.state_not_accepted -> stat(txt(R.string.word_no), R.string.stat_accepted, true)
          else -> stat(txt(if (headline == R.string.state_programmed) R.string.word_yes else R.string.word_no), R.string.stat_programmed, headline != R.string.state_programmed)
        },
        stat("$ok/${listeners.size}", R.string.stat_listeners_ready, ok < listeners.size),
        stat("$attached", R.string.stat_routes_attached),
      ),
      listOfNotNull(cls?.let { row(R.string.label_class, it) }, addresses.takeIf { it.isNotEmpty() }?.let { row(R.string.label_address, it.joinToString()) }),
      txt(R.string.list_listeners),
      listeners.map { it.entry },
      headline = txt(headline),
      problem = problem,
      links = listOfNotNull(cls?.let { txt(R.string.link_class) to Ref("GatewayClass", null, it, GATEWAY) }) + secrets.map { txt(R.string.link_tls) to it },
    )
  }

  /** A listener of a Gateway: its line in the list, and its conditions that are not as they should be. */
  private data class Listener(val name: String, val entry: Entry, val unmet: List<String>)

  /** A GatewayClass: whether its controller accepted it. */
  fun gatewayClass(obj: JsonObject): KindPage {
    val accepted = obj.condition("Accepted")
    val ok = accepted.isTrue()
    val parameters = obj.at("spec", "parametersRef")
    val rows =
      listOfNotNull(
        obj.at("spec", "controllerName")?.text()?.let { row(R.string.label_controller, it) },
        obj.at("spec", "description")?.text()?.let { row(R.string.label_description, it) },
        parameters?.at("name")?.text()?.let { row(R.string.label_parameters, "${parameters.at("kind")?.text().orEmpty()}/$it") },
        obj.condition("SupportedVersion")?.takeIf { !it.isTrue() }?.let { row(R.string.label_gateway_api_version, why(it)?.let(::raw) ?: txt(R.string.intg_not_supported)) },
      )
    val state = txt(if (ok) R.string.state_accepted else R.string.state_not_accepted)
    return KindPage(
      listOf(stat(state, R.string.stat_status, !ok)),
      rows,
      headline = state,
      problem = if (ok) null else why(accepted)?.let(::raw) ?: txt(R.string.intg_class_no_controller),
    )
  }

  /**
   * An HTTPRoute: hostnames, what each gateway said about it, and each rule to its backends.
   * A hostname opens in a browser on the scheme and port of the listener it attaches to, read
   * from [gateways], the Gateways it names as parents that could be read.
   */
  fun httpRoute(obj: JsonObject, gateways: List<JsonObject> = emptyList()): KindPage {
    val ns = obj.namespace()
    val hostnames = obj.list("spec", "hostnames").mapNotNull { it.text() }
    val listeners = obj.list("spec", "parentRefs").flatMap { ref -> gateways.filter { it.at("metadata", "name")?.text() == ref.at("name")?.text() && it.namespace() == (ref.at("namespace")?.text() ?: ns) }.flatMap { attached(ref, it) } }
    // Each parent as its name, what it reported in words, and whether that is all good.
    val parents =
      obj.list("status", "parents").map { p ->
        val name = listOfNotNull(p.at("parentRef", "name")?.text(), p.at("parentRef", "sectionName")?.text()).joinToString("/")
        val accepted = p.list("conditions").firstOrNull { it.at("type")?.text() == "Accepted" }
        val resolved = p.list("conditions").firstOrNull { it.at("type")?.text() == "ResolvedRefs" }
        when {
          !accepted.isTrue() -> Parent(name, txt(R.string.intg_parent_not_accepted) + why(accepted)?.let { " ($it)" }.orEmpty(), ok = false, accepted = false)
          resolved != null && !resolved.isTrue() -> Parent(name, txt(R.string.intg_parent_not_resolved) + why(resolved)?.let { " ($it)" }.orEmpty(), ok = false, accepted = true)
          else -> Parent(name, txt(if (resolved != null) R.string.intg_parent_resolved else R.string.intg_parent_accepted), ok = true, accepted = true)
        }
      }
    val asked = obj.list("spec", "parentRefs")
    val entries =
      obj.list("spec", "rules").flatMap { rule ->
        val match = rule.list("matches").joinToString(", ") { m -> listOfNotNull(m.at("method")?.text(), m.at("path", "value")?.text()).joinToString(" ") }.ifEmpty { "/" }
        rule.list("backendRefs").mapNotNull { b ->
          val name = b.at("name")?.text() ?: return@mapNotNull null
          val to = raw("→ $name${b.at("port")?.text()?.let { ":$it" }.orEmpty()}")
          Entry(match, listOfNotNull(to, b.at("weight")?.text()?.let { txt(R.string.intg_weight, it) }).joined(" · "), target = Ref(b.at("kind")?.text() ?: "Service", b.at("namespace")?.text() ?: ns, name, b.at("group")?.text()?.ifEmpty { null }))
        }
      }
    val refused = parents.firstOrNull { !it.ok }
    return KindPage(
      listOf(stat("${entries.size}", R.string.stat_backends), stat("${parents.count { it.ok }}/${parents.size.coerceAtLeast(asked.size)}", R.string.stat_gateways_ok, refused != null || parents.size < asked.size)),
      hostnames.map { row(R.string.label_hostname, it) } + parents.map { row(R.string.label_gateway, raw("${it.name}: ") + it.said) },
      txt(R.string.list_rules),
      entries,
      headline =
        txt(
          when {
            refused != null -> if (refused.accepted) R.string.state_backends_not_resolved else R.string.state_not_accepted
            parents.isEmpty() -> R.string.state_no_gateway
            else -> R.string.state_accepted
          }
        ),
      problem =
        when {
          refused != null -> raw("${refused.name}: ") + refused.said
          parents.isEmpty() && asked.isNotEmpty() -> txt(R.string.intg_route_no_gateway)
          else -> null
        },
      links =
        asked.mapNotNull { r ->
          val name = r.at("name")?.text() ?: return@mapNotNull null
          // An empty group is the core API (a Service as parent, in a mesh).
          txt(R.string.link_gateway) to Ref(r.at("kind")?.text() ?: "Gateway", r.at("namespace")?.text() ?: ns, name, (r.at("group")?.text() ?: GATEWAY).ifEmpty { null })
        },
      urls = hostnames.mapNotNull { h -> HostUrl.route(h, listeners)?.let { raw(h) to it } }.toMap(),
    )
  }

  /** The HTTP and HTTPS listeners of [gateway] a route attaches to with the parent reference [ref]: the one it names by section or port, else all. */
  private fun attached(ref: JsonElement, gateway: JsonObject): List<GatewayListener> {
    val section = ref.at("sectionName")?.text()
    val port = ref.int("port")
    return gateway.list("spec", "listeners").mapNotNull { l ->
      if (section != null && l.at("name")?.text() != section || port != null && l.int("port") != port) return@mapNotNull null
      val https =
        when (l.at("protocol")?.text()) {
          "HTTPS" -> true
          "HTTP" -> false
          else -> return@mapNotNull null
        }
      GatewayListener(l.int("port"), https, l.at("hostname")?.text())
    }
  }

  /** A gateway an HTTPRoute attaches to: what it [said] of the route, whether all of it is good, and whether it [accepted] the route. */
  private data class Parent(val name: String, val said: Txt, val ok: Boolean, val accepted: Boolean)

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
    val rows = mutableListOf<Pair<Txt, Txt>>()
    val links = mutableListOf<Pair<Txt, Ref>>()
    var listTitle: Txt? = null
    var entries = emptyList<Entry>()
    state?.let { stats += stat(operatorState(it), R.string.stat_status, failed) }
    spec?.at("image", "tag")?.text()?.let { rows += row(R.string.label_version, it) }
    // The operator names workloads "vmsingle-<name>", "vmselect-<name>" and so on, or with
    // spec.useLegacyNaming "<name>" and "<name>-vmselect".
    val legacy = spec?.at("useLegacyNaming")?.text() == "true"
    fun own(prefix: String) = if (legacy) name else "$prefix-$name"
    fun part(component: String) = if (legacy) "$name-$component" else "$component-$name"
    when (kind) {
      "VMSingle" -> {
        spec?.at("retentionPeriod")?.text()?.let { stats += stat(it, R.string.stat_retention) }
        val storage = spec?.at("storage")
        storage?.at("resources", "requests", "storage")?.text()?.let { size ->
          stats += stat(size, R.string.stat_storage)
          rows += row(R.string.label_storage, listOfNotNull(size, storage.at("storageClassName")?.text()).joinToString(" · "))
        }
        links += txt(R.string.link_deployment) to Ref("Deployment", ns, own("vmsingle"))
        links += txt(R.string.link_svc) to Ref("Service", ns, own("vmsingle"))
      }
      "VMCluster" -> {
        spec?.at("retentionPeriod")?.text()?.let { stats += stat(it, R.string.stat_retention) }
        spec?.at("replicationFactor")?.text()?.let { stats += stat(it, R.string.stat_replication_factor) }
        listTitle = txt(R.string.list_components)
        entries =
          listOf("vmstorage" to "StatefulSet", "vmselect" to "StatefulSet", "vminsert" to "Deployment").mapNotNull { (component, workload) ->
            val c = spec?.at(component) ?: return@mapNotNull null
            val replicas = c.int("replicaCount") ?: 1
            val size = c.at("storage", "volumeClaimTemplate", "spec", "resources", "requests", "storage")?.text()
            Entry(component, listOfNotNull(plural(R.plurals.intg_replicas, replicas, replicas), c.at("image", "tag")?.text()?.let(::raw), size?.let(::raw)).joined(" · "), target = Ref(workload, ns, part(component)))
          }
      }
      "VMAgent" -> {
        val shards = spec.int("shardCount")
        stats += stat("${spec.int("replicaCount") ?: 1}", if (shards != null) R.string.stat_replicas_per_shard else R.string.stat_replicas)
        val targets = spec.list("remoteWrite").mapNotNull { it.at("url")?.text() }
        stats += stat("${targets.size}", R.string.stat_remote_writes, targets.isEmpty())
        shards?.let { rows += row(R.string.label_shards, "$it") }
        spec?.at("scrapeInterval")?.text()?.let { rows += row(R.string.label_scrape_interval, it) }
        (spec?.at("externalLabels") as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { l -> rows += row(R.string.label_external_labels, l.entries.joinToString(", ") { (k, v) -> "$k=${v.text().orEmpty()}" }) }
        listTitle = txt(R.string.label_remote_write)
        entries = targets.map { Entry(it) }
        // Shards each get a workload of their own, named after their number.
        if (shards == null) {
          val workload = if (spec?.at("statefulMode")?.text() == "true") "StatefulSet" else if (spec?.at("daemonSetMode")?.text() == "true") "DaemonSet" else "Deployment"
          links += raw(workload.lowercase()) to Ref(workload, ns, own("vmagent"))
        }
      }
      "VMAlert" -> {
        stats += stat("${spec.int("replicaCount") ?: 1}", R.string.stat_replicas)
        spec?.at("evaluationInterval")?.text()?.let { stats += stat(it, R.string.stat_evaluation) }
        spec?.at("datasource", "url")?.text()?.let { rows += row(R.string.label_datasource, it) }
        (listOfNotNull(spec?.at("notifier", "url")?.text()) + spec.list("notifiers").mapNotNull { it.at("url")?.text() }).takeIf { it.isNotEmpty() }?.let { rows += row(R.string.label_notifiers, it.joinToString("\n")) }
        spec?.at("remoteWrite", "url")?.text()?.let { rows += row(R.string.label_remote_write, it) }
        spec?.at("remoteRead", "url")?.text()?.let { rows += row(R.string.label_remote_read, it) }
        links += txt(R.string.link_deployment) to Ref("Deployment", ns, own("vmalert"))
      }
    }
    return KindPage(
      stats,
      rows,
      listTitle,
      entries,
      headline = raw(state?.replaceFirstChar { it.uppercase() } ?: kind),
      problem = if (failed) status?.at("reason")?.text()?.let(::raw) ?: txt(R.string.intg_operator_failed) else null,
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
          rules.map { r ->
            r.at("alert")?.text()?.let { a -> listOfNotNull(raw(a), r.at("labels", "severity")?.text()?.let(::raw), r.at("for")?.text()?.let { txt(R.string.intg_rule_for, it) }).joined(" · ") }
              ?: txt(R.string.intg_rule_record, r.at("record")?.text().orEmpty())
          }
        Entry(
          g.at("name")?.text().orEmpty(),
          listOfNotNull(count(alerting, R.plurals.intg_alerts), count(rules.size - alerting, R.plurals.intg_records), g.at("interval")?.text()?.let { txt(R.string.intg_every, it) }).joined(" · "),
          lines = lines.takeIf { it.isNotEmpty() }?.joined("\n"),
        )
      }
    val state = obj.at("status", "updateStatus")?.text()
    val failed = state == "failed"
    return KindPage(
      listOfNotNull(state?.let { stat(operatorState(it), R.string.stat_status, failed) }, stat("${entries.size}", R.string.stat_groups), stat("$alerts", R.string.stat_alerts), stat("$records", R.string.stat_records)),
      listTitle = txt(R.string.list_groups),
      entries = entries,
      headline = (count(alerts + records, R.plurals.intg_rules) ?: txt(R.string.intg_no_rule)).let { rules -> count(entries.size, R.plurals.intg_groups)?.let { txt(R.string.intg_rules_in_groups, rules, it) } ?: rules },
      problem = if (failed) obj.at("status", "reason")?.text()?.let(::raw) ?: txt(R.string.intg_operator_failed) else null,
    )
  }

  /** "3 alerts", "1 record"; null for none. */
  private fun count(n: Int, @androidx.annotation.PluralsRes noun: Int): Txt? = if (n == 0) null else plural(noun, n, n)

  /** What an operator says of an object it applied, "operational" shortened to fit a tile. */
  private fun operatorState(state: String): Txt = if (state == "operational") txt(R.string.word_ok) else raw(state)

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
        stat(txt(if (headline == R.string.state_reconciling) R.string.word_busy else headline), R.string.stat_status, headline != R.string.state_ready),
        // The commit alone fits a tile; the branch is in the row below.
        applied?.let { stat(shortRevision(it).substringAfter('@'), R.string.stat_applied_revision, attempted != null && attempted != it) },
        (status?.at("inventory", "entries") as? JsonArray)?.let { stat("${it.size}", R.string.stat_objects) },
      )
    val rows =
      listOfNotNull(
        source?.let { row(R.string.label_source, "${it.kind}/${it.name}") },
        spec?.at("path")?.text()?.let { row(R.string.label_path, it) },
        applied?.let { row(R.string.label_applied_revision, it) },
        attempted?.takeIf { it != applied }?.let { row(R.string.label_attempted_revision, it) },
        spec?.at("interval")?.text()?.let { row(R.string.label_interval, it) },
        spec?.at("prune")?.text()?.let { row(R.string.label_prune, txt(if (it == "true") R.string.word_on else R.string.word_off)) },
        spec?.at("targetNamespace")?.text()?.let { row(R.string.label_target_namespace, it) },
        needs.takeIf { it.isNotEmpty() }?.let { n -> row(R.string.label_depends_on, n.joinToString { it.name }) },
      )
    return KindPage(stats, rows, headline = txt(headline), problem = problem, links = listOfNotNull(source?.let { txt(R.string.link_source) to it }) + needs.map { txt(R.string.link_depends_on) to it })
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
    val failures =
      listOf("installFailures" to R.string.intg_failures_install, "upgradeFailures" to R.string.intg_failures_upgrade, "failures" to R.string.intg_failures_reconcile)
        .mapNotNull { (k, what) -> status.int(k)?.takeIf { it > 0 }?.let { txt(what, it) } }
    val stats =
      listOfNotNull(
        stat(txt(if (headline == R.string.state_reconciling) R.string.word_busy else headline), R.string.stat_status, headline != R.string.state_ready),
        (version ?: attempted)?.let { stat(it, R.string.stat_chart_version, attempted != null && version != null && attempted != version) },
        current?.at("version")?.text()?.let { stat(it, R.string.stat_release_revision) },
      )
    val rows =
      listOfNotNull(
        (chart?.at("chart")?.text() ?: current?.at("chartName")?.text())?.let { c -> row(R.string.label_chart, c + chart?.at("version")?.text()?.let { " · $it" }.orEmpty()) },
        source?.let { row(R.string.label_source, "${it.kind}/${it.name}") },
        current?.at("name")?.text()?.let { n -> row(R.string.label_release, "${current.at("namespace")?.text()?.let { "$it/" }.orEmpty()}$n" + current.at("status")?.text()?.let { " · $it" }.orEmpty()) },
        current?.at("appVersion")?.text()?.let { row(R.string.label_app_version, it) },
        attempted?.takeIf { it != version }?.let { row(R.string.label_attempted_version, it) },
        spec?.at("interval")?.text()?.let { row(R.string.label_interval, it) },
        failures.takeIf { it.isNotEmpty() }?.let { row(R.string.label_failures, it.joined(", ")) },
      )
    val release = Helm.releaseOf(obj)?.let { (namespace, name) -> txt(R.string.link_helm_release) to Ref(Helm.KIND, namespace, name, Helm.GROUP) }
    return KindPage(stats, rows, headline = txt(headline), problem = problem, links = listOfNotNull(source?.let { txt(R.string.link_source) to it }, release))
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
      return if (Duration.between(since, now) > SUSPEND_GRACE) Trouble(txt(R.string.intg_suspended_for, ObjectFacts.age(Duration.between(since, now))), failing = false) else null
    }
    val ready = obj.condition("Ready")
    if (ready?.at("status")?.text() != "False" || settingUp(obj, now)) return null
    return Trouble(why(ready)?.let(::raw) ?: txt(R.string.state_not_ready), failing = true)
  }

  /** What a Flux object is doing in a word (the string that says it), and what is wrong when it is not Ready. */
  private fun fluxState(obj: JsonObject): Pair<Int, Txt?> {
    val ready = obj.condition("Ready")
    return when {
      obj.at("spec", "suspend")?.text() == "true" -> R.string.state_suspended to null
      ready.isTrue() -> R.string.state_ready to null
      ready == null || ready.at("status")?.text() == "Unknown" -> R.string.state_reconciling to null
      else -> R.string.state_not_ready to (why(ready)?.let(::raw) ?: txt(R.string.intg_no_reason))
    }
  }

  private fun fluxSource(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    return Ref(ref.at("kind")?.text() ?: return null, ref.at("namespace")?.text() ?: ns, name, FLUX_SOURCE)
  }

  // Cluster Autoscaler's kinds

  /**
   * A ProvisioningRequest: whether Cluster Autoscaler took it and made room for its pods, and
   * the pod sets it asks room for, each with its PodTemplate.
   */
  fun provisioningRequest(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val failed = obj.condition("Failed").isTrue()
    val provisioned = obj.condition("Provisioned").isTrue()
    val accepted = obj.condition("Accepted").isTrue()
    val expired = obj.condition("BookingExpired").isTrue()
    val revoked = obj.condition("CapacityRevoked").isTrue()
    val sets = obj.list("spec", "podSets")
    val pods = sets.sumOf { it.int("count") ?: 0 }
    val headline =
      when {
        failed -> R.string.state_failed
        revoked -> R.string.pr_state_revoked
        expired -> R.string.pr_state_expired
        provisioned -> R.string.pr_state_provisioned
        accepted -> R.string.state_accepted
        else -> R.string.state_pending
      }
    return KindPage(
      listOf(stat("$pods", R.string.stat_pods), stat(txt(headline), R.string.stat_status, failed || revoked)),
      listOfNotNull(obj.at("spec", "provisioningClassName")?.text()?.let { row(R.string.label_class, it) }),
      txt(R.string.list_pod_sets),
      sets.mapNotNull { set ->
        val template = set.at("podTemplateRef", "name")?.text() ?: return@mapNotNull null
        Entry(template, plural(R.plurals.intg_pods, set.int("count") ?: 0, set.int("count") ?: 0), target = Ref("PodTemplate", ns, template))
      },
      headline = txt(headline),
      problem = when {
        failed -> why(obj.condition("Failed"))?.let(::raw) ?: txt(R.string.state_failed)
        revoked -> why(obj.condition("CapacityRevoked"))?.let(::raw)
        else -> null
      },
    )
  }

  /** A CapacityBuffer: how many spare pods' worth of room it keeps against how many it holds, and what it sizes them on. */
  fun capacityBuffer(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val want = spec.int("replicas")
    val held = obj.at("status").int("replicas")
    val unmet = obj.list("status", "conditions").firstOrNull { it.at("status")?.text() == "False" }
    val template = (obj.at("status", "podTemplateRef", "name") ?: spec?.at("podTemplateRef", "name"))?.text()
    val scalable = spec?.at("scalableRef")?.let { r -> r.at("name")?.text()?.let { Ref(r.at("kind")?.text() ?: return@let null, ns, it, r.at("apiGroup")?.text()?.ifEmpty { null }?.takeIf { g -> g != "apps" }) } }
    return KindPage(
      listOfNotNull(held?.let { h -> stat(if (want != null) "$h/$want" else "$h", R.string.stat_replicas, want != null && h < want) }),
      listOfNotNull(
        spec?.at("percentage")?.text()?.let { row(R.string.label_percentage, "$it %") },
        (obj.at("status", "provisioningStrategy") ?: spec?.at("provisioningStrategy"))?.text()?.let { row(R.string.label_strategy, it) },
      ),
      headline = txt(if (unmet == null) R.string.state_ready else R.string.state_not_ready),
      problem = unmet?.let { c -> raw(listOfNotNull(c.at("type")?.text(), why(c)).joinToString(": ")) },
      links = listOfNotNull(template?.let { txt(R.string.link_pod_template) to Ref("PodTemplate", ns, it) }, scalable?.let { raw(it.kind.lowercase()) to it }),
    )
  }

  /** `main@sha1:4be1a7f0c2d9` as `main@4be1a7f`; a version or a tag stays as it is. */
  fun shortRevision(revision: String): String {
    if (':' !in revision) return revision
    val digest = revision.substringAfterLast(':').take(7)
    return revision.substringBefore('@', "").let { if (it.isEmpty()) digest else "$it@$digest" }
  }

  // Reading JSON

  private fun settingUp(obj: JsonObject, now: Instant): Boolean = time(obj.at("metadata", "creationTimestamp"))?.let { Duration.between(it, now) < SETUP_GRACE } ?: false

  private fun ago(then: Instant, now: Instant): Txt = ObjectFacts.ago(then, now)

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
