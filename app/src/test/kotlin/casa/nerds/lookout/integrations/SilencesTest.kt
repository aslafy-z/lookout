package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SilencesTest {

  private fun alert(vararg labels: Pair<String, String>) = AmAlert(labels = mapOf(*labels))

  private val am = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "alertmanager-operated", 9093))

  @Test
  fun aMatcherPerLabelWithTheAlertNameFirst() {
    assertEquals(
      listOf(AmMatcher("alertname", "KubePodCrashLooping"), AmMatcher("namespace", "media"), AmMatcher("pod", "immich-0"), AmMatcher("severity", "warning")),
      Silences.matchersOf(mapOf("severity" to "warning", "pod" to "immich-0", "alertname" to "KubePodCrashLooping", "namespace" to "media")),
    )
  }

  @Test
  fun aGroupStartsFromTheLabelsItsAlertsShare() {
    val group = listOf(alert("alertname" to "Crash", "namespace" to "media", "pod" to "a", "severity" to "warning"), alert("alertname" to "Crash", "namespace" to "media", "pod" to "b"))
    assertEquals(mapOf("alertname" to "Crash", "namespace" to "media"), Silences.commonLabels(group))
    assertEquals(emptyMap<String, String>(), Silences.commonLabels(emptyList()))
  }

  private fun start(vararg labels: Pair<String, String>) = Silences.start(listOf(alert(*labels))).associate { it.name to it.value }

  @Test
  fun aSilenceDoesNotEndWithTheLifeOfAPodOrOfItsExporter() {
    val pod = arrayOf("alertname" to "KubePodCrashLooping", "namespace" to "shop", "pod" to "cart-7d9f8c6b5-x2x9z", "container" to "app")
    assertEquals(mapOf(*pod), start(*pod, "uid" to "0f9d", "instance" to "10.0.3.4:8080", "node" to "w-1", "container_id" to "containerd://a"))
    val claim = arrayOf("alertname" to "KubePersistentVolumeFillingUp", "namespace" to "db", "persistentvolumeclaim" to "data-pg-0")
    assertEquals(mapOf(*claim), start(*claim, "pod" to "kube-state-metrics-6c5b4-z7k2p", "instance" to "10.0.3.9:8080"))
    val exported = arrayOf("alertname" to "KubePodNotReady", "exported_namespace" to "shop", "exported_pod" to "cart-7d9f8c6b5-x2x9z", "namespace" to "monitoring")
    assertEquals(mapOf(*exported), start(*exported, "pod" to "metrics-0", "instance" to "10.0.3.9:8080"))
  }

  @Test
  fun aSilenceKeepsTheAddressTheAlertIsAbout() {
    val disk = arrayOf("alertname" to "NodeFilesystemAlmostOutOfSpace", "instance" to "10.0.0.1:9100", "mountpoint" to "/var")
    assertEquals(mapOf(*disk), start(*disk))
    assertEquals("without the pod of the node exporter", mapOf(*disk, "job" to "node-exporter"), start(*disk, "job" to "node-exporter", "pod" to "node-exporter-x2x9z"))
    val own = arrayOf("alertname" to "KubePodCrashLooping", "namespace" to "monitoring", "pod" to "kube-state-metrics-6c5b4-z7k2p")
    assertEquals("the pod of the exporter is what this one is about", mapOf(*own), start(*own))
  }

  @Test
  fun aSilenceKeepsTheSiteAnExporterProbes() {
    val down = arrayOf("alertname" to "ProbeFailed", "namespace" to "monitoring", "pod" to "blackbox-7d9f8c6b5-x2x9z")
    for (site in listOf("https://shop.example.com", "192.0.2.7", "switch-3.example.com:161")) assertEquals(site, start(*down, "instance" to site)["instance"])
    for (scrape in listOf("10.0.3.4:9115", "[fd00::4]:9115")) assertNull(scrape, start(*down, "instance" to scrape)["instance"])
    assertNull("the pod itself", start(*down, "instance" to "web-6f9c5-x2x9z:8080", "pod" to "web-6f9c5-x2x9z")["instance"])
    assertNull("the node the pod was on", start(*down, "instance" to "w-1:10250", "node" to "w-1")["instance"])
  }

  private fun pod(name: String, owner: Pair<String, String>?) =
    KubePod(PodMeta(name = name, namespace = "shop", ownerReferences = listOfNotNull(owner?.let { (kind, by) -> OwnerReference(kind = kind, name = by) }), labels = mapOf("pod-template-hash" to "7d9f8c6b5")))

  @Test
  fun aPodOrEveryPodOfItsWorkload() {
    fun scope(name: String, pods: List<KubePod>, vararg more: Pair<String, String>) = Silences.podScope(alert("namespace" to "shop", "pod" to name, *more), pods)
    val cart = pod("cart-7d9f8c6b5-x2x9z", "ReplicaSet" to "cart-7d9f8c6b5")
    val choice = scope("cart-7d9f8c6b5-x2x9z", listOf(cart))!!
    assertEquals("cart", choice.workload)
    assertEquals(AmMatcher("pod", "cart-7d9f8c6b5-x2x9z"), choice.one)
    assertTrue(choice.renamed)
    fun covers(pod: String) = Silences.matches(choice.every, mapOf("pod" to pod))
    assertEquals("the one that replaces it", true, covers("cart-6c5b4f7d8-k9m4n"))
    assertEquals("not those of another workload", false, covers("cart-api-6c5b4f7d8-k9m4n"))
    assertEquals("told by another pod once it is gone", choice, scope("cart-7d9f8c6b5-x2x9z", listOf(pod("cart-7d9f8c6b5-k9m4n", "ReplicaSet" to "cart-7d9f8c6b5"))))
    assertEquals("a StatefulSet makes its pod again under the same name", false, scope("pg-0", listOf(pod("pg-0", "StatefulSet" to "pg")))!!.renamed)
    assertNull("a pod of its own", scope("lone", listOf(pod("lone", null))))
    assertNull("a static pod is not named after its Node", scope("kube-apiserver-cp-1", listOf(pod("kube-apiserver-cp-1", "Node" to "cp-1"))))
    assertNull("a prefix would take the pods of pg-test too", scope("pg-1", listOf(pod("pg-1", "Cluster" to "pg"))))
    val agent = pod("cart-db-x2x9z", "DaemonSet" to "cart-db")
    assertEquals("the names of that DaemonSet read like those of the Deployment", true, covers("cart-db-x2x9z"))
    assertNull(scope("cart-7d9f8c6b5-x2x9z", listOf(cart, agent)))
    assertEquals("cart-db", scope("cart-db-x2x9z", listOf(cart, agent))!!.workload)
    assertNull("about a claim", scope("cart-7d9f8c6b5-x2x9z", listOf(cart), "persistentvolumeclaim" to "data"))
  }

  @Test
  fun aChosenMatcherTakesThePlaceOfItsLabel() {
    val every = AmMatcher("pod", "cart-.*", isRegex = true)
    val name = AmMatcher("alertname", "Crash")
    assertEquals(listOf(name, every, AmMatcher("severity", "warning")), Silences.with(listOf(name, AmMatcher("pod", "cart-1"), AmMatcher("severity", "warning")), every))
    assertEquals(listOf(name, every), Silences.with(listOf(name), every))
  }

  @Test
  fun aSilenceIsMadeLongerAsItIs() {
    val silence =
      AmSilence("0c2f6b2e-8a51-4f0e-9d3a-6f1d0e3f9a11", listOf(AmMatcher("alertname", "Crash", isEqual = false)), startsAt = "2026-12-05T10:00:00.123Z", endsAt = "2026-12-05T14:00:00Z", createdBy = "ops", comment = "node swap")
    val sent = Silences.request(am, Silences.longer(silence, Duration.ofHours(4))!!, "alice")
    val body = KubeClient.json.decodeFromString(JsonObject.serializer(), sent.body!!)
    fun said(name: String) = body.getValue(name).jsonPrimitive.content
    assertEquals("the same silence", silence.id, said("id"))
    assertEquals("its start as it was: Alertmanager makes another one otherwise", "2026-12-05T10:00:00.123Z", said("startsAt"))
    assertEquals("2026-12-05T18:00:00Z", said("endsAt"))
    assertEquals("ops", said("createdBy"))
    assertEquals("node swap", said("comment"))
    assertEquals(silence.matchers, KubeClient.json.decodeFromJsonElement(ListSerializer(AmMatcher.serializer()), body.getValue("matchers")))
    assertNull(Silences.longer(silence.copy(endsAt = null), Duration.ofHours(4)))
  }

  @Test
  fun theFirstOfTheSilencedAlertsRingsWhenItsLastSilenceEnds() {
    fun silence(id: String, ends: String?) = AmSilence(id, listOf(AmMatcher("alertname", "Crash")), endsAt = ends)
    fun held(vararg by: String) = AmAlert(status = AmStatus(silencedBy = by.toList()))
    val silences = listOf(silence("a", "2026-12-25T02:00:00Z"), silence("b", "2026-12-25T06:00:00Z"), silence("c", "2026-12-25T04:00:00Z"), silence("d", null))
    assertEquals(Instant.parse("2026-12-25T06:00:00Z"), Silences.ringsAgain(listOf(held("a", "b")), silences))
    assertEquals(Instant.parse("2026-12-25T04:00:00Z"), Silences.ringsAgain(listOf(held("a", "b"), held("c")), silences))
    assertNull(Silences.ringsAgain(listOf(held("d"), held("gone")), silences))
  }

  @Test
  fun aSilenceIsByThePersonTheClusterKnows() {
    val hour = Instant.parse("2026-12-05T10:00:00Z")
    val silence = AlertWrite.Silence(listOf(AmMatcher("alertname", "Crash")), hour, hour.plusSeconds(3600), "swap")
    assertTrue(Silences.body(silence, "alice").contains(""""createdBy": "alice (lookout)""""))
    assertTrue(Silences.body(silence).contains(""""createdBy": "lookout""""))
  }

  @Test
  fun aMatcherShowsHowItCompares() {
    assertEquals(listOf("=", "=~", "!=", "!~"), listOf(true, false).flatMap { equal -> listOf(false, true).map { regex -> AmMatcher("a", "b", regex, equal).operator } })
    assertEquals("a!~\"b\"", AmMatcher("a", "b", isRegex = true, isEqual = false).text)
  }

  @Test
  fun escapesWhatARegularExpressionReads() {
    assertEquals("""10\.0\.0\.1:9100""", Silences.escape("10.0.0.1:9100"))
    assertEquals("""a\+b\*c\?\(d\)\|\[e\]\{f\}\^\$\\""", Silences.escape("""a+b*c?(d)|[e]{f}^$\"""))
    assertEquals("plex-0", Silences.escape("plex-0"))
  }

  @Test
  fun switchingToARegularExpressionKeepsWhatItMatches() {
    val exact = AmMatcher("instance", "10.0.0.1:9100")
    val regex = Silences.toggleRegex(exact)
    assertEquals(AmMatcher("instance", """10\.0\.0\.1:9100""", isRegex = true), regex)
    assertEquals(true, Silences.matches(regex, mapOf("instance" to "10.0.0.1:9100")))
    assertEquals(false, Silences.matches(regex, mapOf("instance" to "10a0b0c1:9100")))
    assertEquals(exact, Silences.toggleRegex(regex))
  }

  @Test
  fun anEditedRegularExpressionIsKeptAsTypedWhenSwitchedBack() {
    assertEquals(AmMatcher("pod", "immich-.*"), Silences.toggleRegex(AmMatcher("pod", "immich-.*", isRegex = true)))
  }

  @Test
  fun matchesAsAlertmanagerDoes() {
    val labels = mapOf("pod" to "immich-server-0", "namespace" to "media")
    assertEquals(true, Silences.matches(AmMatcher("pod", "immich-.*", isRegex = true), labels))
    // The whole value must match, not a part of it.
    assertEquals(false, Silences.matches(AmMatcher("pod", "immich", isRegex = true), labels))
    assertEquals(false, Silences.matches(AmMatcher("pod", "immich-.*"), labels))
    // An absent label is an empty value.
    assertEquals(false, Silences.matches(AmMatcher("node", "wasabi"), labels))
    assertEquals(true, Silences.matches(AmMatcher("node", ""), labels))
    assertEquals(true, Silences.matches(AmMatcher("node", "wasabi", isEqual = false), labels))
    assertEquals(false, Silences.matches(AmMatcher("pod", "immich-.*", isRegex = true, isEqual = false), labels))
    assertNull(Silences.matches(AmMatcher("pod", "immich-(", isRegex = true), labels))
  }

  @Test
  fun countsTheAlertsEveryMatcherCovers() {
    val alerts =
      listOf(
        alert("alertname" to "Crash", "namespace" to "media", "pod" to "a"),
        alert("alertname" to "Crash", "namespace" to "media", "pod" to "b"),
        alert("alertname" to "Crash", "namespace" to "db", "pod" to "c"),
        alert("alertname" to "Memory", "node" to "n1"),
      )
    assertEquals(1, Silences.coverage(Silences.matchersOf(alerts[0].labels), alerts))
    assertEquals(2, Silences.coverage(listOf(AmMatcher("alertname", "Crash"), AmMatcher("namespace", "media")), alerts))
    assertEquals(3, Silences.coverage(listOf(AmMatcher("pod", "[abc]", isRegex = true)), alerts))
    assertEquals(0, Silences.coverage(listOf(AmMatcher("alertname", "Gone")), alerts))
    assertEquals(4, Silences.coverage(emptyList(), alerts))
    assertNull(Silences.coverage(listOf(AmMatcher("pod", "[", isRegex = true)), alerts))
  }

  @Test
  fun tellsWhatKeepsASilenceFromBeingSent() {
    val one = listOf(AmMatcher("alertname", "Crash"))
    val hour = Duration.ofHours(1)
    assertNull(Silences.problem(one, hour, "maintenance"))
    assertEquals(SilenceProblem.NO_MATCHER, Silences.problem(emptyList(), hour, "maintenance"))
    assertEquals(SilenceProblem.BAD_REGEX, Silences.problem(listOf(AmMatcher("pod", "(", isRegex = true)), hour, "maintenance"))
    assertEquals(SilenceProblem.MATCHES_EMPTY, Silences.problem(listOf(AmMatcher("pod", ".*", isRegex = true), AmMatcher("node", "")), hour, "maintenance"))
    assertEquals(SilenceProblem.BAD_DURATION, Silences.problem(one, null, "maintenance"))
    assertEquals(SilenceProblem.NO_COMMENT, Silences.problem(one, hour, "  "))
  }

  @Test
  fun readsDurationsAsAlertmanagerWritesThem() {
    assertEquals(Duration.ofMinutes(90), Silences.parseDuration("90m"))
    assertEquals(Duration.ofMinutes(150), Silences.parseDuration(" 2h 30m "))
    assertEquals(Duration.ofDays(3), Silences.parseDuration("3D"))
    assertEquals(Duration.ofDays(7), Silences.parseDuration("1w"))
    assertNull(Silences.parseDuration(""))
    assertNull(Silences.parseDuration("2"))
    assertNull(Silences.parseDuration("2 hours"))
    assertNull(Silences.parseDuration("0m"))
    assertNull(Silences.parseDuration("-1h"))
    assertNull(Silences.parseDuration("500d"))
    assertNull(Silences.parseDuration("99999999999999999999h"))
  }

  @Test
  fun theBodyReadsAMatcherPerLine() {
    val silence = AlertWrite.Silence(listOf(AmMatcher("alertname", "Crash"), AmMatcher("pod", "a\"b.*", isRegex = true)), Instant.parse("2026-12-05T10:00:00Z"), Instant.parse("2026-12-05T14:00:00Z"), "say \"why\"")
    assertEquals(
      """
      {
        "matchers": [
          {"name": "alertname", "value": "Crash", "isRegex": false, "isEqual": true},
          {"name": "pod", "value": "a\"b.*", "isRegex": true, "isEqual": true}
        ],
        "startsAt": "2026-12-05T10:00:00Z",
        "endsAt": "2026-12-05T14:00:00Z",
        "createdBy": "lookout",
        "comment": "say \"why\""
      }
      """
        .trimIndent(),
      Silences.body(silence),
    )
  }

  @Test
  fun theSilenceRequestIsWhatApiV2Takes() {
    val silence =
      AlertWrite.Silence(
        listOf(AmMatcher("alertname", "Crash"), AmMatcher("pod", "immich-.*", isRegex = true)),
        Instant.parse("2026-12-05T10:00:00Z"),
        Instant.parse("2026-12-05T14:00:00Z"),
        " node swap, back at two \n",
      )
    val sent = Silences.request(am, silence)
    assertEquals("POST", sent.method)
    assertEquals("/api/v1/namespaces/monitoring/services/alertmanager-operated:9093/proxy/api/v2/silences", sent.path)
    val body = KubeClient.json.decodeFromString(JsonObject.serializer(), sent.body!!)
    assertEquals(setOf("matchers", "startsAt", "endsAt", "createdBy", "comment"), body.keys)
    assertEquals("2026-12-05T10:00:00Z", body.getValue("startsAt").jsonPrimitive.content)
    assertEquals("2026-12-05T14:00:00Z", body.getValue("endsAt").jsonPrimitive.content)
    assertEquals("lookout", body.getValue("createdBy").jsonPrimitive.content)
    assertEquals("node swap, back at two", body.getValue("comment").jsonPrimitive.content)
    assertEquals(silence.matchers, KubeClient.json.decodeFromJsonElement(ListSerializer(AmMatcher.serializer()), body.getValue("matchers")))
    // Every field of a matcher is written, the defaults too: the API requires them.
    assertEquals(setOf("name", "value", "isRegex", "isEqual"), body.getValue("matchers").jsonArray[0].jsonObject.keys)
  }

  @Test
  fun expiringDeletesTheSilenceByItsId() {
    val sent = Silences.request(am, AlertWrite.Expire("0c2f6b2e-8a51-4f0e-9d3a-6f1d0e3f9a11"))
    assertEquals("DELETE", sent.method)
    assertEquals("/api/v1/namespaces/monitoring/services/alertmanager-operated:9093/proxy/api/v2/silence/0c2f6b2e-8a51-4f0e-9d3a-6f1d0e3f9a11", sent.path)
    assertNull(sent.body)
    assertThrows(TxtException::class.java) { Silences.request(am, AlertWrite.Expire("../../pods")) }
  }
}
