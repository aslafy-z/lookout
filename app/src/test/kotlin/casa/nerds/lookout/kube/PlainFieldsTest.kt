package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The page of a kind Lookout does not know lists the fields of the object. */
class PlainFieldsTest {
  private fun page(json: String) = PlainFields.page(Json.parseToJsonElement(json).jsonObject)

  private fun rows(json: String) = page(json)?.values.orEmpty()

  @Test
  fun aKindWithoutASpecShowsItsOwnFields() {
    val page =
      page(
        """{"apiVersion":"scheduling.k8s.io/v1","kind":"PriorityClass","metadata":{"name":"batch"},
          "value":-10,"globalDefault":false,"preemptionPolicy":"Never","description":"Work that can wait."}"""
      )
    assertEquals("Fields", page?.listTitle?.en())
    assertEquals(true, page?.plain)
    assertEquals(
      listOf("value" to "-10", "globalDefault" to "false", "preemptionPolicy" to "Never", "description" to "Work that can wait."),
      page?.values?.map { it.key to it.value },
    )
  }

  @Test
  fun aSpecIsShownFieldByFieldAndWhatIsNestedFolds() {
    val page =
      page(
        """{"apiVersion":"example.com/v1","kind":"Bucket","metadata":{"name":"photos"},
          "spec":{"region":"eu-west-3","zones":["a","b"],"owner":{"team":"media","mail":"media@example.com"},"rules":[{"days":30}],"selector":{}},
          "status":{"phase":"Ready"}}"""
      )
    assertEquals("Spec", page?.listTitle?.en())
    assertEquals(listOf("region", "zones", "owner", "rules", "selector"), page?.values?.map { it.key })
    assertEquals(listOf("eu-west-3", "a, b", "team: media\nmail: media@example.com", "- days: 30", "{}"), page?.values?.map { it.value })
    assertEquals(listOf(null, null, "2 fields", "1 item", null), page?.values?.map { v -> v.detail?.en().takeIf { v.yaml } })
  }

  @Test
  fun fieldsNextToASpecKeepTheirPlaceAndTheSpecFolds() {
    val rows = rows("""{"apiVersion":"example.com/v1","kind":"Job","metadata":{},"paused":true,"spec":{"paused":false}}""")
    assertEquals(listOf("paused" to "true", "spec" to "paused: false"), rows.map { it.key to it.value })
  }

  @Test
  fun aLongTextSaysHowLongItIsWhileItIsFolded() {
    val row = rows("""{"apiVersion":"v1","kind":"X","metadata":{},"spec":{"script":"one\ntwo\nthree\nfour"}}""").singleOrNull()
    assertEquals(true, row?.folds)
    assertEquals("18 B · 4 lines", row?.detail?.en())
  }

  @Test
  fun whatIsEmptySaysNothing() {
    assertEquals(listOf("size"), rows("""{"apiVersion":"v1","kind":"X","metadata":{},"spec":{"drivers":null,"note":"","size":3}}""").map { it.key })
    assertNull(page("""{"apiVersion":"v1","kind":"X","metadata":{"name":"a"},"status":{"phase":"Ready"}}"""))
    assertNull(page("""{"apiVersion":"v1","kind":"X","metadata":{"name":"a"},"spec":{}}"""))
  }

  @Test
  fun aFieldNamedAsACredentialIsHiddenUntilShown() {
    val rows =
      rows(
        """{"apiVersion":"example.com/v1","kind":"Login","metadata":{},
          "spec":{"user":"ada","password":"a1","apiToken":"b2","clientSecret":"c3","secretName":"login","tokenTTL":"1h","mountToken":true}}"""
      )
    assertEquals(listOf("password", "apiToken", "clientSecret"), rows.filter { it.hidden }.map { it.key })
    assertEquals(listOf("user", "secretName", "tokenTTL", "mountToken"), rows.filterNot { it.hidden }.map { it.key })
  }

  @Test
  fun aCredentialThatHoldsAWordIsHiddenAllTheSame() {
    val address = "postgres://ada:made-up-1@db/web?sslpassword=made-up-2"
    val rows = rows("""{"apiVersion":"example.com/v1","kind":"Login","metadata":{},"spec":{"credentials":"$address","password":"<hidden>"}}""")
    assertEquals(listOf("credentials" to true, "password" to false), rows.map { it.key to it.hidden })
    assertFalse(rows.any { "made-up-1" in it.value.orEmpty() })
  }

  @Test
  fun aCredentialOfAKnownKindIsNotOnThePage() {
    val rows =
      rows(
        """{"apiVersion":"operator.victoriametrics.com/v1beta1","kind":"VMUser","metadata":{},
          "spec":{"username":"ada","password":"not-a-real-one"}}"""
      ) +
        rows(
          """{"apiVersion":"operator.victoriametrics.com/v1beta1","kind":"VMSingle","metadata":{},
            "spec":{"retentionPeriod":"1","license":{"key":"not-a-real-one"}}}"""
        )
    assertEquals(listOf("username", "password", "retentionPeriod", "license"), rows.map { it.key })
    assertFalse(rows.any { it.value.orEmpty().contains("not-a-real-one") })
    // The word that stands for it is no secret: nothing to show.
    assertFalse(rows.any { it.hidden })
  }
}
