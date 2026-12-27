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
  private const val EXTERNAL_API = "external.metrics.k8s.io"

  /** The APIService of [RESOURCE_API], which has this version alone. */
  private const val RESOURCE_SERVICE = "v1beta1.$RESOURCE_API"

  private val NO_REQUEST = Regex("""missing request for (\S+)(?: in container (\S+) of Pod \S+)?""")
  private val NO_POD_REQUEST = Regex("""missing pod-level request for (\S+) in Pod""")

  /** The API asked, as an error names it: "(get pods.metrics.k8s.io)", or with the object asked for, "(get pods.custom.metrics.k8s.io *)". */
  private val API = Regex("""((?:custom\.|external\.)?metrics\.k8s\.io)[) ]""")
  private const val DOWN = "currently unable to handle the request"
  private const val NOT_FOUND = "could not find the requested resource"

  /**
   * The metric asked for, whose name can hold colons, as that of a recording rule. The object it is
   * of comes right after it since Kubernetes 1.37, after the cause before; an external one comes
   * after its namespace and before its selector.
   */
  private val METRIC = Regex("""unable to get (?:metric (\S+)(?: on \S+ [^\s/]*/\S+)?: |external metric [^\s/]+/([^\s/]+))""")
  private val NO_VALUE = Regex("""no metrics returned|could not find the (metric|requested resource)""")
  private val GONE = Regex("""current scale: \S+ "([^"]+)" not found""")

  /** The autoscalers of the same pods: all of them up to Kubernetes 1.36, two or more of them since. */
  private val SHARED = Regex("""controlled by (?:multiple HPAs: |more than one HPA \(e\.g\. )\[(.*)]""")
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
      api == RESOURCE_API && NOT_FOUND in words -> txt(R.string.hpa_why_no_server, api)
      // The client of custom metrics looks its API up first: what it does not find after that is the metric or the object it is of.
      api != null && ("no custom metrics API" in words || (api == EXTERNAL_API && NOT_FOUND in words)) -> txt(R.string.hpa_why_no_adapter, api)
      "no metrics returned from resource metrics API" in words -> txt(R.string.hpa_why_no_figure)
      "did not receive metrics for targeted pods" in words -> txt(R.string.hpa_why_not_ready)
      "no pods returned by selector" in words -> txt(R.string.hpa_why_no_pod)
      else ->
        METRIC.find(words)?.takeIf { NO_VALUE in words }?.let { m -> txt(R.string.hpa_why_no_value, m.groupValues.drop(1).first { it.isNotEmpty() }) }
          ?: GONE.find(words)?.let { txt(R.string.hpa_why_gone, it.groupValues[1]) }
          ?: sharing(words).takeIf { it.isNotEmpty() }?.let { all -> txt(R.string.hpa_why_shared, all.sorted().joinToString()) }
    }
  }

  /** [of] these [words], else their end, where the controller says the cause. */
  fun say(words: String): Txt = of(words) ?: raw(Causes.of(words))

  /** The autoscalers the [words] name as those of the same pods, most often the one that says so among them. */
  private fun sharing(words: String): List<String> = SHARED.find(words)?.let { m -> KEY.findAll(m.groupValues[1]).map { it.groupValues[1] }.toList() }.orEmpty()

  /** What to open to put right what the [words] of the autoscaler [name] say, beside its workload: the other autoscalers of its pods, or the API that does not answer. */
  fun links(words: String, namespace: String?, name: String): List<Pair<Txt, Ref>> =
    (sharing(words) - name).sorted().map { raw("autoscaler") to Ref("HorizontalPodAutoscaler", namespace, it) } +
      listOfNotNull((raw("api") to Ref(ApiServices.KIND, null, RESOURCE_SERVICE, ApiServices.GROUP)).takeIf { DOWN in words && API.find(words)?.groupValues?.get(1) == RESOURCE_API })
}
