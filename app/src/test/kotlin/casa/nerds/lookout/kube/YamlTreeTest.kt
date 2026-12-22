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

  /** The library is no longer maintained: one file to change on the day it has to go. */
  @Test
  fun oneFileKnowsTheParser() {
    assertEquals(listOf("casa/nerds/lookout/kube/YamlTree.kt"), MainSources.kotlin.filterValues { "charleskorn" in it }.keys.toList())
  }
}
