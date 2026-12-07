package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonPatchTest {

  private fun json(text: String) = KubeClient.json.parseToJsonElement(text)

  private fun ops(from: String, to: String) = JsonPatch.diff(json(from), json(to))

  /** The patch from [from] to [to], after checking that it does turn one into the other. */
  private fun checked(from: String, to: String): List<String> {
    val patch = ops(from, to)
    assertEquals(json(to), patch.fold(json(from), ::apply))
    return patch.map { it.json().toString() }
  }

  @Test
  fun anEditThatChangesNothingGivesNoOperation() {
    assertTrue(ops("""{"a":1,"b":{"c":[1,2,{"d":null}]}}""", """{"b":{"c":[1,2,{"d":null}]},"a":1}""").isEmpty())
  }

  @Test
  fun aScalarIsReplacedWhereItIs() {
    assertEquals(listOf("""{"op":"replace","path":"/spec/replicas","value":3}"""), checked("""{"spec":{"replicas":2,"paused":false}}""", """{"spec":{"replicas":3,"paused":false}}"""))
    assertEquals(listOf("""{"op":"replace","path":"/data/greeting","value":"hi"}"""), checked("""{"data":{"greeting":"hello","other":"kept"}}""", """{"data":{"greeting":"hi","other":"kept"}}"""))
  }

  @Test
  fun aValueThatChangesTypeIsReplacedWhole() {
    assertEquals(listOf("""{"op":"replace","path":"/a","value":{"b":1}}"""), checked("""{"a":"text"}""", """{"a":{"b":1}}"""))
    assertEquals(listOf("""{"op":"replace","path":"/a","value":null}"""), checked("""{"a":[1]}""", """{"a":null}"""))
  }

  @Test
  fun nestedMapsAreWalkedToTheFieldsThatDiffer() {
    assertEquals(
      listOf(
        """{"op":"remove","path":"/spec/template/metadata/labels/old"}""",
        """{"op":"replace","path":"/spec/template/metadata/labels/app","value":"shop"}""",
        """{"op":"add","path":"/spec/template/metadata/labels/tier","value":"front"}""",
      ),
      checked(
        """{"spec":{"template":{"metadata":{"labels":{"app":"web","old":"x"}}},"replicas":1}}""",
        """{"spec":{"template":{"metadata":{"labels":{"app":"shop","tier":"front"}}},"replicas":1}}""",
      ),
    )
  }

  @Test
  fun aFieldSetToNullIsNotARemoval() {
    assertEquals(listOf("""{"op":"add","path":"/a","value":null}"""), checked("""{}""", """{"a":null}"""))
    assertEquals(listOf("""{"op":"remove","path":"/a"}"""), checked("""{"a":null}""", """{}"""))
  }

  @Test
  fun aWholeMapAddedOrRemovedIsOneOperation() {
    assertEquals(listOf("""{"op":"add","path":"/data","value":{"a":"1","b":"2"}}"""), checked("""{"kind":"ConfigMap"}""", """{"kind":"ConfigMap","data":{"a":"1","b":"2"}}"""))
    assertEquals(listOf("""{"op":"remove","path":"/data"}"""), checked("""{"kind":"ConfigMap","data":{"a":"1"}}""", """{"kind":"ConfigMap"}"""))
  }

  @Test
  fun aFieldOfOneListItemIsChangedAtItsIndex() {
    assertEquals(
      listOf("""{"op":"replace","path":"/containers/1/image","value":"nginx:1.28"}"""),
      checked(
        """{"containers":[{"name":"a","image":"x"},{"name":"web","image":"nginx:1.27"},{"name":"z","image":"y"}]}""",
        """{"containers":[{"name":"a","image":"x"},{"name":"web","image":"nginx:1.28"},{"name":"z","image":"y"}]}""",
      ),
    )
  }

  @Test
  fun listItemsAreAddedAndRemovedWhereTheyAre() {
    assertEquals(listOf("""{"op":"add","path":"/args/3","value":"d"}"""), checked("""{"args":["a","b","c"]}""", """{"args":["a","b","c","d"]}"""))
    assertEquals(listOf("""{"op":"add","path":"/args/1","value":"x"}"""), checked("""{"args":["a","b","c"]}""", """{"args":["a","x","b","c"]}"""))
    assertEquals(listOf("""{"op":"remove","path":"/args/0"}"""), checked("""{"args":["a","b","c"]}""", """{"args":["b","c"]}"""))
    assertEquals(listOf("""{"op":"remove","path":"/args/2"}""", """{"op":"remove","path":"/args/1"}"""), checked("""{"args":["a","b","c","d"]}""", """{"args":["a","d"]}"""))
    assertEquals(listOf("""{"op":"remove","path":"/args/0"}"""), checked("""{"args":["a"]}""", """{"args":[]}"""))
    assertEquals(listOf("""{"op":"add","path":"/args/0","value":"a"}""", """{"op":"add","path":"/args/1","value":"b"}"""), checked("""{"args":[]}""", """{"args":["a","b"]}"""))
  }

  @Test
  fun aListChangedInSeveralPlacesStillPatchesToTheSame() {
    checked("""{"l":[1,2,3,4,5,6]}""", """{"l":[1,9,8,6]}""")
    checked("""{"l":[1,2,3]}""", """{"l":[3,2,1,0]}""")
    checked("""{"l":[{"a":1},{"b":[1,2]},{"c":3}]}""", """{"l":[{"a":2},{"b":[2]},{"x":1},{"c":3}]}""")
    checked("""{"l":[[1,2],[3]]}""", """{"l":[[1],[3,4],[5]]}""")
    checked("""{"l":["a","a","b"]}""", """{"l":["a","b","b","a"]}""")
  }

  @Test
  fun keysAreEscapedAsJsonPointerHasIt() {
    assertEquals("/metadata/annotations/example.com~1owner", JsonPatch.pointer(listOf("metadata", "annotations", "example.com/owner")))
    assertEquals("/data/a~0b~01~1c", JsonPatch.pointer(listOf("data", "a~b~1/c")))
    assertEquals("", JsonPatch.pointer(emptyList()))
    assertEquals(
      listOf("""{"op":"replace","path":"/metadata/annotations/example.com~1owner","value":"me"}""", """{"op":"add","path":"/metadata/annotations/a~0b","value":"1"}"""),
      checked("""{"metadata":{"annotations":{"example.com/owner":"you"}}}""", """{"metadata":{"annotations":{"example.com/owner":"me","a~b":"1"}}}"""),
    )
    assertEquals(listOf("""{"op":"remove","path":"/data/~01"}"""), checked("""{"data":{"~1":"x","/":"y"}}""", """{"data":{"/":"y"}}"""))
  }

  @Test
  fun theBodyIsOneOperationPerLine() {
    val body = JsonPatch.body(listOf(JsonPatch.test(listOf("metadata", "resourceVersion"), JsonPrimitive("41"))) + ops("""{"data":{"a":"1"}}""", """{"data":{"a":"2"}}"""))
    assertEquals("[\n  {\"op\":\"test\",\"path\":\"/metadata/resourceVersion\",\"value\":\"41\"},\n  {\"op\":\"replace\",\"path\":\"/data/a\",\"value\":\"2\"}\n]", body)
    assertEquals(2, json(body).jsonArray.size)
  }

  @Test
  fun valuesUnderAFieldAreMaskedForShowing() {
    val patch = ops("""{"metadata":{"labels":{"a":"1"}},"data":{"user":"YQ=="}}""", """{"metadata":{"labels":{"a":"2"}},"data":{"user":"Yg==","pass":"cA=="}}""")
    assertEquals(
      listOf(
        """{"op":"replace","path":"/metadata/labels/a","value":"2"}""",
        """{"op":"replace","path":"/data/user","value":"••••••••"}""",
        """{"op":"add","path":"/data/pass","value":"••••••••"}""",
      ),
      JsonPatch.masked(patch, setOf("data", "stringData")).map { it.json().toString() },
    )
    val whole = ops("""{"kind":"Secret"}""", """{"kind":"Secret","data":{"a":"YQ==","b":"Yg=="}}""")
    assertEquals(listOf("""{"op":"add","path":"/data","value":{"a":"••••••••","b":"••••••••"}}"""), JsonPatch.masked(whole, setOf("data", "stringData")).map { it.json().toString() })
  }

  /** What the API server does with one operation, for the ones [JsonPatch.diff] writes. */
  private fun apply(doc: JsonElement, op: PatchOp): JsonElement = edit(doc, op.path.split('/').drop(1).map { it.replace("~1", "/").replace("~0", "~") }, op)

  private fun edit(doc: JsonElement, keys: List<String>, op: PatchOp): JsonElement {
    val key = keys.first()
    val last = keys.size == 1
    return when (doc) {
      is JsonObject ->
        when {
          !last -> JsonObject(doc + (key to edit(doc.getValue(key), keys.drop(1), op)))
          op.op == "remove" -> JsonObject(doc - key).also { check(key in doc) }
          op.op == "replace" -> JsonObject(doc + (key to op.value!!)).also { check(key in doc) }
          else -> JsonObject(doc + (key to op.value!!)).also { check(key !in doc) }
        }
      is JsonArray -> {
        val i = key.toInt()
        val items = doc.toMutableList()
        when {
          !last -> items[i] = edit(items[i], keys.drop(1), op)
          op.op == "remove" -> items.removeAt(i)
          op.op == "replace" -> items[i] = op.value!!
          else -> items.add(i, op.value!!)
        }
        JsonArray(items)
      }
      else -> error("no ${op.path}")
    }
  }
}
