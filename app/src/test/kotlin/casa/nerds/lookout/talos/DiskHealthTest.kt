package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The specs are as Talos 1.15 writes them: a figure that is zero is left out. */
class DiskHealthTest {

  private fun read(yaml: String) = CosiResource(id = "disk", yamlSpec = yaml.trimIndent() + "\n").spec(SmartSpec.serializer())

  private val nvme =
    """
    dev_path: /dev/nvme0n1
    dev_type: nvme
    healthy: true
    power_state: active
    temperature: 38
    power_on_hours: 19500
    power_cycles: 12
    percent_used: 7
    available_spare: 100
    """

  private val sata =
    """
    dev_path: /dev/sda
    dev_type: sata
    healthy: false
    message: 'failing SMART attribute: Reallocated_Sector_Ct'
    power_state: active
    temperature: 41
    power_on_hours: 40080
    attributes:
        - id: 5
          name: Reallocated_Sector_Ct
          current: 5
          worst: 5
          threshold: 10
          raw_value: 1987
          failing: true
        - id: 9
          name: Power_On_Hours
          current: 55
          worst: 55
          threshold: 0
          raw_value: 40080
        - id: 197
          name: Current_Pending_Sector
          current: 100
          worst: 100
          threshold: 0
          raw_value: 1
    """

  @Test
  fun aHealthyDiskTellsItsWear() {
    val disk = read(nvme)
    assertNull(disk.fault)
    assertEquals("nvme0n1", disk.disk)
    assertEquals(listOf("7 % of its life used", "38 °C", "812 d powered on"), disk.facts().map { it.en() })
  }

  @Test
  fun aNewNvmeDiskHasUsedNothingAndOneThatWasNotReadTellsNothing() {
    assertEquals(listOf("0 % of its life used", "2 h powered on"), read("dev_path: /dev/nvme0n1\ndev_type: nvme\nhealthy: true\npower_on_hours: 2").facts().map { it.en() })
    assertEquals(emptyList<String>(), read("dev_path: /dev/nvme0n1\ndev_type: nvme\nhealthy: true").facts().map { it.en() })
    assertEquals(listOf("asleep"), read("dev_path: /dev/sdb\ndev_type: sata\nhealthy: true\nmessage: 'skipped: disk in standby'\npower_state: standby").facts().map { it.en() })
  }

  @Test
  fun aSataDiskFailsByTheAttributesAtTheirLimit() {
    val disk = read(sata)
    assertEquals(DiskFault("sda", attributes = listOf("Reallocated_Sector_Ct")), disk.fault)
    assertEquals("Disk sda fails its check: Reallocated_Sector_Ct at its limit", disk.fault!!.line().en())
    assertEquals(listOf("1987 reallocated sectors", "1 sector to reallocate", "41 °C", "1670 d powered on"), disk.facts().map { it.en() })
  }

  @Test
  fun anAttributeAtItsLimitThatForetellsNothingIsAFactOfAHealthyDisk() {
    val disk = SmartSpec(devPath = "/dev/sda", devType = "sata", attributes = listOf(SmartAttribute(id = 190, name = "Airflow_Temperature_Cel", raw = 47, failing = true)))
    assertNull(disk.fault)
    assertEquals(listOf("Airflow_Temperature_Cel at its limit"), disk.facts().map { it.en() })
  }

  @Test
  fun anNvmeDiskFailsByItsCriticalWarningTheWorstFirst() {
    fun causes(warning: Int) = DiskFault("nvme0n1", warning).causes().en()
    assertEquals("read-only now, reliability degraded, spare space nearly out", causes(1 or 4 or 8))
    assertEquals("temperature out of its range", causes(2))
    assertEquals("the backup of its memory failed, its persistent memory is read-only or unreliable", causes(16 or 32))
    // A bit of a later standard, or a verdict without its cause.
    assertEquals("no cause given", causes(64))
    assertEquals("no cause given", causes(0))
  }

  @Test
  fun aFaultStaysTheSameWhileItsCauseDoes() {
    val before = read(sata).fault!!
    val hotter = read(sata.replace("temperature: 41", "temperature: 52").replace("raw_value: 1987", "raw_value: 2044")).fault!!
    assertEquals(before.key, hotter.key)
    assertNotEquals(before.key, read(sata.replace("- id: 197", "- failing: true\n          id: 197")).fault!!.key)
  }

  @Test
  fun aTemperatureThatComesAndGoesMakesNoOtherFault() {
    val cool = read(sata).fault!!
    val warm = read(sata + "    - id: 194\n          name: Temperature_Celsius\n          failing: true\n")
    assertEquals(cool, warm.fault)
    assertTrue("it is still a fact", "Temperature_Celsius at its limit" in warm.facts().map { it.en() })
    val alone = SmartSpec(devPath = "/dev/sda", healthy = false, attributes = listOf(SmartAttribute(id = 194, name = "Temperature_Celsius", failing = true)))
    assertEquals(listOf("Temperature_Celsius"), alone.fault?.attributes)
    fun key(warning: Int) = DiskFault("nvme0n1", warning).key
    assertEquals(key(4), key(4 or 2))
    assertNotEquals(key(4), key(2))
    assertNotEquals(key(0), key(2))
  }

  @Test
  fun hoursThatHoldAnotherFigureAreLeftOut() {
    assertEquals(emptyList<String>(), SmartSpec(devPath = "/dev/sda", devType = "sata", powerOnHours = 187_608_233_377).facts().map { it.en() })
  }
}
