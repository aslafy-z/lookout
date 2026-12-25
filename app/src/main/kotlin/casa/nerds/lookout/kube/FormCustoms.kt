package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Group
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType

/** The form of a [type] as it stands when something is added to it: [body] is its skeleton, or the object it edits, [shown] the fields it has, [had] those the items of that object came with. */
class FormDraft(val type: ResourceType, val schema: KindSchema, val body: SchemaSkeleton.Node.Fields, val shown: List<Field>, val had: List<Field> = emptyList(), val once: Set<String> = emptySet()) {
  /**
   * The item of the list at [list] a field goes to when it is asked of none: the first the form
   * still shows, or a new one when all that the object had were taken out, as those take nothing.
   */
  fun item(list: List<String>): List<String> =
    list + (first(shown, list) ?: if (first(had, list) == null) "[0]" else "[${CreateForm.next(body, shown, list)}]")

  private fun first(fields: List<Field>, list: List<String>): String? =
    fields.mapNotNull { f -> f.path.getOrNull(list.size)?.takeIf { it.startsWith('[') && f.path.subList(0, list.size) == list } }.minByOrNull { it.trim('[', ']').toInt() }
}

/** What one tap on [label] adds to a form. */
class Shortcut(val label: String, val add: (FormDraft) -> List<Field>)

/**
 * What a kind has over the form its schema gives, which every kind has. Each part is left out
 * by default: a kind overrides only what it does better.
 */
interface FormCustom {
  /** Fields shown from the start though the schema does not ask for them. */
  val optional: List<Field>
    get() = emptyList()

  /** What Add offers; null for the first optional fields of the schema. */
  fun shortcuts(draft: FormDraft): List<Shortcut>? = null

  /** [field] with another control, label or default, wherever it was drawn from. */
  fun field(field: Field): Field = field

  /** The kinds of the objects [field] names, to pick one of the cluster's; empty for what the fields of every kind say ([FormNames]). */
  fun names(field: Field): List<Named> = emptyList()

  /** The words the list [field] may hold, to pick one after the other; [kinds] are those the cluster serves. */
  fun words(field: Field, kinds: List<ApiKind>): List<Offer> = emptyList()
}

/** A kind whose fields name other objects: [named] by the end of their path (`parentRefs.name`). */
class Naming(private vararg val named: Pair<String, List<Named>>) : FormCustom {
  override fun names(field: Field): List<Named> {
    val path = field.keys.joinToString(".")
    return named.firstOrNull { (end, _) -> path == end || path.endsWith(".$end") }?.second.orEmpty()
  }
}

/** Finds the [FormCustom] of a kind. */
object FormCustoms {
  fun of(type: ResourceType): FormCustom = KINDS["${type.group}/${type.kind}"] ?: IntegrationModules.form(type.group, type.kind) ?: Plain

  /** [field] of a [type] as its form shows it: with the values the API server takes where a built-in kind's schema leaves them out, then as its [FormCustom] has it. */
  fun fit(type: ResourceType, field: Field): Field {
    val known = if (field.type == ValueType.TEXT && builtIn(type.group)) VALUES[field.keys.lastOrNull()] else null
    return of(type).field(if (known != null && !field.isKey) field.copy(type = ValueType.CHOICE, choices = known) else field)
  }

  private fun builtIn(group: String) = group in setOf("", "apps", "batch", "autoscaling", "policy") || (group.endsWith(".k8s.io") && !group.startsWith("gateway."))

  private object Plain : FormCustom

  private fun text(vararg path: String, long: Boolean = false) = Field(path.toList(), "", ValueType.TEXT, optional = true, long = long)

  private fun choice(default: String, vararg path: String, choices: List<String>) = Field(path.toList(), "", ValueType.CHOICE, choices, optional = true, default = default)

  private val REPLICAS = Field(listOf("spec", "replicas"), "", ValueType.INTEGER, optional = true, default = "1")

  /** A workload, whose pod is at [pod]: what a container is given, in the words of its manifest. */
  private class Workload(pod: String, override val optional: List<Field> = emptyList()) : FormCustom {
    private val pod = pod.split('.')
    private fun container(draft: FormDraft) = draft.item(pod + "containers")

    private val containers = "$pod.containers[]"

