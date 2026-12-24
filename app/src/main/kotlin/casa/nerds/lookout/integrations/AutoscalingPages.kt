package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.why
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** The pages of Cluster Autoscaler's kinds, ProvisioningRequest and CapacityBuffer, each read from one object's JSON. */
object AutoscalingPages {
  const val GROUP = "autoscaling.x-k8s.io"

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
      listOf(countStat(pods, R.plurals.stat_pods), stat(txt(headline), R.string.stat_status, failed || revoked)),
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
      listOfNotNull(held?.let { h -> countStat(want ?: h, R.plurals.stat_replicas, want != null && h < want, if (want != null) "$h/$want" else "$h") }),
      listOfNotNull(
        spec?.at("percentage")?.text()?.let { row(R.string.label_percentage, "$it %") },
        (obj.at("status", "provisioningStrategy") ?: spec?.at("provisioningStrategy"))?.text()?.let { row(R.string.label_strategy, it) },
      ),
      headline = txt(if (unmet == null) R.string.state_ready else R.string.state_not_ready),
      problem = unmet?.let { c -> raw(listOfNotNull(c.at("type")?.text(), why(c)).joinToString(": ")) },
      links = listOfNotNull(template?.let { txt(R.string.link_pod_template) to Ref("PodTemplate", ns, it) }, scalable?.let { raw(it.kind.lowercase()) to it }),
    )
  }
}
