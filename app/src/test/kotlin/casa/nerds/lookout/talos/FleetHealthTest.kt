package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionGroups
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.kube.trouble
import casa.nerds.lookout.text.en
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetHealthTest {

  private val now = Instant.parse("2026-12-06T12:00:00Z")

  private fun ago(minutes: Long) = now.minus(Duration.ofMinutes(minutes))

  private val healthy = MachineHealth(stage = "running", ready = true, statusSince = ago(600), timeSynced = true, timeSince = ago(600))

  private fun machine(name: String, talos: String? = "v1.14.6", kubelet: String = "v1.36.4", health: MachineHealth? = healthy) = FleetSubject(name, "10.0.0.${name.last()}", talos, kubelet, health)

  private val booting =
    CosiResource(
      id = "machine",
      yamlSpec = "stage: booting\nstatus:\n    ready: false\n    unmetConditions:\n        - name: services\n          reason: kubelet not running, etcd not running\n        - name: nodeReady\n          reason: node \"cp1\" status is not available yet\n",
      created = ago(60),
      updated = ago(55),
    )

  @Test
  fun aMachineTellsItsStageItsClockAndAStagedUpgrade() {
    val time = CosiResource(id = "node", yamlSpec = "synced: false\nepoch: 0\nsyncDisabled: false\n", updated = ago(7))
    val staged = CosiResource(id = "0x07", yamlSpec = "value: ghcr.io/siderolabs/installer:v1.14.7\n")
    val health = FleetHealth.of(booting, time, staged)
    assertEquals("booting", health.stage)
    assertEquals(false, health.ready)
    assertEquals(listOf(UnmetCondition("services", "kubelet not running, etcd not running"), UnmetCondition("nodeReady", "node \"cp1\" status is not available yet")), health.unmet)
    assertEquals(ago(55), health.statusSince)
    assertEquals(false, health.timeSynced)
    assertEquals(ago(7), health.timeSince)
    assertEquals("ghcr.io/siderolabs/installer:v1.14.7", health.stagedUpgrade)
    assertTrue(health.troubled)
  }

  @Test
  fun aMachineWithoutTheResourcesTellsNothingAndIsNotInTrouble() {
    val health = FleetHealth.of(null, null, null)
    assertEquals(MachineHealth(), health)
    assertFalse(health.troubled)
    assertEquals(emptyList<FleetFinding>(), FleetHealth.findings(listOf(machine("w1", health = health)), "v1.36.4"))
  }

  @Test
  fun aClockThatIsToldNotToSyncIsNotOutOfSync() {
    val container = FleetHealth.of(null, CosiResource(id = "node", yamlSpec = "synced: true\nepoch: 0\nsyncDisabled: true\n"), null)
    assertFalse(container.timeOff)
    assertFalse(MachineHealth(timeSynced = false, timeSyncDisabled = true).timeOff)
    assertTrue(MachineHealth(timeSynced = false).timeOff)
  }

  @Test
  fun theThreeResourcesAreAskedByTypeAndIdAndOnlyThose() = runTest {
    val asked = mutableListOf<Pair<String, String>>()
    val health =
      FleetHealth.read { type, id ->
        synchronized(asked) { asked += type to id }
        if (type == FleetHealth.MACHINE_STATUS) booting else null
      }
    assertEquals("booting", health.stage)
    assertNull(health.timeSynced)
    assertNull(health.stagedUpgrade)
    assertEquals(
      setOf("MachineStatuses.runtime.talos.dev" to "machine", "TimeStatuses.v1alpha1.talos.dev" to "node", "MetaKeys.runtime.talos.dev" to "0x07"),
      asked.toSet(),
    )
    assertEquals(3, asked.size)
  }

  @Test
  fun theDisksAreOneListOfTheirType() = runTest {
    val listed = mutableListOf<String>()
    val health =
      FleetHealth.read(
        list = { type ->
          listed += type
          if (type != FleetHealth.SMART) return@read emptyList()
          listOf(CosiResource(id = "sda", yamlSpec = "dev_path: /dev/sda\ndev_type: sata\nhealthy: false\n"), CosiResource(id = "sdb", yamlSpec = ""), CosiResource(id = "sdc", yamlSpec = "dev_path: /dev/sdc\nhealthy: true\n"))
        }
      ) { type, _ ->
        if (type == FleetHealth.MACHINE_STATUS) booting else null
      }
    assertEquals(setOf("SMARTStatuses.block.talos.dev", "VolumeStatuses.block.talos.dev"), listed.toSet())
    assertEquals(2, listed.size)
    assertEquals(listOf("/dev/sda", "/dev/sdc"), health.disks.keys.toList())
    assertEquals(listOf(DiskFault("sda")), health.diskFaults)
  }

  @Test
  fun aVolumeThatFailedIsALineOfItsMachineAndAnItemOfNowOnceItLasts() {
    val since = Instant.parse("2026-12-24T10:00:00Z")
    fun volume(id: String, spec: String) = CosiResource(id = id, yamlSpec = spec, updated = since)
    val told =
      listOf(
        volume("u-data", "phase: failed\ntype: partition\n"),
        volume("STATE", "phase: ready\ntype: partition\nlocation: /dev/sda3\n"),
        volume("EPHEMERAL", "phase: failed\npreFailPhase: waiting\nerrorMessage: no disks matched selector for volume\n"),
        volume("IMAGECACHE", "phase: missing\n"),
        volume("META", ""),
      )
    val health = FleetHealth.of(null, null, null, volumes = told)
    val faults = listOf(VolumeFault("EPHEMERAL", "no disks matched selector for volume", since.toString()), VolumeFault("u-data", "", since.toString()))
    assertEquals(faults, health.volumeFaults)
    assertTrue(health.troubled)
    val found = FleetHealth.of("w1", "10.0.0.1", health)
    assertEquals(faults.map { FleetFinding.Volume("w1", it) }, found)
    assertEquals(listOf("Volume EPHEMERAL failed: no disks matched selector for volume", "Volume u-data failed"), found.map { it.line(since).en() })
    fun attention(after: Long) = FleetHealth.attention(listOf(machine("w1", health = health)), since + Duration.ofMinutes(after))
    assertEquals(emptyList<AttentionItem>(), attention(9))
    val item = attention(10).single() as TalosItem.Volume
    assertEquals(faults, item.faults)
    assertEquals("EPHEMERAL+u-data", item.trouble)
  }

  @Test
  fun aDiskThatFailsIsALineOfItsMachineAndAnItemOfNow() {
    val worn = SmartSpec(devPath = "/dev/nvme0n1", devType = "nvme", healthy = false, warning = 4)
    val health = healthy.copy(disks = listOf(worn, SmartSpec(devPath = "/dev/sda", devType = "sata")).associateBy { it.devPath })
    assertTrue(health.troubled)
    val found = FleetHealth.of("w1", "10.0.0.1", health).single()
    assertEquals(FleetFinding.Disk("w1", DiskFault("nvme0n1", warning = 4)), found)
    assertEquals(FindingLevel.WARN, found.level)
    assertEquals("Disk nvme0n1 fails its check: reliability degraded", found.line(now).en())
    assertEquals(listOf<AttentionItem>(TalosItem.Disk("w1", "10.0.0.1", listOf(DiskFault("nvme0n1", warning = 4)))), FleetHealth.attention(listOf(machine("w1", health = health)), now))
  }

  @Test
  fun aFailedExtraLeavesItsPartOutAndAFailedStatusFailsTheRead() {
    val health = runBlocking { FleetHealth.read(list = { throw IOException("refused") }) { type, _ -> if (type == FleetHealth.MACHINE_STATUS) booting else throw IOException("refused") } }
    assertEquals("booting", health.stage)
    assertNull(health.timeSynced)
    assertEquals(emptyMap<String, SmartSpec>(), health.disks)
    assertThrows(IOException::class.java) { runBlocking { FleetHealth.read { _, _ -> throw IOException("down") } } }
  }

  @Test
  fun talosVersionsThatDifferAreOneFindingForTheFleet() {
    val machines = listOf(machine("cp1"), machine("w2"), machine("w3", talos = "v1.14.5"), machine("w4", talos = null))
    val found = FleetHealth.findings(machines, "v1.36.4")
    assertEquals(listOf<FleetFinding>(FleetFinding.TalosDrift(listOf("v1.14.6" to 2, "v1.14.5" to 1), upgrading = false)), found)
    assertNull(found.single().machine)
    assertEquals(FindingLevel.WARN, found.single().level)
    assertEquals("Talos versions differ: v1.14.6 on 2 machines, v1.14.5 on 1 machine", found.single().line(now).en())
    assertNull(FleetHealth.drift(listOf(machine("cp1"), machine("w2"))))
    assertNull(FleetHealth.drift(listOf(machine("cp1"), machine("w2", talos = null))))
  }

  @Test
  fun versionsThatDifferDuringAnUpgradeAreANote() {
    for (during in listOf(healthy.copy(stage = "upgrading"), healthy.copy(stage = "rebooting"), healthy.copy(stagedUpgrade = "ghcr.io/siderolabs/installer:v1.14.6"))) {
      val drift = FleetHealth.findings(listOf(machine("cp1"), machine("w2", talos = "v1.14.5", health = during)), null).first() as FleetFinding.TalosDrift
      assertTrue(drift.upgrading)
      assertEquals(FindingLevel.NOTE, drift.level)
    }
    val line = FleetFinding.TalosDrift(listOf("v1.14.6" to 1, "v1.14.5" to 1), upgrading = true).line(now).en()
    assertEquals("Talos versions differ while an upgrade is under way: v1.14.6 on 1 machine, v1.14.5 on 1 machine", line)
  }

  @Test
  fun aKubeletIsHeldAgainstTheApiServerAndTheSupportedSkew() {
    fun skew(kubelet: String, server: String) = FleetHealth.findings(listOf(machine("w1", kubelet = kubelet)), server).filterIsInstance<FleetFinding.KubeletSkew>().singleOrNull()
    // The same minor version, whatever the patch, is no skew.
    assertNull(skew("v1.36.1", "v1.36.4"))
    val within = skew("v1.34.9", "v1.37.0")!!
    assertEquals(FleetFinding.KubeletSkew("w1", "v1.34.9", "v1.37.0", behind = 3, supported = 3), within)
    assertEquals(FindingLevel.NOTE, within.level)
    assertEquals("kubelet v1.34.9, API server v1.37.0: within the supported skew", within.line(now).en())
    val beyond = skew("v1.33.2", "v1.37.0")!!
    assertEquals(FindingLevel.WARN, beyond.level)
    assertEquals("kubelet v1.33.2 is 4 minor versions behind the API server (v1.37.0); 3 are supported", beyond.line(now).en())
    val ahead = skew("v1.37.1", "v1.36.4")!!
    assertEquals(-1, ahead.behind)
    assertEquals(FindingLevel.WARN, ahead.level)
    assertEquals("kubelet v1.37.1 is newer than the API server (v1.36.4): not supported", ahead.line(now).en())
    // A kubelet before 1.25 may be two minor versions behind, not three.
    assertEquals(FindingLevel.WARN, skew("v1.24.0", "v1.27.0")!!.level)
    assertEquals(FindingLevel.NOTE, skew("v1.24.0", "v1.26.0")!!.level)
    // Nothing is said until the API server's version is read, or of a version that does not read.
    assertEquals(emptyList<FleetFinding>(), FleetHealth.findings(listOf(machine("w1", kubelet = "v1.30.0")), null))
    assertNull(skew("", "v1.36.4"))
    assertEquals(36, FleetHealth.minor("v1.36.4-gke.1"))
    assertNull(FleetHealth.minor("unknown"))
  }

  @Test
  fun aMachineOutOfTheRunningStageTellsItsStageAndWhatIsUnmet() {
    val found = FleetHealth.findings(listOf(machine("cp1", health = FleetHealth.of(booting, null, null)), machine("w2")), "v1.36.4")
    assertEquals(
      listOf(
        FleetFinding.Stage("cp1", "booting", ago(55)),
        FleetFinding.Unmet("cp1", listOf(UnmetCondition("services", "kubelet not running, etcd not running"), UnmetCondition("nodeReady", "node \"cp1\" status is not available yet"))),
      ),
      found,
    )
    assertEquals("Talos stage: booting for 55 min", found[0].line(now).en())
    assertEquals("Not ready: services: kubelet not running, etcd not running; nodeReady: node \"cp1\" status is not available yet", found[1].line(now).en())
    assertEquals("Talos stage: maintenance", FleetFinding.Stage("cp1", "maintenance", null).line(now).en())
  }

  @Test
  fun aRunningMachineThatIsNotReadyTellsWhatIsUnmet() {
    val notReady = healthy.copy(ready = false, unmet = listOf(UnmetCondition("services", "kubelet not healthy")))
    assertEquals(listOf<FleetFinding>(FleetFinding.Unmet("w1", notReady.unmet)), FleetHealth.findings(listOf(machine("w1", health = notReady)), null))
    assertTrue(notReady.troubled)
  }

  @Test
  fun aClockOutOfSyncAndAStagedUpgradeAreALineEach() {
    val found = FleetHealth.findings(listOf(machine("w1", health = healthy.copy(timeSynced = false, timeSince = ago(125), stagedUpgrade = "ghcr.io/siderolabs/installer:v1.14.7"))), null)
    assertEquals(listOf(FleetFinding.TimeNotSynced("w1", ago(125)), FleetFinding.StagedUpgrade("w1", "ghcr.io/siderolabs/installer:v1.14.7")), found)
    assertEquals(listOf(FindingLevel.WARN, FindingLevel.NOTE), found.map { it.level })
    assertEquals("Clock not in sync for 2 h", found[0].line(now).en())
    assertEquals("Upgrade staged for the next reboot: ghcr.io/siderolabs/installer:v1.14.7", found[1].line(now).en())
    assertEquals("Clock not in sync", FleetFinding.TimeNotSynced("w1", null).line(now).en())
  }

  @Test
  fun thePageOfAMachineTellsWhatIsFoundOnItAlone() {
    val health = healthy.copy(stage = "booting", statusSince = ago(12), stagedUpgrade = "ghcr.io/siderolabs/installer:v1.14.7")
    assertEquals(listOf(FleetFinding.Stage("w1", "booting", ago(12)), FleetFinding.StagedUpgrade("w1", "ghcr.io/siderolabs/installer:v1.14.7")), FleetHealth.of("w1", "10.0.0.1", health))
    assertEquals(emptyList<FleetFinding>(), FleetHealth.of("w1", "10.0.0.1", healthy))
    assertEquals(emptyList<FleetFinding>(), FleetHealth.of("w1", null, null))
  }

  @Test
  fun aStagedInstallerTellsTheVersionItInstalls() {
    assertEquals("v1.14.7", FleetHealth.installs("ghcr.io/siderolabs/installer:v1.14.7"))
    assertEquals("v1.14.7", FleetHealth.installs("registry.example.com:5000/installer/376567988ad3:v1.14.7"))
    for (untagged in listOf("registry.example.com:5000/installer", "ghcr.io/siderolabs/installer@sha256:0a1b")) assertEquals(untagged, FleetHealth.installs(untagged))
  }

  @Test
  fun nowListsAClockOutOfSyncAfterItsGrace() {
    fun items(since: Instant?, disabled: Boolean = false) =
      FleetHealth.attention(listOf(machine("w1", health = healthy.copy(timeSynced = false, timeSyncDisabled = disabled, timeSince = since))), now)
    assertEquals(emptyList<AttentionItem>(), items(ago(4)))
    assertEquals(listOf<AttentionItem>(TalosItem.Time("w1", "10.0.0.1", ago(5).toString())), items(ago(5)))
    // A clock the machine does not date is listed at once.
    assertEquals(listOf<AttentionItem>(TalosItem.Time("w1", "10.0.0.1", null)), items(null))
    assertEquals(emptyList<AttentionItem>(), items(ago(60), disabled = true))
  }

  @Test
  fun nowListsAMachineOutOfTheRunningStageForLong() {
    fun items(stage: String, since: Instant?) = FleetHealth.attention(listOf(machine("w1", health = healthy.copy(stage = stage, statusSince = since))), now)
    assertEquals(emptyList<AttentionItem>(), items("rebooting", ago(9)))
    assertEquals(listOf<AttentionItem>(TalosItem.Stage("w1", "10.0.0.1", "upgrading", ago(10).toString())), items("upgrading", ago(10)))
    assertEquals(emptyList<AttentionItem>(), items("running", ago(600)))
    // A stage that is not dated cannot be told from a boot under way.
    assertEquals(emptyList<AttentionItem>(), items("booting", null))
    // A machine whose health was not read is not listed.
    assertEquals(emptyList<AttentionItem>(), FleetHealth.attention(listOf(machine("w1", health = null)), now))
  }

  @Test
  fun nowListsVersionsThatDifferOnlyWhileNothingIsUpgraded() {
    val old = machine("w2", talos = "v1.14.5")
    assertEquals(listOf<AttentionItem>(TalosItem.Drift(listOf("v1.14.6", "v1.14.5"), listOf(1, 1))), FleetHealth.attention(listOf(machine("cp1"), old), now))
    // A machine with an upgrade staged, or that changed state a moment ago: an upgrade may be under way.
    assertEquals(emptyList<AttentionItem>(), FleetHealth.attention(listOf(machine("cp1"), old.copy(health = healthy.copy(stagedUpgrade = "installer:v1.14.6"))), now))
    assertEquals(emptyList<AttentionItem>(), FleetHealth.attention(listOf(machine("cp1"), old.copy(health = healthy.copy(statusSince = ago(29)))), now))
    // A machine stuck in an upgrade is listed for its stage, which explains the versions.
    val stuck = FleetHealth.attention(listOf(machine("cp1"), old.copy(health = healthy.copy(stage = "upgrading", statusSince = ago(90)))), now)
    assertEquals(listOf<AttentionItem>(TalosItem.Stage("w2", "10.0.0.2", "upgrading", ago(90).toString())), stuck)
    assertEquals(emptyList<AttentionItem>(), FleetHealth.attention(listOf(machine("cp1"), machine("w2")), now))
  }

  @Test
  fun theItemsAreNamedGroupedAndSnoozedByTheirTrouble() {
    val time = TalosItem.Time("w1", "10.0.0.1", null)
    val stage = TalosItem.Stage("w1", "10.0.0.1", "booting", ago(20).toString())
    val drift = TalosItem.Drift(listOf("v1.14.6", "v1.14.5"), listOf(2, 1))
    assertEquals(listOf("Machine||w1|talos-time", "Machine||w1|talos-stage", "Talos||versions|talos-drift"), listOf(time, stage, drift).map { it.id.key })
    assertEquals(listOf("talos-time", "booting", "v1.14.5+v1.14.6"), listOf(time, stage, drift).map { it.trouble })
    // Three machines stuck in the same stage are one entry; another stage stands apart.
    val entries = AttentionGroups.entries(listOf("w1", "w2", "w3").map { stage.copy(machine = it) } + stage.copy(machine = "w4", stage = "maintenance"))
    assertEquals(listOf(3, 1), entries.map { (it as? AttentionEntry.Group)?.items?.size ?: 1 })
  }
}
