package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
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
