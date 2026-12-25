package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Problem.What
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FormChecksTest {
  private val deployment = ResourceTypes.forKind("Deployment")!!

  private val schema =
    KindSchema(
      Json.parseToJsonElement(
          """{"type":"object","properties":{"spec":{"type":"object","properties":{
            "size":{"type":"integer","format":"int32","minimum":1,"maximum":10},
            "code":{"type":"string","pattern":"^[A-Z]+$","maxLength":4},
            "at":{"type":"string","format":"date-time"},
            "every":{"type":"string","format":"duration"},
            "ratio":{"type":"number","minimum":0,"exclusiveMinimum":true},
            "tags":{"type":"array","items":{"type":"string","minLength":2}}}}}}"""
        )
        .jsonObject
    )

  private fun field(vararg path: String, type: ValueType = ValueType.TEXT) = Field(path.toList(), path.last(), type)

  private fun said(field: Field, text: String, type: ResourceType = deployment): What? = FormChecks.problem(type, field, text, FormFields.entryOf(schema, field))?.what

  @Test
  fun theSchemaBoundsAValue() {
    val size = field("spec", "size", type = ValueType.INTEGER)
    assertEquals(listOf(null, null, What.RANGE, What.RANGE, What.NOT_A_NUMBER), listOf("1", "10", "0", "11", "ten").map { said(size, it) })
    assertEquals("1..10", FormChecks.problem(deployment, size, "0", FormFields.entryOf(schema, size))?.detail)
    val code = field("spec", "code")
    assertEquals(listOf(null, What.PATTERN, What.LENGTH), listOf("AB", "ab", "ABCDE").map { said(code, it) })
    val ratio = field("spec", "ratio", type = ValueType.NUMBER)
    assertEquals(listOf(null, What.RANGE), listOf("0.5", "0").map { said(ratio, it) })
    assertEquals(listOf(null, What.LENGTH), listOf("ab", "a").map { said(field("spec", "tags", "[0]"), it) })
  }

  @Test
  fun aFormatIsRead() {
    assertEquals(listOf(null, What.FORMAT), listOf("2026-01-01T00:00:00Z", "today").map { said(field("spec", "at"), it) })
    assertEquals(listOf(null, null, What.FORMAT, What.FORMAT), listOf("1h30m", "0", "5", "5 min").map { said(field("spec", "every"), it) })
  }

  @Test
  fun aNameFollowsTheRuleOfItsKind() {
    assertEquals(listOf(null, null, What.NAME, What.NAME, What.LENGTH), listOf("web", "web.v2", "Web", "web-", "a".repeat(254)).map { said(CreateForm.NAME, it) })
    val service = ResourceTypes.forKind("Service")!!
    assertEquals(listOf(null, What.SHORT_NAME, What.LENGTH), listOf("web", "web.v2", "a".repeat(64)).map { said(CreateForm.NAME, it, service) })
    val set = ResourceTypes.forKind("StatefulSet")!!
    assertEquals(listOf(null, What.SHORT_NAME, What.LENGTH), listOf("db", "db.v2", "a".repeat(64)).map { said(CreateForm.NAME, it, set) })
    val cronJob = ResourceTypes.forKind("CronJob")!!
    assertEquals(listOf(null, null, What.LENGTH), listOf("nightly.v2", "a".repeat(52), "a".repeat(53)).map { said(CreateForm.NAME, it, cronJob) })
    assertEquals(listOf(null, What.LENGTH), listOf("a".repeat(63), "a".repeat(64)).map { said(CreateForm.NAME, it, ResourceTypes.forKind("Job")!!) })
    val role = deployment.copy(kind = "Role", group = "rbac.authorization.k8s.io")
    assertEquals(listOf(null, What.PATTERN), listOf("system:Reader", "a/b").map { said(CreateForm.NAME, it, role) })
  }

  @Test
  fun whatTheServerKeepsInCodeIsCheckedToo() {
    val port = field("spec", "ports", "[0]", "port", type = ValueType.INTEGER)
    assertEquals(listOf(null, What.RANGE, What.RANGE), listOf("80", "0", "70000").map { said(port, it) })
    val target = field("spec", "ports", "[0]", "targetPort", type = ValueType.INTEGER_OR_TEXT)
    assertEquals(listOf(null, null, What.RANGE, What.SHORT_NAME), listOf("http", "8080", "70000", "HTTP").map { said(target, it) })
    val memory = field("limits", "memory", type = ValueType.QUANTITY)
    assertEquals(listOf(null, null, What.QUANTITY, What.QUANTITY), listOf("256Mi", "0.5", "256MB", "lots").map { said(memory, it) })
    assertEquals(What.SPACE, said(field("spec", "image"), "nginx 1"))
    assertEquals(null, said(field("spec", "volumeMounts", "[0]", "mountPath"), "/media/TV Shows"))
    assertEquals(What.RANGE, said(field("spec", "replicas", type = ValueType.INTEGER), "-1"))
  }

  @Test
  fun aLabelIsAKeyAndAValueTheServerTakes() {
    val key = field("spec", "nodeSelector", "{0}", CreateForm.KEY)
    assertEquals(listOf(null, null, What.LABEL, What.LABEL), listOf("app", "kubernetes.io/arch", "a b", "/arch").map { said(key, it) })
    val value = field("spec", "nodeSelector", "{0}")
    assertEquals(listOf(null, What.LABEL, What.LENGTH), listOf("arm64", "a b", "a".repeat(64)).map { said(value, it) })
    val data = ResourceTypes.forKind("ConfigMap")!!
    assertEquals(listOf(null, What.LABEL), listOf("app.conf", "etc/app.conf").map { said(field("data", "{0}", CreateForm.KEY), it, data) })
    assertEquals(null, said(field("data", "{0}"), "any text\nof lines", data))
  }

  @Test
  fun aFieldLeftOutIsNotWrong() {
    assertEquals(null, said(field("spec", "size", type = ValueType.INTEGER).copy(optional = true), " "))
    assertEquals(What.EMPTY, said(field("spec", "code"), " "))
  }
}
