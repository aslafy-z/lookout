package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.Causes
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/**
 * Why an autoscaler sets nothing, out of what its controller says: that sentence goes through each
 * step of the controller first, and ends on a cause that names a metrics API or a rule of the
 * controller, not what to change.
 */
object AutoscalerWords {
  private const val RESOURCE_API = "metrics.k8s.io"

  /** The APIService of [RESOURCE_API], which has this version alone. */
  private const val RESOURCE_SERVICE = "v1beta1.$RESOURCE_API"

  private val NO_REQUEST = Regex("""missing request for (\S+)(?: in container (\S+) of Pod \S+)?""")
  private val NO_POD_REQUEST = Regex("""missing pod-level request for (\S+) in Pod""")
  private val API = Regex("""((?:custom\.|external\.)?metrics\.k8s\.io)\)""")
  private val UNSERVED = Regex("""could not find the requested resource|no custom metrics API""")
  private val DOWN = Regex("""currently unable to handle the request""")
  private val NO_METRIC = Regex("""could not find the metric (\S+) for""")
  private val NO_VALUE = Regex("""unable to get (?:external )?metric (?:[^\s/]+/)?([^\s/:]+).*: no metrics returned""")
  private val GONE = Regex("""current scale: \S+ "([^"]+)" not found""")
  private val SHARED = Regex("""controlled by multiple HPAs: \[(.*)]""")
  private val KEY = Regex("""\{(\S+) (\S+)\}""")

  /** What the [words] of the controller ([Autoscalers.words]) come to, null for those Lookout does not know. */
  fun of(words: String): Txt? {
    NO_REQUEST.find(words)?.let { m ->
      val (resource, container) = m.destructured
      return if (container.isEmpty()) txt(R.string.hpa_why_request_pods, Autoscalers.shortName(resource)) else txt(R.string.hpa_why_request, container, Autoscalers.shortName(resource))
    }
    NO_POD_REQUEST.find(words)?.let { return txt(R.string.hpa_why_request_pods, Autoscalers.shortName(it.groupValues[1])) }
    val api = API.find(words)?.groupValues?.get(1)
    return when {
      api != null && DOWN in words -> txt(R.string.hpa_why_api_down, api)
      api == RESOURCE_API && UNSERVED in words -> txt(R.string.hpa_why_no_server, api)
      api != null && UNSERVED in words -> txt(R.string.hpa_why_no_adapter, api)
      "no metrics returned from resource metrics API" in words -> txt(R.string.hpa_why_no_figure)
      "did not receive metrics for targeted pods" in words -> txt(R.string.hpa_why_not_ready)
      "no pods returned by selector" in words -> txt(R.string.hpa_why_no_pod)
      else ->
        (NO_METRIC.find(words) ?: NO_VALUE.find(words))?.let { txt(R.string.hpa_why_no_value, it.groupValues[1]) }
          ?: GONE.find(words)?.let { txt(R.string.hpa_why_gone, it.groupValues[1]) }
          ?: sharing(words).takeIf { it.isNotEmpty() }?.let { all -> txt(R.string.hpa_why_shared, all.sorted().joinToString()) }
    }
  }

  /** [of] these [words], else their end, where the controller says the cause. */
  fun say(words: String): Txt = of(words) ?: raw(Causes.of(words))

  /** The autoscalers that target the same pods, the one that says so among them. */
  private fun sharing(words: String): List<String> = SHARED.find(words)?.let { m -> KEY.findAll(m.groupValues[1]).map { it.groupValues[1] }.toList() }.orEmpty()

  /** What to open to put right what the [words] of the autoscaler [name] say, beside its workload: the other autoscalers of its pods, or the API that does not answer. */
  fun links(words: String, namespace: String?, name: String): List<Pair<Txt, Ref>> =
    (sharing(words) - name).sorted().map { raw("autoscaler") to Ref("HorizontalPodAutoscaler", namespace, it) } +
      listOfNotNull((raw("api") to Ref(ApiServices.KIND, null, RESOURCE_SERVICE, ApiServices.GROUP)).takeIf { DOWN in words && API.find(words)?.groupValues?.get(1) == RESOURCE_API })
}
