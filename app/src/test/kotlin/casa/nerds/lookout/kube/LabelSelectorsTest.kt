package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelSelectorsTest {

  @Test
  fun aSelectorReadsAsTheApiTakesIt() {
    val selector =
      KubeClient.json.parseToJsonElement(
        """{"matchLabels":{"app":"web","tier":"front"},"matchExpressions":[
          {"key":"track","operator":"In","values":["stable","canary"]},
          {"key":"env","operator":"NotIn","values":["dev"]},
          {"key":"team","operator":"Exists"},
          {"key":"legacy","operator":"DoesNotExist"}]}"""
      )
    assertEquals("app=web,tier=front,track in (stable,canary),env notin (dev),team,!legacy", LabelSelectors.query(selector))
  }

  @Test
  fun aSelectorThatNarrowsNothingIsNone() {
    assertNull(LabelSelectors.query(null))
    assertNull(LabelSelectors.query(KubeClient.json.parseToJsonElement("{}")))
    // An operator not known here cannot be written as a query: the caller reads wider and filters.
    assertNull(LabelSelectors.query(KubeClient.json.parseToJsonElement("""{"matchExpressions":[{"key":"a","operator":"Gt","values":["1"]}]}""")))
  }
}
