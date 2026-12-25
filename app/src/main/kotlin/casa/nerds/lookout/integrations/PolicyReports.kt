package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the policy engines of a cluster (Kyverno, Kubewarden) found on its objects. They write one
 * report for each object, named by its uid, in its namespace when it has one, with a result for
 * each policy. The same report is of one of two API groups, by the settings of the engine.
 */
object PolicyReports {
  const val POLICY = "wgpolicyk8s.io"
  const val OPEN = "openreports.io"

  /** A kind of report: those of a namespace's objects, or of the objects that live in none. */
  data class Kind(val group: String, val name: String, val plural: String, val version: String, val namespaced: Boolean)

  val KINDS =
    listOf(
      Kind(POLICY, "PolicyReport", "policyreports", "v1alpha2", namespaced = true),
      Kind(POLICY, "ClusterPolicyReport", "clusterpolicyreports", "v1alpha2", namespaced = false),
      Kind(OPEN, "Report", "reports", "v1alpha1", namespaced = true),
      Kind(OPEN, "ClusterReport", "clusterreports", "v1alpha1", namespaced = false),
    )

  private const val FAIL = "fail"
  private const val ERROR = "error"

  /** The results a person has something to do about, the first ones first; the others passed or were left out. */
  private val TOLD = listOf(FAIL, ERROR, "warn")

  private val SEVERITIES = listOf("critical", "high", "medium", "low", "info")

  /** The kinds a policy may be of, by whether it is of the whole cluster or of a [namespaced] one. */
  private class Policies(val group: String, val cluster: String, val namespaced: String)

  /** The policies of Kyverno, by what it writes as the source of a result. One of a namespace is written `namespace/name`. */
  private val KYVERNO =
    mapOf(
      "kyverno" to Policies("kyverno.io", "ClusterPolicy", "Policy"),
      "KyvernoValidatingPolicy" to Policies(KYVERNO_CEL, "ValidatingPolicy", "NamespacedValidatingPolicy"),
      "KyvernoImageValidatingPolicy" to Policies(KYVERNO_CEL, "ImageValidatingPolicy", "NamespacedImageValidatingPolicy"),
      "KyvernoMutatingPolicy" to Policies(KYVERNO_CEL, "MutatingPolicy", "NamespacedMutatingPolicy"),
      "KyvernoGeneratingPolicy" to Policies(KYVERNO_CEL, "GeneratingPolicy", "NamespacedGeneratingPolicy"),
      "ValidatingAdmissionPolicy" to Policies(Admission.GROUP, "ValidatingAdmissionPolicy", "ValidatingAdmissionPolicy"),
      "MutatingAdmissionPolicy" to Policies(Admission.GROUP, "MutatingAdmissionPolicy", "MutatingAdmissionPolicy"),
    )

  private const val KYVERNO_CEL = "policies.kyverno.io"
  private const val KUBEWARDEN = "policies.kubewarden.io"

  /** The object [report] is about; null for one about several. */
  fun about(report: JsonObject): Ref? {
    val kind = report.text("scope", "kind")?.ifEmpty { null } ?: return null
    val name = report.text("scope", "name")?.ifEmpty { null } ?: return null
    return Ref(kind, report.text("scope", "namespace")?.ifEmpty { null }, name, report.text("scope", "apiVersion").orEmpty().substringBefore('/', "").ifEmpty { null })
  }

  /** The policies an object does not follow, by its [reports], and how many it does; [unread] are the kinds of report that could not be read. Null when no engine reported on it. */
  fun checks(reports: List<JsonObject>, unread: List<String> = emptyList()): EntryList? {
    if (reports.isEmpty() && unread.isEmpty()) return null
    val told = reports.flatMap { it.list("results") }.filter { it.text("result") in TOLD }
    val entries = told.sortedWith(compareBy({ TOLD.indexOf(it.text("result")) }, { severity(it) }, { it.text("policy") }, { it.text("rule") })).map(::entry)
    val passed = reports.sumOf { count(it, "pass") }
    // Kubewarden counts a policy it could not run without naming it.
    val unnamed = reports.sumOf { count(it, ERROR) } - told.count { it.text("result") == ERROR }
    val counts = listOfNotNull(plural(R.plurals.policy_checks_pass, passed, passed).takeIf { passed > 0 }, txt(R.string.policy_checks_unnamed, unnamed).takeIf { unnamed > 0 })
    val title = txt(R.string.list_policy_checks)
    return EntryList(
      "policy-checks",
      if (entries.isEmpty() || counts.isEmpty()) title else (listOf(title) + counts).joined(" · "),
      entries,
      empty = if (counts.isNotEmpty()) counts.joined(" · ") else txt(R.string.policy_checks_none).takeIf { reports.isNotEmpty() },
      unread = unread,
    )
  }

  private fun count(report: JsonObject, result: String): Int = report.text("summary", result)?.toIntOrNull() ?: 0

  private fun severity(result: JsonElement): Int = SEVERITIES.indexOf(result.text("severity")).let { if (it < 0) SEVERITIES.size else it }

  private fun entry(result: JsonElement): Entry {
    val (name, opens) = policy(result)
    val message = result.text("message")?.trim().orEmpty()
    // The message of Kyverno mostly names the rule already.
    val rule = result.text("rule").orEmpty().takeIf { it != name && it !in message }.orEmpty()
    val said = listOf(rule, message).filter { it.isNotEmpty() }.joinToString(": ")
    val state = result.text("result")
    val detail: List<Txt> =
      listOfNotNull(
        txt(R.string.policy_not_evaluated).takeIf { state == ERROR },
        result.text("severity")?.ifEmpty { null }?.let { txt(R.string.policy_severity, it) },
        said.ifEmpty { null }?.let(::raw),
      )
    return Entry(name, detail.takeIf { it.isNotEmpty() }?.joined(" · "), ok = false.takeIf { state == FAIL }, target = opens, look = state != FAIL)
  }

  /** The policy of [result] by its own name, and what to open for it when its engine is one Lookout knows. */
  private fun policy(result: JsonElement): Pair<String, Ref?> {
    val written = result.text("policy").orEmpty()
    result.text("properties", "policy-name")?.let { name ->
      val namespace = result.text("properties", "policy-namespace")
      return name to kubewarden(written, name, namespace)?.let { Ref(it, namespace, name, KUBEWARDEN) }
    }
    val engine = KYVERNO[result.text("source")] ?: return written to null
    val name = written.substringAfter('/')
    val namespace = written.substringBefore('/', "").ifEmpty { null }
    return name to Ref(if (namespace == null) engine.cluster else engine.namespaced, namespace, name, engine.group)
  }

  /** The kind of the policy [name] of Kubewarden, which its reports tell only by how they write it: `kw.cap.name`, and `clusterwide-name` in its earlier versions. */
  private fun kubewarden(written: String, name: String, namespace: String?): String? =
    when (written) {
      "kw.cap.$name", "clusterwide-$name" -> "ClusterAdmissionPolicy"
      "kw.capg.$name", "clusterwide-group-$name" -> "ClusterAdmissionPolicyGroup"
      "kw.ap.$namespace.$name", "namespaced-$namespace-$name" -> "AdmissionPolicy"
      "kw.apg.$namespace.$name", "namespaced-group-$namespace-$name" -> "AdmissionPolicyGroup"
      else -> null
    }
}
