package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.ui.machines.MachineTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTabTest {
  @Test
  fun aCountedTabIsGrayedOnceReadAndEmpty() {
    assertFalse(PageTab.enabled(0))
  }

  @Test
  fun aCountedTabWithRowsTakesATap() {
    assertTrue(PageTab.enabled(1))
    assertTrue(PageTab.enabled(12))
  }

  @Test
  fun aCountedTabTakesATapWhileItReadsOrWhenItsReadFailed() {
    // Not read yet, or not read at all: nothing says the list is empty.
    assertTrue(PageTab.enabled(null))
  }

  @Test
  fun admissionIsTheLastTabAndOnlyWhenACheckApplies() {
    val all = PageTab.keys(resources = false, instances = false, schema = false, metrics = true, events = true, admission = true)
    assertEquals(listOf(PageTab.OVERVIEW, PageTab.METRICS, PageTab.EVENTS, PageTab.YAML, PageTab.ADMISSION), all)
    assertEquals(listOf(PageTab.OVERVIEW, PageTab.EVENTS, PageTab.YAML), PageTab.keys(resources = false, instances = false, schema = false, metrics = false, events = true, admission = false))
    // A CustomResourceDefinition: its Instances and Schema still come before YAML.
    assertEquals(PageTab.ADMISSION, PageTab.keys(resources = false, instances = true, schema = true, metrics = false, events = true, admission = true).last())
    // An Argo CD Application: its Resources right after the Overview, Admission still last.
    assertEquals(
      listOf(PageTab.OVERVIEW, PageTab.RESOURCES, PageTab.EVENTS, PageTab.YAML, PageTab.ADMISSION),
      PageTab.keys(resources = true, instances = false, schema = false, metrics = false, events = true, admission = true),
    )
  }

  @Test
  fun aMachineShowsAdmissionLastToo() {
    assertEquals(
      listOf(MachineTab.OVERVIEW, MachineTab.PODS, MachineTab.SYSTEM, MachineTab.METRICS, MachineTab.EVENTS, MachineTab.YAML, MachineTab.ADMISSION),
      MachineTab.of(read = true, talos = true, charts = true, admission = true),
    )
    assertEquals(listOf(MachineTab.OVERVIEW, MachineTab.PODS, MachineTab.EVENTS, MachineTab.YAML), MachineTab.of(read = true, talos = false, charts = false, admission = false))
    // Before the Node is read, only what Talos tells.
    assertEquals(listOf(MachineTab.OVERVIEW, MachineTab.SYSTEM), MachineTab.of(read = false, talos = true, charts = false, admission = false))
  }
}
