package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Who a container runs as, what it may do on its machine and where its files come from, by the spec of its pod. */
object ContainerSetup {
  /** The most mounts listed: the YAML has them all. */
  private const val MOUNTS = 8

  /** Where every pod finds the token of its ServiceAccount, unless it asks for none. */
  private const val TOKEN = "/var/run/secrets/kubernetes.io/serviceaccount"

  /** The sources whose files a container never writes: nothing to say of a mount of one. */
  private val NEVER_WRITTEN = setOf("configMap", "secret", "projected", "downwardAPI", "image")

  /** What the [container] of [podSpec] sets, a row each; what it leaves to its image or to the defaults of Kubernetes has none. */
  fun rows(container: JsonElement?, podSpec: JsonElement?): List<Pair<Txt, Txt>> =
    listOfNotNull(
      user(container, podSpec)?.let { row(R.string.label_runs_as, it) },
      privileges(container)?.let { row(R.string.label_privileges, it) },
      mounts(container, podSpec)?.let { row(R.string.machine_mounts, it) },
    )

  /** The user and the group, and whether the pod has users of its own: what the container sets wins over what its pod sets. */
  private fun user(container: JsonElement?, podSpec: JsonElement?): Txt? {
    fun set(field: String) = container.text("securityContext", field) ?: podSpec.text("securityContext", field)
    val user = set("runAsUser")
    val who =
      when {
        user == "0" -> raw("root")
        user != null -> txt(R.string.runs_as_user, user)
        set("runAsNonRoot") == "true" -> txt(R.string.runs_as_not_root)
        else -> null
      }
    // Its users are then nobody on the machine, root included.
    val apart = if (podSpec.text("hostUsers") == "false") txt(R.string.runs_as_own_users) else null
    return joined(" · ", who, set("runAsGroup")?.let { txt(R.string.runs_as_group, it) }, apart)
  }

  private fun privileges(container: JsonElement?): Txt? {
    val context = container.at("securityContext")
    val added = context.words("capabilities", "add")
    val dropsAll = context.words("capabilities", "drop").any { it.equals("ALL", ignoreCase = true) }
    val rights =
      when {
        // Every capability, whatever the lists say.
        context.text("privileged") == "true" -> raw("privileged")
        added.isNotEmpty() -> txt(if (dropsAll) R.string.privileges_only else R.string.privileges_added, added.joinToString(", "))
        dropsAll -> txt(R.string.privileges_none)
        else -> null
      }
    return joined(" · ", rights, if (context.text("readOnlyRootFilesystem") == "true") txt(R.string.privileges_files_read_only) else null)
  }

  /** A line for each mount: "/data: pvc/data-db-0". The token of the ServiceAccount is left out, as every pod has it. */
  private fun mounts(container: JsonElement?, podSpec: JsonElement?): Txt? {
    val volumes = podSpec.list("volumes").associateBy { it.text("name") }
    val lines =
      (container.list("volumeMounts").map { it to it.text("mountPath") } + container.list("volumeDevices").map { it to it.text("devicePath") }).mapNotNull { (mount, path) ->
        val name = mount.text("name")
        if (name == null || path == null || path == TOKEN) return@mapNotNull null
        val volume = volumes[name]
        val within = mount.text("subPath")?.let { "/$it" }.orEmpty()
        val readOnly = mount.text("readOnly") == "true" && type(volume) !in NEVER_WRITTEN
        val line = raw("$path: ") + source(volume, name) + raw(within)
        if (readOnly) txt(R.string.mount_read_only, line) else line
      }
    val more = (lines.size - MOUNTS).takeIf { it > 0 }?.let { txt(R.string.events_more, it) }
    return (lines.take(MOUNTS) + listOfNotNull(more)).takeIf { it.isNotEmpty() }?.joined("\n")
  }

  /** The field that says what a [volume] of a pod is made from. */
  private fun type(volume: JsonElement?): String? = (volume as? JsonObject)?.keys?.firstOrNull { it != "name" }

  /** What the [volume] called [name] is; one the pod spec does not hold is made from a claim template of its StatefulSet. */
  private fun source(volume: JsonElement?, name: String): Txt {
    val type = type(volume)
    if (type == null || type == "ephemeral") return txt(R.string.mount_own_claim, name)
    val from = volume.at(type)
    fun named(kind: String, field: String) = raw(KindName(kind, from.text(field).orEmpty()).text)
    return when (type) {
      "persistentVolumeClaim" -> named("PersistentVolumeClaim", "claimName")
      "configMap" -> named("ConfigMap", "name")
      "secret" -> named("Secret", "secretName")
      "projected" ->
        raw(
          from.list("sources")
            .mapNotNull { s -> s.text("configMap", "name")?.let { KindName("ConfigMap", it).text } ?: s.text("secret", "name")?.let { KindName("Secret", it).text } ?: type(s) }
            .joinToString(" + ")
            .ifEmpty { type }
        )
      "emptyDir" -> if (from.text("medium") == "Memory") txt(R.string.mount_in_memory) else raw(type)
      "hostPath" -> raw("$type ${from.text("path").orEmpty()}")
      "nfs" -> raw("$type ${from.text("server").orEmpty()}:${from.text("path").orEmpty()}")
      "csi" -> raw("$type ${from.text("driver").orEmpty()}")
      "image" -> raw("$type ${from.text("reference").orEmpty()}")
      else -> raw(type)
    }
  }

  private fun JsonElement?.words(vararg keys: String): List<String> = list(*keys).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
}
