package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Specs below are what `talosctl get -o yaml` printed on a Talos 1.14 machine, four spaces to a level. */
class YamlFieldsTest {

  @Test
  fun plainFieldsAreRowsInTheServersOrder() {
    val rows = YamlFields.of("address: 10.58.0.2/24\nlocal: 10.58.0.2\nlinkIndex: 2\nlinkName: eth0\nfamily: inet4\n")
    assertEquals(listOf("address", "local", "linkIndex", "linkName", "family"), rows.map { it.key })
    assertEquals(listOf("10.58.0.2/24", "10.58.0.2", "2", "eth0", "inet4"), rows.map { it.value })
    assertTrue(rows.all { it.nested == null })
  }

  @Test
  fun aNestedObjectIsFoldedWithItsYamlAndItsSize() {
    val spec =
      "stage: running\n" +
        "status:\n" +
        "    ready: false\n" +
        "    unmetConditions:\n" +
        "        - name: services\n" +
        "          reason: kubelet not running, etcd not running\n" +
        "        - name: nodeReady\n" +
        "          reason: node \"lookout-depth-controlplane-1\" status is not available\n" +
        "            yet\n"
    val rows = YamlFields.of(spec)
    assertEquals(YamlField("stage", "running"), rows[0])
    val status = rows[1]
    assertEquals("status", status.key)
    assertNull(status.value)
    assertEquals(2, status.size)
    assertFalse(status.list)
    assertTrue(status.nested!!.startsWith("ready: false\nunmetConditions:\n    - name: services\n"))
    assertTrue(status.nested.endsWith("\n        yet"))
  }

  @Test
  fun aListOfValuesIsOneRowAndAListOfObjectsIsFolded() {
    val spec = "dnsServers:\n    - 1.1.1.1\n    - 8.8.8.8\nroutes:\n    - gateway: 10.0.0.1\n      metric: 1024\n    - gateway: 10.0.0.2\n      metric: 2048\nsearch: []\n"
    val rows = YamlFields.of(spec)
    assertEquals(YamlField("dnsServers", "1.1.1.1, 8.8.8.8"), rows[0])
    assertEquals(YamlField("routes", nested = "- gateway: 10.0.0.1\n  metric: 1024\n- gateway: 10.0.0.2\n  metric: 2048", size = 2, list = true), rows[1])
    assertEquals(YamlField("search", "[]"), rows[2])
  }

  @Test
  fun emptyAndNullValuesStayRows() {
    val rows = YamlFields.of("labels: {}\nowner: null\nname: \"\"\n")
    assertEquals(listOf(YamlField("labels", "{}"), YamlField("owner", "null"), YamlField("name", "")), rows)
  }

  @Test
  fun aValueThatLooksLikeAKeyIsNotSplit() {
    val rows = YamlFields.of("endpoint: '[2001:db8::1]:51820'\ncomment: \"a: b\"\n")
    assertEquals(listOf(YamlField("endpoint", "[2001:db8::1]:51820"), YamlField("comment", "a: b")), rows)
  }

  @Test
  fun aBlockOfTextIsOneValue() {
    val rows = YamlFields.of("message: |\n    first line\n    second line\nready: true\n")
    assertEquals("first line\nsecond line\n", rows[0].value)
    assertEquals(YamlField("ready", "true"), rows[1])
  }

  @Test
  fun anObjectWrittenOnOneLineKeepsItsText() {
    val rows = YamlFields.of("limits: {cpu: 2, memory: 1Gi}\n")
    assertEquals(YamlField("limits", nested = "{cpu: 2, memory: 1Gi}", size = 2), rows.single())
  }

  @Test
  fun whatIsNotAMappingGivesNoRows() {
    assertTrue(YamlFields.of("").isEmpty())
    assertTrue(YamlFields.of("- a\n- b\n").isEmpty())
    assertTrue(YamlFields.of("just text\n").isEmpty())
    assertTrue(YamlFields.of("a: [unclosed\n").isEmpty())
  }
}
