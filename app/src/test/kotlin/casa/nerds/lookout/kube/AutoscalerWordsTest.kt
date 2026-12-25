package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sentences of the autoscaler controller (`pkg/controller/podautoscaler`), as a person can act on them. */
class AutoscalerWordsTest {
  private val computing = "the HPA was unable to compute the replica count: "

  private fun of(words: String) = AutoscalerWords.of(words)?.en()

  @Test
  fun aTargetInPercentNeedsARequest() {
    assertEquals(
      "Container app has no CPU request, which the target is a percentage of",
      of("FailedGetResourceMetric: ${computing}failed to get cpu utilization: missing request for cpu in container app of Pod web-5d9c7b8f64-x2x9z"),
    )
    assertEquals("Its pods have no memory request, which the target is a percentage of", of("FailedGetResourceMetric: ${computing}failed to get memory utilization: missing request for memory"))
    assertEquals("Its pods have no CPU request, which the target is a percentage of", of("FailedGetResourceMetric: ${computing}failed to get cpu utilization: missing pod-level request for cpu in Pod web-5d9c7b8f64-x2x9z"))
  }

  @Test
  fun aMetricsApiThatIsNotThereIsNotOneThatDoesNotAnswer() {
    val resource = "FailedGetResourceMetric: ${computing}failed to get cpu utilization: unable to get metrics for resource cpu: unable to fetch metrics from resource metrics API: "
    assertEquals("No metrics-server in this cluster (metrics.k8s.io)", of("${resource}the server could not find the requested resource (get pods.metrics.k8s.io)"))
    val down = "${resource}the server is currently unable to handle the request (get pods.metrics.k8s.io)"
    assertEquals("metrics.k8s.io does not answer", of(down))
    assertEquals(listOf(Ref("APIService", null, "v1beta1.metrics.k8s.io", "apiregistration.k8s.io")), AutoscalerWords.links(down, "shop", "web").map { it.second })
    assertEquals(
      "No metrics adapter in this cluster (custom.metrics.k8s.io)",
      of("FailedGetPodsMetric: ${computing}failed to get pods metric value: unable to get metric requests_per_second: unable to fetch metrics from custom metrics API: no custom metrics API (custom.metrics.k8s.io) registered"),
    )
    val external = "FailedGetExternalMetric: ${computing}failed to get external metric queue_ready: unable to get external metric shop/queue_ready/&LabelSelector{MatchLabels:map[string]string{queue: jobs,},}: "
    assertEquals("No metrics adapter in this cluster (external.metrics.k8s.io)", of("${external}unable to fetch metrics from external metrics API: the server could not find the requested resource (get queue_ready.external.metrics.k8s.io)"))
    assertEquals("No value for queue_ready", of("${external}no metrics returned from external metrics API"))
  }

  @Test
  fun aMetricWithoutAValueIsNamed() {
    val pods = "FailedGetPodsMetric: ${computing}failed to get pods metric value: unable to get metric requests_per_second: "
    assertEquals("No value for requests_per_second", of("${pods}no metrics returned from custom metrics API"))
    assertEquals("No value for requests_per_second", of("${pods}unable to fetch metrics from custom metrics API: the server could not find the metric requests_per_second for pods"))
    // The client of custom metrics names the object it asks for, "*" for every pod, after the API.
    assertEquals("custom.metrics.k8s.io does not answer", of("${pods}unable to fetch metrics from custom metrics API: the server is currently unable to handle the request (get pods.custom.metrics.k8s.io *)"))
    assertEquals("No value for requests_per_second", of("${pods}unable to fetch metrics from custom metrics API: the server could not find the requested resource (get services.custom.metrics.k8s.io web)"))
    assertEquals("a recording rule", "No value for job:requests:rate5m", of("FailedGetPodsMetric: ${computing}failed to get pods metric value: unable to get metric job:requests:rate5m: no metrics returned from custom metrics API"))
    assertEquals("metrics-server has no figures of its pods", of("FailedGetResourceMetric: ${computing}failed to get cpu utilization: unable to get metrics for resource cpu: no metrics returned from resource metrics API"))
    assertEquals("No figures of its pods, which may not be ready", of("FailedGetResourceMetric: ${computing}failed to get cpu utilization: did not receive metrics for targeted pods (pods might be unready)"))
    assertEquals("Its workload has no pod", of("FailedGetResourceMetric: ${computing}failed to get cpu utilization: no pods returned by selector while calculating replica count"))
  }

  @Test
  fun aMetricOfAnObjectIsNamedInEachVersion() {
    val metric = "FailedGetObjectMetric: ${computing}failed to get object metric value: unable to get metric job:requests:rate5m"
    val none = "no metrics returned from custom metrics API"
    val down = "unable to fetch metrics from custom metrics API: the server is currently unable to handle the request (get ingresses.custom.metrics.k8s.io web)"
    // Before Kubernetes 1.38 the object comes after the cause.
    for (words in listOf("$metric: $none on Ingress shop/web", "$metric on Ingress shop/web: $none")) assertEquals(words, "No value for job:requests:rate5m", of(words))
    for (words in listOf("$metric: $down on Ingress shop/web", "$metric on Ingress shop/web: $down")) assertEquals(words, "custom.metrics.k8s.io does not answer", of(words))
  }

  @Test
  fun autoscalersOfTheSamePodsNameEachOther() {
    val pods = "AmbiguousSelector: pods by selector app=web are controlled by"
    // The second is what Kubernetes writes since 1.37.
    for (words in listOf("$pods multiple HPAs: [{web-old shop} {web shop}]", "$pods more than one HPA (e.g. [{web-old shop} {web shop}])")) {
      assertEquals(words, "Several autoscalers target its pods, so none scales them: web, web-old", of(words))
      assertEquals(words, listOf(Ref("HorizontalPodAutoscaler", "shop", "web-old")), AutoscalerWords.links(words, "shop", "web").map { it.second })
    }
  }

  @Test
  fun aWorkloadThatIsGoneIsNamed() = assertEquals("Its workload web does not exist", of("FailedGetScale: the HPA controller was unable to get the target's current scale: deployments/scale.apps \"web\" not found"))

  @Test
  fun whatIsNotKnownIsSaidFromItsCause() {
    val words = "FailedGetResourceMetric: ${computing}failed to get cpu utilization: unable to get pods while calculating replica count: context deadline exceeded"
    assertNull(of(words))
    assertEquals("unable to get pods while calculating replica count: context deadline exceeded", AutoscalerWords.say(words).en())
    assertEquals("the metric that asks for more, not a sentence of the controller", "CPU 92 % / 70 %", AutoscalerWords.say("CPU 92 % / 70 %").en())
  }
}