    override fun shortcuts(draft: FormDraft): List<Shortcut> {
      val once = listOf(Shortcut("resources") { resources(container(it)) }, probe("readinessProbe"), probe("livenessProbe"))
      return listOf(FormFields.shortcut("env", "$containers.env"), FormFields.shortcut("ports", "$containers.ports")) +
        once.filter { s -> draft.shown.none { it.group?.id == s.label } } +
        listOf(volume("volume pvc", "persistentVolumeClaim", "claimName"), volume("volume configMap", "configMap", "name"), volume("volume secret", "secret", "secretName"), FormFields.shortcut("args", "$containers.args"))
    }

    private fun resources(container: List<String>) =
      listOf("requests" to "cpu", "requests" to "memory", "limits" to "cpu", "limits" to "memory").map { (of, what) ->
        Field(container + listOf("resources", of, what), "$of.$what", ValueType.QUANTITY, optional = true, group = Group("resources", "resources"))
      }

    private fun probe(name: String) =
      Shortcut(name) {
        val root = container(it) + name
        val group = Group(name, name, root)
        listOf(
          Field(root + listOf("httpGet", "path"), "httpGet.path", ValueType.TEXT, optional = true, default = "/", group = group),
          Field(root + listOf("httpGet", "port"), "httpGet.port", ValueType.INTEGER_OR_TEXT, group = group),
        )
      }

    /** A volume and where it is mounted, named after what it reads. */
    private fun volume(label: String, source: String, key: String) =
      Shortcut(label) { draft ->
        val volume = pod + "volumes" + "[${CreateForm.next(draft.body, draft.shown, pod + "volumes")}]"
        val mounts = container(draft) + "volumeMounts"
        val mount = mounts + "[${CreateForm.next(draft.body, draft.shown, mounts)}]"
        val group = Group(volume.joinToString("."), label)
        listOf(
          Field(volume + source + key, key, ValueType.TEXT, group = group, also = listOf(volume + "name", mount + "name")),
          Field(mount + "mountPath", "mountPath", ValueType.TEXT, group = group),
        )
      }
  }

  private object Service : FormCustom {
    // Without a selector a Service sends to nothing.
    override val optional = listOf(text("spec", "selector", "app"), choice("ClusterIP", "spec", "type", choices = listOf("ClusterIP", "NodePort", "LoadBalancer")))
  }

  private object Claim : FormCustom {
    override val optional = listOf(choice("ReadWriteOnce", "spec", "accessModes", "[0]", choices = listOf("ReadWriteOnce", "ReadWriteMany", "ReadOnlyMany", "ReadWriteOncePod")), text("spec", "storageClassName"))
  }

  /** A ConfigMap or a Secret, whose values are often whole files. */
  private class Values(private vararg val first: String) : FormCustom {
    override fun shortcuts(draft: FormDraft) = first.map { FormFields.shortcut(it, it) }

    override fun field(field: Field) = if (field.path.first() in setOf("data", "stringData") && !field.isKey) field.copy(long = true) else field
  }

  /** What gives a role, of the kinds [roles], to a user, a group or a ServiceAccount. */
  private class Grant(private vararg val roles: String) : FormCustom {
    private val who = listOf("User", "Group", ACCOUNT)

    // Without a subject it gives the role to nobody.
    override val optional = listOf(Field(listOf("subjects", "[0]", "kind"), "", ValueType.CHOICE, who), Field(listOf("subjects", "[0]", "name"), "", ValueType.TEXT))

    override fun field(field: Field): Field {
      val choices = mapOf("roleRef.kind" to roles.toList(), "subjects.kind" to who)[field.keys.joinToString(".")] ?: return field
      return field.copy(type = ValueType.CHOICE, choices = choices)
    }

    override fun names(field: Field): List<Named> =
      when (field.keys.joinToString(".")) {
        "roleRef.name" -> roles.map { Named(it, RBAC, sets = mapOf("kind" to it)) }
        "subjects.name" -> listOf(Named(ACCOUNT, reach = Named.Reach.STATED, sets = mapOf("kind" to ACCOUNT)))
        else -> emptyList()
      }
  }

  /** A Role, whose rules are about the kinds that have a namespace, or a ClusterRole. */
  private class Rules(private val namespaced: Boolean) : FormCustom {
    // Without a rule it allows nothing. One of a ClusterRole may be about paths in place of resources.
    override val optional = listOf("resources", "verbs", "apiGroups").map { Field(listOf("rules", "[0]", it), "", ValueType.LIST, optional = !namespaced && it != "verbs") }

