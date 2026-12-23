package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Crossplane
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.SyncWindow
import casa.nerds.lookout.integrations.SyncWindows
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.checkTxt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The changes Lookout makes to objects of integrations, each as the patch its own tool sends:
 * the Argo CD server, and the flux, cmctl and kubectl-cnpg command lines. Bodies are built here,
 * apart from the sending, so they can be read and tested.
 */
object IntegrationWrites {

  /** An Argo CD Application at [version], the one [KnownVersions] picks for the cluster. */
  fun argoPath(version: String, namespace: String, name: String) = "/apis/${KnownVersions.ARGO}/$version/namespaces/$namespace/applications/$name"

  /** What a person can do to the object of [kind] in [group] served at [path], given its state. */
  fun actions(group: String, kind: String, obj: JsonObject, path: String): List<WriteAction> {
    // Kopiur has a kind of the cluster's scope, the ClusterRepository.
    if (group == KopiurPages.GROUP) return KopiurWrites.actions(kind, obj, path)
    // Crossplane's composites and managed resources are told by their shape, and some are of the cluster's scope.
    if (Crossplane.isComposite(obj) || Crossplane.isManaged(obj)) {
      return listOfNotNull(obj.text("metadata", "name")?.let { WriteAction.CrossplanePause(path, obj.text("metadata", "namespace").orEmpty(), it, pause = !Crossplane.paused(obj)) })
    }
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    return when (group to kind) {
      IntegrationPages.FLUX_KUSTOMIZE to "Kustomization", IntegrationPages.FLUX_HELM to "HelmRelease" -> {
        val suspended = obj.text("spec", "suspend") == "true"
        // A suspended object ignores a reconcile request: resuming it is what reconciles it.
        listOfNotNull(
          if (suspended) null else WriteAction.FluxReconcile(path, namespace, name, helm = kind == "HelmRelease"),
          WriteAction.FluxSuspend(path, namespace, name, suspend = !suspended),
        )
      }
      KnownVersions.ARGO to "Application" -> {
        val app = runCatching { KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), obj) }.getOrNull() ?: return emptyList()
        // An app with several sources has a revision per source: Argo CD takes each source's own.
        val revision = if (app.spec.sources.isEmpty()) app.spec.source?.targetRevision else null
        // While an operation runs no other can start: the one change left is to stop it.
        val main = if (app.busy) WriteAction.ArgoTerminate(namespace, name) else WriteAction.ArgoSync(namespace, name, revision, app.spec.syncPolicy?.syncOptions.orEmpty())
        listOf(main, WriteAction.ArgoRefresh(namespace, name, hard = false), WriteAction.ArgoRefresh(namespace, name, hard = true))
      }
      IntegrationPages.CERT_MANAGER to "Certificate" -> listOf(WriteAction.RenewCertificate(path, namespace, name))
      IntegrationPages.CNPG to "Cluster" -> {
        if (obj.text("metadata", "annotations", "cnpg.io/hibernation") == "on") return emptyList()
        val primary = obj.text("status", "currentPrimary").orEmpty()
        val settled = primary.isNotEmpty() && obj.text("status", "targetPrimary") == primary
        val healthy = (obj.at("status", "instancesStatus", "healthy") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        // Only a healthy replica can take over, and only while no other change of primary is under way.
        val candidates = if (settled) healthy - primary else emptyList()
        listOfNotNull(
          WriteAction.DatabaseRestart(path, namespace, name),
          candidates.firstOrNull()?.let { WriteAction.DatabasePromote(path, namespace, name, primary, candidates, it) },
        )
      }
      else -> if (group == VeleroPages.GROUP) VeleroWrites.actions(kind, obj, path) else emptyList()
    }
  }

  /** What the Argo CD UI sends for Refresh: the controller compares again and removes the annotation. */
  fun argoRefresh(hard: Boolean): String = annotations("argocd.argoproj.io/refresh" to if (hard) "hard" else "normal")

  /**
   * The operation the Argo CD server writes for `argocd app sync`, on [current], the Application
   * as it is now: refused while another operation is on it, as the server does.
   */
  fun argoSync(action: WriteAction.ArgoSync, current: JsonObject): String {
    checkTxt(current["operation"] == null) { txt(R.string.write_argo_operation_running) }
    val options = (action.appOptions + listOfNotNull(if (action.outOfSyncOnly) "ApplyOutOfSyncOnly=true" else null)).distinct()
    return buildJsonObject {
      lock(current)
      putJsonObject("operation") {
        putJsonObject("initiatedBy") { put("username", "lookout") }
        putJsonObject("sync") {
          action.revision?.let { put("revision", it) }
          if (action.prune) put("prune", true)
          if (action.preview) put("dryRun", true)
          putJsonObject("syncStrategy") { putJsonObject("hook") { if (action.force) put("force", true) } }
          if (options.isNotEmpty()) put("syncOptions", JsonArray(options.map { JsonPrimitive(it) }))
        }
      }
    }.toString()
  }

  /**
   * The operation the Argo CD server writes for `argocd app rollback`, on [current], the
   * Application as it is now: a sync to the revision and source of the history entry, applied
   * without hooks, with the app's own sync options. Refused as the server refuses it: while
   * auto-sync is on (it would undo the rollback), while another operation is on the app, and
   * for an entry that kept no source.
   */
  fun argoRollback(action: WriteAction.ArgoRollback, current: JsonObject): String {
    val automated = current.at("spec", "syncPolicy", "automated") as? JsonObject
    checkTxt(automated == null || automated.text("enabled") == "false") { txt(R.string.write_argo_rollback_auto_sync) }
    checkTxt(current["operation"] == null) { txt(R.string.write_argo_operation_running) }
    val entry = (current.at("status", "history") as? JsonArray).orEmpty().firstOrNull { it.text("id") == action.id.toString() } as? JsonObject
    if (entry == null) refuse(txt(R.string.write_argo_no_deployment, action.id))
    val source = entry["source"] as? JsonObject
    val sources = (entry["sources"] as? JsonArray).orEmpty()
    checkTxt(source != null || sources.isNotEmpty()) { txt(R.string.write_argo_no_source) }
    val options = (current.at("spec", "syncPolicy", "syncOptions") as? JsonArray).orEmpty()
    return buildJsonObject {
      lock(current)
      putJsonObject("operation") {
        putJsonObject("initiatedBy") { put("username", "lookout") }
        putJsonObject("sync") {
          if (sources.isEmpty()) {
            entry.text("revision")?.let { put("revision", it) }
            source?.let { put("source", it) }
          } else {
            entry["revisions"]?.let { put("revisions", it) }
            put("sources", JsonArray(sources))
          }
          if (action.prune) put("prune", true)
          if (action.preview) put("dryRun", true)
          putJsonObject("syncStrategy") { putJsonObject("apply") {} }
          if (options.isNotEmpty()) put("syncOptions", JsonArray(options))
        }
      }
    }.toString()
  }

  /**
   * Refuses a sync or a rollback of [current], the Application as it is now, while the sync windows of its [project]
   * let no manual sync through, as the Argo CD server does. The controller, which reads the operation written here,
   * would keep it running instead and apply it by itself once the windows allow it.
   */
  fun argoWindow(current: JsonObject, project: JsonObject, now: Instant) {
    val app = KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), current)
    val block = SyncWindows.block(SyncWindow.of(project), app, now) ?: return
    val why = if (block.unreadable) R.string.write_argo_window_unreadable else if (block.byDeny) R.string.write_argo_window_deny else R.string.write_argo_window_outside
    checkTxt(block.manual) { txt(why, project.text("metadata", "name").orEmpty()) }
  }

  /** The project of [current], an Application: an app that names none is in Argo CD's own, `default`. */
  fun argoProject(current: JsonObject): String = current.text("spec", "project")?.ifEmpty { null } ?: "default"

  /** What `argocd app terminate-op` makes the server write: the running operation's phase set to Terminating. */
  fun argoTerminate(current: JsonObject): String {
    checkTxt(current["operation"] != null && current.at("status", "operationState") != null) { txt(R.string.write_argo_no_operation) }
    return buildJsonObject {
      lock(current)
      putJsonObject("status") { putJsonObject("operationState") { put("phase", "Terminating") } }
    }.toString()
  }

  /** What `flux reconcile` sends; [force] adds the HelmRelease force request, which must carry the same time. */
  fun fluxReconcile(force: Boolean, now: Instant): String =
    annotations(*listOfNotNull("reconcile.fluxcd.io/requestedAt" to now.toString(), if (force) "reconcile.fluxcd.io/forceAt" to now.toString() else null).toTypedArray())

  /** The annotation Crossplane reads before it acts on an object; a merge patch removes it with a null. */
  fun crossplanePause(pause: Boolean): String =
    buildJsonObject { putJsonObject("metadata") { putJsonObject("annotations") { put(Crossplane.PAUSED, if (pause) JsonPrimitive("true") else JsonNull) } } }.toString()

  /** What `flux suspend` and `flux resume` change. */
  fun fluxSuspend(suspend: Boolean): String = buildJsonObject { putJsonObject("spec") { put("suspend", suspend) } }.toString()

  /** What `kubectl cnpg restart` sends: the operator restarts the instances one by one, the primary last. */
  fun databaseRestart(now: Instant): String = annotations("kubectl.kubernetes.io/restartedAt" to now.truncatedTo(ChronoUnit.SECONDS).toString())

  /**
   * What `cmctl renew` writes to the status of [current], the Certificate as it is now: an
   * Issuing condition, which cert-manager answers by issuing again. A JSON merge patch replaces
   * the whole list, so the other conditions are sent back as they are.
   */
  fun renewCertificate(current: JsonObject, now: Instant): String {
    val conditions = (current.at("status", "conditions") as? JsonArray).orEmpty()
    val issuing = conditions.firstOrNull { (it as? JsonObject)?.text("type") == "Issuing" } as? JsonObject
    val condition = buildJsonObject {
      put("type", "Issuing")
      put("status", "True")
      put("reason", "ManuallyTriggered")
      put("message", "Certificate re-issuance manually triggered")
      // The time the status last changed: kept when the condition was True already.
      put("lastTransitionTime", issuing?.takeIf { it.text("status") == "True" }?.text("lastTransitionTime") ?: now.truncatedTo(ChronoUnit.SECONDS).toString())
      current.at("metadata", "generation")?.let { put("observedGeneration", it) }
    }
    return buildJsonObject {
      lock(current)
      putJsonObject("status") { put("conditions", JsonArray(conditions.filter { it !== issuing } + condition)) }
    }.toString()
  }

  /**
   * What `kubectl cnpg promote` writes to the status of [current], the Cluster as it is now: the
   * operator then switches the primary over to [instance].
   */
  fun databasePromote(current: JsonObject, instance: String, now: Instant): String {
    val primary = current.text("status", "currentPrimary")
    checkTxt(primary != instance) { txt(R.string.write_cnpg_already_primary, instance) }
    checkTxt(current.text("status", "targetPrimary") == primary) { txt(R.string.write_cnpg_primary_changing) }
    return buildJsonObject {
      lock(current)
      putJsonObject("status") {
        put("targetPrimary", instance)
        put("targetPrimaryTimestamp", MICROS.format(now))
        put("phase", "Switchover in progress")
        put("phaseReason", "Switching over to $instance")
      }
    }.toString()
  }

  /** The time format CloudNativePG writes its timestamps in. */
  private val MICROS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC)

  private fun annotations(vararg pairs: Pair<String, String>): String =
    buildJsonObject { putJsonObject("metadata") { putJsonObject("annotations") { pairs.forEach { (k, v) -> put(k, v) } } } }.toString()

  /** Makes the patch apply only to the version of the object it was built from. */
  private fun JsonObjectBuilder.lock(current: JsonObject) {
    current.text("metadata", "resourceVersion")?.let { version -> putJsonObject("metadata") { put("resourceVersion", version) } }
  }

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.contentOrNull
}
