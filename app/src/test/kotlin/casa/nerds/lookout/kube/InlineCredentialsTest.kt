package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The credentials kinds other than a Secret hold in clear: masked wherever the object is shown, whole only behind Show. */
class InlineCredentialsTest {

  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private val user: JsonObject = obj(javaClass.getResource("/monitoring/vmuser-ingest.json")!!.readText())

  private val licensed =
    obj(
      """
      {"apiVersion": "operator.victoriametrics.com/v1beta1", "kind": "VMSingle",
       "metadata": {"name": "main", "namespace": "mon", "resourceVersion": "7",
         "annotations": {"kubectl.kubernetes.io/last-applied-configuration": "{\"spec\":{\"license\":{\"key\":\"fake-license-key\"}}}"}},
       "spec": {"retentionPeriod": "1", "license": {"key": "fake-license-key"}}}
      """
    )

  @Test
  fun theKindsThatHoldCredentialsInClear() {
    assertEquals(listOf(listOf("spec", "password"), listOf("spec", "bearerToken")), InlineCredentials.paths(user))
    assertEquals(listOf(listOf("spec", "license", "key")), InlineCredentials.paths(licensed))
    assertTrue(InlineCredentials.isSpecField(user, "bearerToken"))
    assertFalse(InlineCredentials.isSpecField(user, "username"))
    // The same field of a kind of that name in another group says nothing of a credential.
    assertFalse(InlineCredentials.holds(obj("""{"apiVersion": "example.com/v1", "kind": "VMSingle", "spec": {"license": {"key": "x"}}}""")))
    assertFalse(InlineCredentials.holds(obj("""{"apiVersion": "v1", "kind": "ConfigMap", "data": {"password": "x"}}""")))
  }

  @Test
  fun theYamlTabMasksThemUntilShown() {
    val masked = YamlView.render(licensed)
    assertFalse(masked.contains("fake-license-key"))
    assertTrue(masked.contains("key: \"<hidden>\"") || masked.contains("key: <hidden>"))
    assertTrue(YamlView.render(licensed, redact = false).contains("fake-license-key"))
    assertFalse(YamlView.render(user).contains("not-a-real"))
  }

  @Test
  fun theEditorHidesALicenseKeyAndPutsItBack() {
    val base = YamlEdit.clean(licensed)
    val text = YamlEdit.write(base)
    assertFalse(text.contains("fake-license-key"))
    val read = YamlEdit.read(text.replace("retentionPeriod: \"1\"", "retentionPeriod: \"2\""), base) as YamlRead.Ok
    assertEquals(JsonPrimitive("fake-license-key"), InlineCredentials.at(read.obj, listOf("spec", "license", "key")))
    val patch = ObjectEdits.change(licensed, read.obj)
    assertFalse(patch.body.contains("license"))
  }

  @Test
  fun aRequestThatSetsTheLicenseWholeShowsNoKey() {
    val bare = JsonObject(licensed + ("spec" to obj("""{"retentionPeriod": "1"}""")))
    val patch = ObjectEdits.change(bare, licensed)
    assertTrue(patch.body.contains("fake-license-key"))
    assertFalse(patch.shown.contains("fake-license-key"))
  }

  @Test
  fun theAnnotationFormLeavesTheAppliedCopyOut() {
    assertFalse(YamlView.LAST_APPLIED in ObjectEdits.annotations(user))
    assertFalse(YamlView.LAST_APPLIED in ObjectEdits.annotations(licensed))
  }

  @Test
  fun aCopyLeavesTheCredentialsOutForThePersonToSet() {
    assertEquals(listOf(listOf("spec", "bearerToken")), InlineCredentials.held(user))
    val copy = YamlCreate.duplicate(user)
    assertEquals(null, InlineCredentials.at(copy, listOf("spec", "bearerToken")))
    assertTrue(InlineCredentials.at(copy, listOf("spec", "targetRefs")) != null)
    val text = YamlEdit.write(copy)
    assertFalse(text.contains("not-a-real"))
    assertFalse(text.contains(YamlView.HIDDEN))
    assertFalse(YamlEdit.write(YamlCreate.duplicate(licensed)).contains("fake-license-key"))
    assertEquals(null, InlineCredentials.at(YamlCreate.duplicate(licensed), listOf("spec", "license", "key")))
  }

  @Test
  fun anObjectMadeAgainKeepsThem() {
    val gone = YamlCreate.duplicate(licensed, again = true)
    val text = YamlEdit.write(gone)
    assertFalse(text.contains("fake-license-key"))
    val single = ResourceType("VMSingle", "operator.victoriametrics.com", "v1beta1", "vmsingles", true)
    val made = (YamlCreate.read(text, ApiCatalog(listOf(ApiKind(single, "vmsingle", emptyList()))), "mon", gone) as CreateRead.Ok).objects.single().obj
    assertEquals(gone, made)
    assertFalse(YamlCreate.shown(made).contains("fake-license-key"))
  }

  @Test
  fun aSecretAnObjectOfCrossplaneWritesIsMaskedToo() {
    fun wrapper(kind: String) =
      Json.parseToJsonElement("""{"apiVersion":"kubernetes.m.crossplane.io/v1alpha1","kind":"Object","spec":{"forProvider":{"manifest":{"kind":"$kind","metadata":{"name":"a"},"stringData":{"password":"not-a-real-one"}}}},"status":{"atProvider":{"manifest":{"kind":"$kind","data":{"password":"bm90LWEtcmVhbA=="}}}}}""").jsonObject
    val shown = YamlView.render(wrapper("Secret"), redact = true)
    assertFalse(shown.contains("not-a-real"))
    assertFalse(shown.contains("bm90"))
    assertTrue("the key tells what is there", shown.contains("password"))
    assertFalse(InlineCredentials.holds(wrapper("ConfigMap")))
  }

  @Test
  fun aYamlBeingTypedIsKnownByTheKindItNames() {
    for (kind in listOf("Secret", "VMUser", "VMSingle", "VMAuth")) assertTrue(kind, InlineCredentials.named("apiVersion: v1\nkind: $kind\nmeta"))
    assertTrue("nested, in JSON", InlineCredentials.named("""{"manifest": {"kind": "Secret""""))
    assertFalse(InlineCredentials.named("kind: ConfigMap"))
    assertFalse(InlineCredentials.named("kind: SecretStore"))
  }

  @Test
  fun aYamlBeingTypedShowsACredentialByItsKindOrInAnAddress() {
    assertTrue(InlineCredentials.mayShow("kind: Secret"))
    assertTrue(InlineCredentials.mayShow("kind: ConfigMap\ndata: {a: 'https://web:not-a-real-one@git.example.com'}"))
    assertFalse("its word", InlineCredentials.mayShow("kind: ConfigMap\ndata: {a: 'https://<hidden>@git.example.com'}"))
    assertFalse("its numbered word", InlineCredentials.mayShow("kind: ConfigMap\ndata: {a: 'https://<hidden, login 2>@git.example.com'}"))
  }

  @Test
  fun aCreationShowsNoCredential() {
    val shown = YamlCreate.shown(YamlEdit.clean(user))
    assertFalse(shown.contains("not-a-real"))
    assertTrue(YamlCreate.body(YamlEdit.clean(user)).contains("not-a-real"))
  }
}