    override fun words(field: Field, kinds: List<ApiKind>): List<Offer> {
      val held = if (namespaced) kinds.filter { it.type.namespaced } else kinds
      return when (field.keys.joinToString(".")) {
        "rules.verbs" -> FormWords.VERBS.map { Offer(it) }
        "rules.resources" -> FormWords.resources(held)
        "rules.apiGroups" -> FormWords.groups(held)
        else -> emptyList()
      }
    }
  }

  private const val ACCOUNT = "ServiceAccount"
  private const val RBAC = "rbac.authorization.k8s.io"
  private const val GATEWAYS = "gateway.networking.k8s.io"

  private val ROUTE = Naming("parentRefs.name" to listOf(Named("Gateway", GATEWAYS, Named.Reach.ACROSS)), "backendRefs.name" to listOf(Named("Service", reach = Named.Reach.ACROSS)))
  private val SCALED = Naming("scaleTargetRef.name" to listOf("Deployment", "StatefulSet").map { Named(it, "apps", sets = mapOf("kind" to it, "apiVersion" to "apps/v1")) })

  private val KINDS: Map<String, FormCustom> =
    mapOf(
      "/Pod" to Workload("spec"),
      "apps/Deployment" to Workload("spec.template.spec", listOf(REPLICAS)),
      "apps/StatefulSet" to Workload("spec.template.spec", listOf(REPLICAS)),
      "apps/DaemonSet" to Workload("spec.template.spec"),
      "batch/Job" to Workload("spec.template.spec"),
      "batch/CronJob" to Workload("spec.jobTemplate.spec.template.spec"),
      "/Service" to Service,
      "/PersistentVolumeClaim" to Claim,
      "/ConfigMap" to Values("data", "binaryData", "immutable"),
      "/Secret" to Values("stringData", "data", "type", "immutable"),
      "autoscaling/HorizontalPodAutoscaler" to SCALED,
      "$RBAC/Role" to Rules(namespaced = true),
      "$RBAC/ClusterRole" to Rules(namespaced = false),
      "$RBAC/RoleBinding" to Grant("ClusterRole", "Role"),
      "$RBAC/ClusterRoleBinding" to Grant("ClusterRole"),
      "$GATEWAYS/HTTPRoute" to ROUTE,
      "$GATEWAYS/GRPCRoute" to ROUTE,
      "$GATEWAYS/TLSRoute" to ROUTE,
      "$GATEWAYS/TCPRoute" to ROUTE,
      "$GATEWAYS/UDPRoute" to ROUTE,
      "$GATEWAYS/Gateway" to Naming("gatewayClassName" to listOf(Named("GatewayClass", GATEWAYS)), "certificateRefs.name" to listOf(Named("Secret", reach = Named.Reach.ACROSS))),
    )

  /** The values the API server takes for a field of a built-in kind, by its name. */
  private val VALUES =
    mapOf(
      "protocol" to listOf("TCP", "UDP", "SCTP"),
      "imagePullPolicy" to listOf("Always", "IfNotPresent", "Never"),
      "restartPolicy" to listOf("Always", "OnFailure", "Never"),
      "concurrencyPolicy" to listOf("Allow", "Forbid", "Replace"),
      "pathType" to listOf("Prefix", "Exact", "ImplementationSpecific"),
      "sessionAffinity" to listOf("None", "ClientIP"),
      "externalTrafficPolicy" to listOf("Cluster", "Local"),
      "internalTrafficPolicy" to listOf("Cluster", "Local"),
      "dnsPolicy" to listOf("ClusterFirst", "ClusterFirstWithHostNet", "Default", "None"),
      "podManagementPolicy" to listOf("OrderedReady", "Parallel"),
      "volumeMode" to listOf("Filesystem", "Block"),
      "volumeBindingMode" to listOf("Immediate", "WaitForFirstConsumer"),
      "reclaimPolicy" to listOf("Delete", "Retain"),
      "persistentVolumeReclaimPolicy" to listOf("Delete", "Retain"),
      "completionMode" to listOf("NonIndexed", "Indexed"),
      "terminationMessagePolicy" to listOf("File", "FallbackToLogsOnError"),
      "whenUnsatisfiable" to listOf("DoNotSchedule", "ScheduleAnyway"),
      "effect" to listOf("NoSchedule", "PreferNoSchedule", "NoExecute"),
    )
}
