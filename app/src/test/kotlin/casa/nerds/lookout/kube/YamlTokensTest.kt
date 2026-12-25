package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class YamlTokensTest {

  private fun tokens(text: String) = YamlTokens.of(text).map { text.substring(it.start, it.end) to it.token }

  @Test
  fun keysAndScalars() {
    assertEquals(
      listOf("replicas" to YamlToken.KEY, "3" to YamlToken.NUMBER, "paused" to YamlToken.KEY, "false" to YamlToken.LITERAL, "image" to YamlToken.KEY, "nginx:1.27" to YamlToken.STRING),
      tokens("replicas: 3\npaused: false\nimage: nginx:1.27"),
    )
  }

  @Test
  fun listItemsAndNestedKeys() {
    assertEquals(
      listOf("ports" to YamlToken.KEY, "-" to YamlToken.PUNCT, "name" to YamlToken.KEY, "http" to YamlToken.STRING, "port" to YamlToken.KEY, "80" to YamlToken.NUMBER),
      tokens("ports:\n  - name: http\n    port: 80"),
    )
  }

  @Test
  fun quotedTextWithAColonIsAString() {
    assertEquals(listOf("message" to YamlToken.KEY, "\"a: b\"" to YamlToken.STRING), tokens("message: \"a: b\""))
    assertEquals(listOf("-" to YamlToken.PUNCT, "\"x: y\"" to YamlToken.STRING), tokens("- \"x: y\""))
  }

  @Test
  fun hiddenSecretsAndEmptyCollections() {
    assertEquals(listOf("data" to YamlToken.KEY, "token" to YamlToken.KEY, "<hidden>" to YamlToken.HIDDEN, "labels" to YamlToken.KEY, "{}" to YamlToken.PUNCT), tokens("data:\n  token: <hidden>\nlabels: {}"))
    assertEquals(listOf("host" to YamlToken.KEY, "<hidden, item 2>" to YamlToken.HIDDEN), tokens("host: <hidden, item 2>"))
    assertEquals(listOf("host" to YamlToken.KEY, "<hidden, new value>" to YamlToken.HIDDEN), tokens("host: <hidden, new value>"))
  }

  @Test
  fun urlsStayValues() {
    assertEquals(listOf("url" to YamlToken.KEY, "https://x.y/z" to YamlToken.STRING), tokens("url: https://x.y/z"))
  }

  @Test
  fun theLinesOfABlockScalarAreText() {
    val yaml = "data:\n  cfg: |\n    upstreams: none\n    # a comment of the file\n\n      - deeper\n  count: 3\nargs:\n- |-\n    key: value\n- true\nlast: >+\n  folded: text\n"
    assertEquals(
      listOf(
        "data" to YamlToken.KEY,
        "cfg" to YamlToken.KEY,
        "|" to YamlToken.PUNCT,
        "upstreams: none" to YamlToken.STRING,
        "# a comment of the file" to YamlToken.STRING,
        "- deeper" to YamlToken.STRING,
        "count" to YamlToken.KEY,
        "3" to YamlToken.NUMBER,
        "args" to YamlToken.KEY,
        "-" to YamlToken.PUNCT,
        "|-" to YamlToken.PUNCT,
        "key: value" to YamlToken.STRING,
        "-" to YamlToken.PUNCT,
        "true" to YamlToken.LITERAL,
        "last" to YamlToken.KEY,
        ">+" to YamlToken.PUNCT,
        "folded: text" to YamlToken.STRING,
      ),
      tokens(yaml),
    )
  }

  @Test
  fun aBlockEndsAtTheFirstLineThatIsNotIndentedPastItsKey() {
    assertEquals(listOf("a" to YamlToken.KEY, "|" to YamlToken.PUNCT, "text" to YamlToken.STRING, "b" to YamlToken.KEY, "1" to YamlToken.NUMBER), tokens("  a: |\n    text\n  b: 1"))
    assertEquals(listOf("-" to YamlToken.PUNCT, "a" to YamlToken.KEY, "|" to YamlToken.PUNCT, "text" to YamlToken.STRING, "b" to YamlToken.KEY, "1" to YamlToken.NUMBER), tokens("- a: |\n    text\n  b: 1"))
  }
}
