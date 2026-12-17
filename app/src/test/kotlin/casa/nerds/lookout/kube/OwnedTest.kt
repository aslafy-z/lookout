package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ObjectKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedTest {

  private val objects =
    listOf(
      IndexedObject("StatefulSet", "db", "pg", uid = "s", owners = listOf("c")),
      IndexedObject("Pod", "db", "pg-0", uid = "p0", owners = listOf("s"), problem = "CrashLoopBackOff"),
      IndexedObject("Pod", "db", "pg-1", uid = "p1", owners = listOf("s")),
      IndexedObject("Service", "db", "pg-rw", uid = "v", owners = listOf("c")),
      IndexedObject("Secret", "db", "pg-app", uid = "x", owners = listOf("other")),
      // A cycle of owners is followed once.
      IndexedObject("ConfigMap", "db", "loop", uid = "l", owners = listOf("l", "c")),
    )

  @Test
  fun anOwnerHasWhatItOwnsAtAnyDepth() {
    val m = Owned.of("c", objects)!!
    // Worst first: the failing pod, then the rest.
    assertEquals("Pod/pg-0", m.rows.first().let { "${it.kind}/${it.name}" })
    assertEquals(setOf("StatefulSet/pg", "Pod/pg-0", "Pod/pg-1", "Service/pg-rw", "ConfigMap/loop"), m.rows.map { "${it.kind}/${it.name}" }.toSet())
    assertEquals(RowHealth.FAIL, m.rows.first().health)
    assertEquals(1, m.counts[ManagedFilter.LOOK])
    assertEquals(ObjectKey("StatefulSet", "db", "pg", null), m.rows.single { it.kind == "StatefulSet" }.target)
    assertEquals("apps", m.rows.single { it.kind == "StatefulSet" }.group)
  }

  @Test
  fun anObjectThatOwnsNothingHasNoTab() {
    assertNull(Owned.of("nobody", objects))
    assertNull(Owned.of("", objects))
  }

  @Test
  fun onlyACustomKindHasTheTab() {
    assertTrue(Owned.reads("Cluster", "postgresql.cnpg.io"))
    // A page of a built-in kind names no group.
    assertFalse(Owned.reads("Deployment", null))
    assertFalse(Owned.reads("Pod", ""))
    assertFalse(Owned.reads("Deployment", "apps"))
    assertFalse(Owned.reads("StorageClass", "storage.k8s.io"))
    assertFalse(Owned.reads("ControllerRevision", "apps"))
    // A kind named like a built-in one in another group is custom.
    assertTrue(Owned.reads("Job", "example.com"))
  }
}
