package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Made
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.VolumeSizes.larger
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.annotationsPatch
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.growable
import casa.nerds.lookout.kube.lock
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.kube.version
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The changes Lookout asks of CloudNativePG, each as its kubectl plugin makes it where it does. */
object CloudNativePgWrites {

  /** A rolling restart of the Cluster at [path]; under a [supervised] update the operator leaves the primary until a person switches it. */
  data class Restart(val path: String, override val namespace: String, override val name: String, val supervised: Boolean = false) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val movesPods
      get() = true

    override val label
      get() = R.string.write_restart

    override val title
      get() = R.string.write_restart_title

    override val done
      get() = R.string.write_restart_done

    override val effect
      get() = if (supervised) R.string.write_database_restart_supervised_effect else R.string.write_database_restart_effect

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, restart(Instant.now()))
  }

  /** A switchover of the Cluster at [path] from [primary] to [instance], one of [candidates]. */
  data class Promote(val path: String, override val namespace: String, override val name: String, val primary: String, val candidates: List<String>, val instance: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val movesPods
      get() = true

    override val label
      get() = R.string.write_promote

    override val title
      get() = R.string.write_promote_title

    override val done
      get() = R.string.write_promote_done

    override val effect
      get() = R.string.write_promote_effect

    override val parts
      get() = listOf(WritePart.Risk(R.string.write_promote_risk), WritePart.Pick(txt(R.string.write_promote_pick, primary), candidates, instance) { copy(instance = it) })

    // Written to the object's status, which its operator keeps behind the status subresource.
    override val admission
      get() = AdmissionOp("UPDATE", "status")

    override suspend fun send(api: WriteApi): Sent {
      val body = promote(api.get(path), instance, Instant.now())
      val lags = CloudNativePgReplication.read(namespace, primary, api::get)
      return api.patch("$path/status", body).copy(caution = CloudNativePgReplication.caution(instance, lags))
    }
  }

  /** A volume each instance has: the [field] of the Cluster's spec that sizes it, and what the name of its claim adds to the instance's ([claim]). */
  enum class Volume(val field: String, val claim: String) {
    DATA("storage", ""),
    WAL("walStorage", "-wal"),
  }

  /**
   * More room, [to], for the [volume] of every instance of the Cluster at [path], [sizes] being
   * what it asks for now. The operator sizes each claim after its Cluster: a claim grown alone
   * leaves the others, and those of the instances to come, as they are.
   */
  data class Grow(
    val path: String,
    override val namespace: String,
    override val name: String,
    val sizes: Map<Volume, String>,
    val volume: Volume = sizes.keys.first(),
    val to: String = larger(sizes.getValue(volume)).first(),
  ) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val label
      get() = R.string.write_grow

    override val title
      get() = R.string.write_grow_title

    override val done
      get() = R.string.write_grow_done

    override val effect
      get() = R.string.write_cnpg_grow_effect

    override val heldInGit
      get() = true

    override val parts
      get() =
        listOfNotNull(
          if (sizes.size > 1) WritePart.Pick(txt(R.string.write_grow_volume), sizes.keys.map { it.field }, volume.field) { field -> Grow(path, namespace, name, sizes, sizes.keys.first { it.field == field }) } else null,
          WritePart.Pick(txt(R.string.write_grow_size, sizes.getValue(volume)), larger(sizes.getValue(volume)), to) { copy(to = it) },
        )

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent {
      val current = api.get(path)
      val body = grow(current, volume, to)
      val caution = growable(api, current, volume)
      return api.patch(path, body).copy(caution = caution)
    }
  }

  /** The Backup [backup], made now of the Cluster [name] as `kubectl cnpg backup` makes one: the way its schedule does, else the way the Cluster is set for. */
  data class BackupNow(override val namespace: String, override val name: String, val backup: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val label
      get() = R.string.write_velero_backup_now

    override val title
      get() = R.string.write_velero_backup_now_title

    override val done
      get() = R.string.write_velero_backup_now_done

    override val effect
      get() = R.string.write_cnpg_backup_now_effect

    override val parts
      get() = listOf(WritePart.Names(txt(R.string.write_velero_backup_name, backup)))

    override val made
      get() = Made(ObjectKey("Backup", namespace, backup, CloudNativePgPages.GROUP), R.string.write_velero_backup_created, R.string.write_open_backup)

    override fun askedAt(now: Instant) = copy(backup = VeleroWrites.timestamped(name, now))

    override suspend fun send(api: WriteApi): Sent {
      val version = api.version(CloudNativePgPages.GROUP, "Backup")
      val base = "/apis/${CloudNativePgPages.GROUP}/$version"
      val cluster = api.get(KubeClient.collection(base, "clusters", namespace) + "/" + name)
      val schedules =
        try {
          IntegrationReads.items(api.get(KubeClient.collection(base, CloudNativePgBackups.SCHEDULES, namespace)))
        } catch (_: KubeApiException) {
          emptyList()
        }
      return api.create(KubeClient.collection(base, CloudNativePgBackups.BACKUPS, namespace), backup(cluster, CloudNativePgBackups.schedulesOf(cluster, schedules), backup, version))
    }
  }

  /** The end of the fence of [fenced], instances of the Cluster at [path] where a person stopped PostgreSQL. */
  data class LiftFence(val path: String, override val namespace: String, override val name: String, val fenced: List<String>) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val movesPods
      get() = true

    override val label
      get() = R.string.write_lift_fence

    override val title
      get() = R.string.write_lift_fence_title

    override val done
      get() = R.string.write_lift_fence_done

    override val effect
      get() = R.string.write_lift_fence_effect

    override val parts
      get() = listOf(WritePart.Names(txt(R.string.write_lift_fence_names, fenced.joinToString())))

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, liftFence(api.get(path), fenced))
  }

  /** Suspends the ScheduledBackup at [path], or resumes it. */
  data class SuspendSchedule(val path: String, override val namespace: String, override val name: String, val suspend: Boolean) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val label
      get() = if (suspend) R.string.write_flux_suspend else R.string.write_flux_resume

    override val title
      get() = if (suspend) R.string.write_suspend_title else R.string.write_resume_title

    override val done
      get() = if (suspend) R.string.write_suspend_done else R.string.write_resume_done

    /** Of a run missed while it was suspended, its operator makes up one, at once. */
    override val effect
      get() = if (suspend) R.string.write_cnpg_suspend_effect else R.string.write_cnpg_resume_effect

    override val heldInGit
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, suspendSchedule(suspend))
  }

  /** What a person can do to the ScheduledBackup [obj] served at [path]. */
  fun scheduleActions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    return listOf(SuspendSchedule(path, namespace, name, suspend = !CloudNativePgBackups.suspended(obj)))
  }

  fun suspendSchedule(suspend: Boolean): String = buildJsonObject { putJsonObject("spec") { put("suspend", suspend) } }.toString()

  /** What a person can do to the Cluster [obj] served at [path], given its state. */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    if (obj.text("metadata", "annotations", "cnpg.io/hibernation") == "on") return emptyList()
    val primary = obj.text("status", "currentPrimary").orEmpty()
    val settled = primary.isNotEmpty() && obj.text("status", "targetPrimary") == primary
    // No other change of primary may be under way.
    val candidates = if (settled) ready(obj) - primary else emptyList()
    val fenced = CloudNativePgPages.fencedByHand(obj)
    val sizes = Volume.entries.mapNotNull { v -> obj.text("spec", v.field, "size")?.takeIf { larger(it).isNotEmpty() }?.let { v to it } }.toMap()
    return listOfNotNull(
      Restart(path, namespace, name, supervised = obj.text("spec", "primaryUpdateStrategy") == "supervised"),
      candidates.firstOrNull()?.let { Promote(path, namespace, name, primary, candidates, it) },
      if (fenced.isEmpty()) null else LiftFence(path, namespace, name, fenced),
      // A schedule may back it up by a way its own fields do not tell: one that succeeded shows there is one.
      if (CloudNativePgBackups.way(obj) == null && obj.condition("LastBackupSucceeded")?.isTrue() != true) null else BackupNow(namespace, name, backup = ""),
      if (sizes.isEmpty()) null else Grow(path, namespace, name, sizes),
    )
  }

  /**
   * The Backup [name] of [cluster] at [version], made as the one of [schedules] that ran last
   * makes its own, those that are not suspended first; without any, by the [way][CloudNativePgBackups.way] it is set for.
   */
  fun backup(cluster: JsonObject, schedules: List<JsonObject>, name: String, version: String): String {
    val schedule = schedules.maxWithOrNull(compareBy({ !CloudNativePgBackups.suspended(it) }, { it.text("status", "lastScheduleTime").orEmpty() }))
    val how = (schedule?.at("spec") as? JsonObject)?.filterKeys { it in HOW } ?: CloudNativePgBackups.way(cluster)
    checkTxt(how != null) { txt(R.string.write_cnpg_backup_no_way) }
    val clusterName = cluster.text("metadata", "name").orEmpty()
    return buildJsonObject {
      put("apiVersion", "${CloudNativePgPages.GROUP}/$version")
      put("kind", "Backup")
      putJsonObject("metadata") {
        put("name", name)
        cluster.text("metadata", "namespace")?.let { put("namespace", it) }
        putJsonObject("labels") { put(CloudNativePgBackups.CLUSTER_LABEL, clusterName) }
      }
      putJsonObject("spec") {
        putJsonObject("cluster") { put("name", clusterName) }
        how.orEmpty().forEach { (field, value) -> put(field, value) }
      }
    }.toString()
  }

  /** The fields a ScheduledBackup hands to each Backup it makes. */
  private val HOW = setOf("target", "method", "pluginConfiguration", "online", "onlineConfiguration")

  /** Asks for [to] as the size of the [volume]s of [current], the Cluster as it is now; refused as its operator refuses or ignores it. */
  fun grow(current: JsonObject, volume: Volume, to: String): String {
    val size = current.text("spec", volume.field, "size").orEmpty()
    checkTxt((ContainerResources.quantity(to) ?: 0.0) > (ContainerResources.quantity(size) ?: 0.0)) { txt(R.string.write_cnpg_grow_has, size) }
    checkTxt(current.text("spec", volume.field, "resizeInUseVolumes") != "false") { txt(R.string.write_cnpg_grow_kept) }
    return buildJsonObject {
      lock(current)
      putJsonObject("spec") { putJsonObject(volume.field) { put("size", to) } }
    }.toString()
  }

  /**
   * Refuses more room for the [volume]s of [cluster] when their StorageClass gives none: the
   * operator would ask in vain. Gives what to say when these credentials cannot read it.
   */
  private suspend fun growable(api: WriteApi, cluster: JsonObject, volume: Volume): Txt? {
    val primary = cluster.text("status", "currentPrimary")
    val claim =
      try {
        primary?.let { api.get("/api/v1/namespaces/${cluster.text("metadata", "namespace")}/persistentvolumeclaims/$it${volume.claim}") }
      } catch (_: KubeApiException) {
        null
      }
    return api.growable(claim?.text("spec", "storageClassName"))
  }

  /** What `kubectl cnpg restart` sends: the operator restarts the instances one by one, the primary last. */
  fun restart(now: Instant): String = annotationsPatch("kubectl.kubernetes.io/restartedAt" to now.truncatedTo(ChronoUnit.SECONDS).toString())

  /**
   * The instances of the Cluster [obj] that can be its primary: the operator stops the primary as
   * soon as another is asked for, so one that cannot take over at once leaves the cluster without any.
   */
  private fun ready(obj: JsonObject): List<String> =
    (obj.at("status", "instancesStatus", "healthy") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } - CloudNativePgPages.fenced(obj).toSet() - CloudNativePgPages.diverged(obj)

  /**
   * What `kubectl cnpg promote` writes to the status of [current], the Cluster as it is now: the
   * operator then switches the primary over to [instance].
   */
  fun promote(current: JsonObject, instance: String, now: Instant): String {
    val primary = current.text("status", "currentPrimary")
    checkTxt(primary != instance) { txt(R.string.write_cnpg_already_primary, instance) }
    checkTxt(current.text("status", "targetPrimary") == primary) { txt(R.string.write_cnpg_primary_changing) }
    checkTxt(instance in ready(current)) { txt(R.string.write_cnpg_not_ready, instance) }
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

  /** What `kubectl cnpg fencing off` sends of [current], the Cluster as it is now; refused when others than [fenced] are. Those the operator fenced stay so. */
  fun liftFence(current: JsonObject, fenced: List<String>): String {
    checkTxt(CloudNativePgPages.fencedByHand(current) == fenced) { txt(R.string.write_lift_fence_changed) }
    val kept = (CloudNativePgPages.fenced(current) - fenced.toSet()).map(::JsonPrimitive)
    return buildJsonObject {
      putJsonObject("metadata") {
        current.text("metadata", "resourceVersion")?.let { put("resourceVersion", it) }
        putJsonObject("annotations") { put(CloudNativePgPages.FENCED, if (kept.isEmpty()) JsonNull else JsonPrimitive(JsonArray(kept).toString())) }
      }
    }.toString()
  }

  /** The time format CloudNativePG writes its timestamps in. */
  private val MICROS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC)
}
