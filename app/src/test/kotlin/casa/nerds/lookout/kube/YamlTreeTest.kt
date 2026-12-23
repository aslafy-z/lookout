package casa.nerds.lookout.kube

import casa.nerds.lookout.text.MainSources
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlTreeTest {

  @Serializable private data class Item(val name: String, val size: Int = 0)

  @Serializable private data class Doc(val items: List<Item> = emptyList())

  private fun unread(block: () -> Unit): YamlUnread = runCatching(block).exceptionOrNull() as YamlUnread

  @Test
  fun aTextIsATreeThatKnowsItsPlaces() {
    val root = YamlTree.parse("a: 1\nb:\n  - x\n  - ~\nc: !!str 2\n") as YamlTree.Mapping
    assertEquals(listOf("a", "b", "c"), root.entries.map { it.first.content })
    assertEquals(YamlTree.Scalar("1", 1, 4), root["a"])
    assertEquals(2, root.key("b")?.line)
    val list = root["b"] as YamlTree.Sequence
    assertEquals("x", (list.items[0] as YamlTree.Scalar).content)
    assertTrue(list.items[1] is YamlTree.Null)
    assertEquals("2", ((root["c"] as YamlTree.Tagged).inner as YamlTree.Scalar).content)
    assertNull(root["d"])
    assertNull("a list is no text", root.text("b"))
  }

  @Test
  fun aTextIsDecodedWithItsTree() {
    val (doc, tree) = YamlTree.decode("items:\n  - name: a\n    size: 3\n    other: x\n", Doc.serializer())
    assertEquals(Doc(listOf(Item("a", 3))), doc)
    assertEquals(1, tree.line)
  }

  @Test
  fun aTextThatCannotBeReadSaysWhyAndWhere() {
    assertEquals(YamlUnread.Reason.EMPTY, unread { YamlTree.parse("") }.reason)
    val syntax = unread { YamlTree.parse("a: 1\nb: [\n") }
    assertEquals(YamlUnread.Reason.SYNTAX, syntax.reason)
    assertTrue("line ${syntax.line}", syntax.line in 2..3)
    val missing = unread { YamlTree.decode("items:\n  - size: 3\n", Doc.serializer()) }
    assertEquals(YamlUnread.Reason.MISSING to "name", missing.reason to missing.field)
    assertEquals(2, missing.line)
    val field = unread { YamlTree.decode("items:\n  - name: a\n    size: big\n", Doc.serializer()) }
    assertEquals(YamlUnread.Reason.FIELD, field.reason)
    assertTrue(field.field, field.field!!.contains("size"))
    assertEquals(YamlUnread.Reason.FIELD, unread { YamlTree.parse("a: 1\na: 2\n") }.reason)
    assertEquals(YamlUnread.Reason.OTHER to null, unread { YamlTree.parse("%YAML 2.0\n---\na: 1\n") }.let { it.reason to it.line })
  }

  @Test
  fun aTextIsReadAsKubectlReadsIt() {
    fun a(text: String) = (YamlTree.parse(text) as YamlTree.Mapping)["a"]
    assertEquals("the last line of a block ends with a line break, written or not", "b\n", (a("a: |\n  b") as YamlTree.Scalar).content)
    assertEquals("a tab may part a value from its key", YamlTree.Scalar("b", 1, 4), a("a:\tb"))
    assertTrue(a("a: ''") is YamlTree.Scalar)
    assertTrue(a("a:") is YamlTree.Null)
    assertEquals(YamlUnread.Reason.SYNTAX, unread { YamlTree.parse("a: 1\n---\nb: 2\n") }.reason)
    assertEquals(YamlUnread.Reason.SYNTAX, unread { YamlTree.parse("? [x]\n: 1\n") }.reason)
  }

  /** A few lines of anchors can stand for a tree without end. */
  @Test
  fun anAnchorIsRefusedWhereItIs() {
    val anchor = unread { YamlTree.parse("a:\n  - &x b\n  - *x\n") }
    assertEquals(Triple(YamlUnread.Reason.FIELD, 2, "a[0]"), Triple(anchor.reason, anchor.line, anchor.field))
  }

  @Test
  fun aFailureNeverQuotesTheText() {
    val said = unread { YamlTree.parse("token: abc\nkey: 'secret\nother: x\n") }.said
    assertTrue(said, "secret" !in said && "abc" !in said)
  }

  @Serializable private data class Kinds(val on: Boolean = false, val big: Long = 0, val part: Double = 0.0, val by: Map<String, Item> = emptyMap(), val list: List<String> = listOf("none"), val note: String? = "none")

  @Test
  fun eachValueIsReadAsItsType() {
    fun read(text: String) = YamlTree.decode(text, Kinds.serializer()).first
    assertEquals(Kinds(true, 255, 1.5, mapOf("x" to Item("n", 2)), listOf("1", "true"), null), read("on: True\nbig: 0xff\npart: 1.5\nby: {x: {name: n, size: 2}}\nlist: [1, true]\nnote: ~\n"))
    // `kubectl config view` writes a list it has nothing for as null.
    assertEquals(Kinds(), read("list: null\nby:\nbig: ~\n"))
    assertEquals("a tag says no more than the field", Kinds(big = 3), read("big: !!str 3\n"))
    for ((text, field) in listOf("on: yes" to "on", "by: [x]" to "by", "by: {x: 1}" to "by.x", "list: [[a]]" to "list[0]", "- a" to "<root>")) {
      val e = unread { read(text) }
      assertEquals(text, YamlUnread.Reason.FIELD to field, e.reason to e.field)
    }
  }

  @Test
  fun oneFileKnowsTheParser() {
    assertEquals(listOf("casa/nerds/lookout/kube/YamlTree.kt"), MainSources.kotlin.filterValues { "snakeyaml" in it }.keys.toList())
  }

  @Test
  fun aTextPastedWithOneSpaceBeforeItsFirstLineNamesTheLine() {
    val e = org.junit.Assert.assertThrows(YamlUnread::class.java) { YamlTree.parse(" apiVersion: v1\nkind: Pod\n") }
    assertEquals(2, e.line)
    assertTrue(e.said, "indentation" in e.said)
  }
}
