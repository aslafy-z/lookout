package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.FluxWrites
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The CRDs under `crd/` were read from a running cluster and trimmed to the storage version and
 * to the schema of `spec` one level deep.
 */
class SchemaFieldsTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  private fun crd(name: String): JsonObject = obj(javaClass.getResource("/crd/$name.json")!!.readText())

  private val certificate = SchemaFields.fromCrd(crd("certificates.cert-manager.io"), "v1")
  private val database = SchemaFields.fromCrd(crd("clusters.postgresql.cnpg.io"), "v1")

  @Test
  fun aCertificateOffersItsPlainFieldsAndNoObjectOrList() {
    assertEquals(
      listOf("commonName", "duration", "encodeUsagesInRequest", "isCA", "literalSubject", "renewBefore", "renewBeforePercentage", "revisionHistoryLimit", "secretName", "signatureAlgorithm"),
      certificate.map { it.name },
    )
    val byName = certificate.associateBy { it.name }
    assertEquals(SchemaField.Type.BOOLEAN, byName.getValue("isCA").type)
    assertEquals(SchemaField.Type.INTEGER, byName.getValue("revisionHistoryLimit").type)
    assertEquals(SchemaField.Type.TEXT, byName.getValue("duration").type)
    val algorithm = byName.getValue("signatureAlgorithm")
    assertEquals(SchemaField.Type.CHOICE, algorithm.type)
    assertEquals(listOf("SHA256WithRSA", "SHA384WithRSA", "SHA512WithRSA", "ECDSAWithSHA256", "ECDSAWithSHA384", "ECDSAWithSHA512", "PureEd25519"), algorithm.choices)
    assertTrue(byName.getValue("secretName").required)
    assertFalse(byName.getValue("isCA").required)
  }

  @Test
  fun theHelpIsTheFirstParagraphOfTheDescriptionOnOneLine() {
    val help = certificate.first { it.name == "isCA" }.help
    assertTrue(help, help.startsWith("Requested basic constraints isCA value."))
    assertFalse('\n' in help)
    assertTrue(certificate.all { it.help.length <= 321 })
  }

  @Test
  fun aDatabaseClusterKeepsDefaultsAndBoundsAndLeavesOutWhatIsSetOnce() {
    val byName = database.associateBy { it.name }
    val instances = byName.getValue("instances")
    assertEquals(SchemaField.Type.INTEGER, instances.type)
    assertEquals(1L, instances.minimum)
    assertEquals("1", instances.default)
    assertTrue(instances.required)
    assertEquals(listOf("error", "warning", "info", "debug", "trace"), byName.getValue("logLevel").choices)
    assertEquals("info", byName.getValue("logLevel").default)
    assertEquals("true", byName.getValue("enablePDB").default)
    // `self == oldSelf` holds the service account to the name it was created with.
    assertNull(byName["serviceAccountName"])
    assertNull(byName["postgresql"])
    assertNull(byName["affinity"])
  }

  @Test
  fun theFormOffersWhatTheObjectSetsFirstThenSwitchesChoicesNumbersAndText() {
    val cluster = obj("""{"spec":{"instances":3,"imageName":"postgres:17","storage":{"size":"1Gi"}}}""")
    val offered = SchemaFields.offered(database, cluster)
    assertEquals(SchemaFields.LIMIT, offered.size)
    assertEquals(listOf("instances", "imageName", "enablePDB", "enableSuperuserAccess", "logLevel", "primaryUpdateMethod", "primaryUpdateStrategy", "failoverDelay"), offered.take(8).map { it.name })
    assertEquals("3", SchemaFields.value(cluster, offered[0]))
    assertNull(SchemaFields.value(cluster, offered[2]))
  }

  @Test
  fun aFieldAnActionOfThePageChangesIsNotOffered() {
    val taken = SchemaFields.taken(listOf(FluxWrites.Suspend("/x", "flux-system", "apps", FluxWrites.Of.KUSTOMIZATION, suspend = true)), "kustomize.toolkit.fluxcd.io", "Kustomization")
    assertEquals(setOf("suspend"), taken)
    assertEquals(setOf("paused", "replicas"), SchemaFields.taken(listOf(WriteAction.RolloutPause("web", "shop", pause = true)), "apps", "Deployment"))
    val fields = listOf(SchemaField("suspend", SchemaField.Type.BOOLEAN), SchemaField("interval", SchemaField.Type.TEXT))
    assertEquals(listOf("interval"), SchemaFields.offered(fields, obj("""{"spec":{"suspend":false}}"""), taken).map { it.name })
  }

  private val openApi =
    obj(
      """
      {"components":{"schemas":{
        "io.k8s.api.batch.v1.CronJob":{"type":"object","x-kubernetes-group-version-kind":[{"group":"batch","kind":"CronJob","version":"v1"}],
          "properties":{"spec":{"allOf":[{"${'$'}ref":"#/components/schemas/io.k8s.api.batch.v1.CronJobSpec"}],"default":{}},"status":{"type":"object"}}},
        "io.k8s.api.batch.v1.CronJobSpec":{"type":"object","required":["schedule","jobTemplate"],"properties":{
          "concurrencyPolicy":{"type":"string","description":"Specifies how to treat concurrent executions of a Job.","enum":["Allow","Forbid","Replace"]},
          "jobTemplate":{"allOf":[{"${'$'}ref":"#/components/schemas/io.k8s.api.batch.v1.JobTemplateSpec"}]},
          "schedule":{"type":"string","default":"","description":"The schedule in Cron format."},
          "startingDeadlineSeconds":{"type":"integer","format":"int64"},
          "suspend":{"type":"boolean"},
          "lastSeen":{"type":"string","format":"date-time"},
          "ratio":{"type":"number"},
          "old":{"type":"string","description":"Deprecated: use schedule."},
          "zone":{"type":"string","description":"The zone. This field is immutable."}}},
        "io.example.v1.Widget":{"type":"object","x-kubernetes-group-version-kind":[{"group":"example.com","kind":"Widget","version":"v1"}],
          "properties":{"spec":{"type":"object","properties":{"interval":{"type":"string","pattern":"^([0-9]+(\\.[0-9]+)?(ms|s|m|h))+${'$'}"},"size":{"type":"integer","minimum":1,"maximum":9}}}}}
      }}}
      """
    )

  @Test
  fun aBuiltInKindIsReadThroughTheSchemaItsSpecPointsTo() {
    val fields = SchemaFields.fromOpenApi(openApi, "batch", "v1", "CronJob")
    assertEquals(listOf("concurrencyPolicy", "schedule", "startingDeadlineSeconds", "suspend"), fields.map { it.name })
    assertTrue(fields.first { it.name == "schedule" }.required)
    assertEquals(emptyList<SchemaField>(), SchemaFields.fromOpenApi(openApi, "batch", "v1", "Job"))
  }

  @Test
  fun aCustomKindIsReadFromTheOpenApiDocumentOfItsGroup() {
    val fields = SchemaFields.fromOpenApi(openApi, "example.com", "v1", "Widget")
    assertEquals(listOf(SchemaField("interval", SchemaField.Type.TEXT, pattern = "^([0-9]+(\\.[0-9]+)?(ms|s|m|h))+$"), SchemaField("size", SchemaField.Type.INTEGER, minimum = 1, maximum = 9)), fields)
    assertEquals("/openapi/v3/apis/example.com/v1", SchemaFields.openApiPath("example.com", "v1"))
    assertEquals("/openapi/v3/api/v1", SchemaFields.openApiPath("", "v1"))
  }

  @Test
  fun aCrdWithoutASchemaForTheVersionOffersNothing() {
    assertEquals(emptyList<SchemaField>(), SchemaFields.fromCrd(crd("certificates.cert-manager.io"), "v1alpha2"))
    assertEquals(emptyList<SchemaField>(), SchemaFields.fromCrd(obj("""{"spec":{"versions":[{"name":"v1","schema":{"openAPIV3Schema":{"type":"object","x-kubernetes-preserve-unknown-fields":true}}}]}}"""), "v1"))
  }
}
