package casa.nerds.lookout.talos

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Resource definition specs written from the YAML tags of COSI's ResourceDefinitionSpec. */
internal object Definitions {
  fun spec(type: String, namespace: String, aliases: List<String>, columns: List<Pair<String, String>> = emptyList(), sensitivity: String? = null): String = buildString {
    append("type: $type\n")
    val name = type.substringBefore('.')
    append("displayType: ${if (name.endsWith("ses")) name.removeSuffix("es") else name.removeSuffix("s")}\n")
    append("defaultNamespace: $namespace\n")
    append("aliases: []\n")
    append("allAliases:\n")
    aliases.forEach { append("    - $it\n") }
    if (columns.isEmpty()) append("printColumns: []\n")
    else {
      append("printColumns:\n")
      columns.forEach { (name, path) -> append("    - name: $name\n      jsonPath: '$path'\n") }
    }
    if (sensitivity != null) append("sensitivity: $sensitivity\n")
  }

  val machineStatuses =
    spec("MachineStatuses.runtime.talos.dev", "runtime", listOf("machinestatus", "machinestatuses", "ms", "machinestatus.runtime"), listOf("Stage" to "{.stage}", "Ready" to "{.status.ready}"))
  val members = spec("Members.cluster.talos.dev", "cluster", listOf("member", "members", "m"), listOf("Hostname" to "{.hostname}", "Addresses" to "{.addresses}"))
  val blockMounts = spec("MountStatuses.block.talos.dev", "runtime", listOf("mountstatus", "mountstatuses", "ms", "mountstatus.block"))
  val runtimeMounts = spec("MountStatuses.runtime.talos.dev", "runtime", listOf("mountstatus", "mountstatuses", "mountstatus.runtime"))
  val disks = spec("Disks.block.talos.dev", "runtime", listOf("disk", "disks"), listOf("Size" to "{.pretty_size}"))
  val endpoints = spec("Endpoints.kubernetes.talos.dev", "controlplane", listOf("endpoint", "endpoints"), listOf("Hosts" to "{.endpoints[*].host}", "All" to "{@}"))
  val metaKeys = spec("MetaKeys.runtime.talos.dev", "runtime", listOf("metakey", "metakeys"), listOf("Value" to "{.value}"))
  val osRoot = spec("OSRootSecrets.secrets.talos.dev", "secrets", listOf("osrootsecret", "osrootsecrets"), sensitivity = "sensitive")
  val trustd = spec("TrustdCertificates.secrets.talos.dev", "secrets", listOf("trustdcertificate", "trustdcertificates"))
  val machineConfigs = spec("MachineConfigs.config.talos.dev", "config", listOf("machineconfig", "machineconfigs", "mc"))
  val wireguard = spec("KubeSpanIdentities.kubespan.talos.dev", "kubespan", listOf("kubespanidentity", "kubespanidentities"), sensitivity = "sensitive")

  val all = listOf(machineStatuses, members, blockMounts, runtimeMounts, disks, endpoints, metaKeys, osRoot, trustd, machineConfigs, wireguard)

  fun catalog(): TalosCatalog = TalosCatalog.of(all.mapIndexed { i, s -> CosiResource("rd$i", s) })
}

class TalosCatalogTest {
  private val catalog = Definitions.catalog()

  @Test
  fun parsesADefinition() {
    val t = TalosCatalog.parse(Definitions.machineStatuses + "skipAutomaticAliases: true\n")!!
    assertEquals("MachineStatuses.runtime.talos.dev", t.type)
    assertEquals("MachineStatuses", t.name)
    assertEquals("MachineStatus", t.displayType)
    assertEquals("runtime", t.defaultNamespace)
    assertEquals(emptyList<String>(), t.aliases)
    assertEquals(listOf("machinestatus", "machinestatuses", "ms", "machinestatus.runtime"), t.allAliases)
    assertEquals(listOf(TalosColumn("Stage", "{.stage}"), TalosColumn("Ready", "{.status.ready}")), t.columns)
    assertFalse(t.sensitive)
    assertTrue(TalosCatalog.parse(Definitions.osRoot)!!.sensitive)
  }

  @Test
  fun skipsWhatIsNotADefinition() {
    assertNull(TalosCatalog.parse("displayType: Nothing\n"))
    assertNull(TalosCatalog.parse(": : not yaml"))
    assertEquals(7, TalosCatalog.of(listOf(CosiResource("x", "nope: [")) + Definitions.all.map { CosiResource("rd", it) }).types.size)
  }

  @Test
  fun readsPlainDottedPathsOnly() {
    assertEquals(listOf("status", "ready"), TalosColumn("Ready", "{.status.ready}").path)
    assertEquals(listOf("pretty_size"), TalosColumn("Size", "{.pretty_size}").path)
    assertNull(TalosColumn("Hosts", "{.endpoints[*].host}").path)
    assertNull(TalosColumn("All", "{@}").path)
  }

  @Test
  fun resolvesAWordAsTalosctlDoes() {
    assertEquals("Members.cluster.talos.dev", catalog.resolve("members")?.type)
    assertEquals("Members.cluster.talos.dev", catalog.resolve("M")?.type)
    assertEquals("MachineStatuses.runtime.talos.dev", catalog.resolve("machinestatuses.RUNTIME.talos.dev")?.type)
    assertEquals("MountStatuses.block.talos.dev", catalog.resolve("mountstatus.block")?.type)
    // Shared by two types, so it names neither.
    assertNull(catalog.resolve("mountstatus"))
    assertNull(catalog.resolve("ms"))
    assertNull(catalog.resolve("pods"))
  }

  @Test
  fun completesCuratedTypesFirstThenByName() {
    assertEquals(
      listOf("MachineStatuses.runtime.talos.dev", "Members.cluster.talos.dev", "MountStatuses.block.talos.dev", "Disks.block.talos.dev", "Endpoints.kubernetes.talos.dev", "MetaKeys.runtime.talos.dev", "MountStatuses.runtime.talos.dev"),
      catalog.matching("").map { it.type },
    )
    assertEquals(listOf("MachineStatuses.runtime.talos.dev", "Members.cluster.talos.dev", "MountStatuses.block.talos.dev", "MetaKeys.runtime.talos.dev", "MountStatuses.runtime.talos.dev"), catalog.matching("M").map { it.type })
    assertEquals(listOf("MountStatuses.block.talos.dev", "Disks.block.talos.dev"), catalog.matching("block").map { it.type })
    assertEquals(emptyList<TalosType>(), catalog.matching("secret"))
  }

  @Test
  fun namesATypeByItsShortestAliasOfItsOwn() {
    assertEquals("m", catalog.token(catalog.find("Members.cluster.talos.dev")!!))
    // "ms" is shared with the block mounts.
    assertEquals("machinestatus", catalog.token(catalog.find("MachineStatuses.runtime.talos.dev")!!))
    assertEquals("mountstatus.runtime", catalog.token(catalog.find("MountStatuses.runtime.talos.dev")!!))
    catalog.types.forEach { assertEquals(it, catalog.resolve(catalog.token(it))) }
  }

  @Test
  fun curatedTypesAreTheOnesTheClusterDefines() {
    assertEquals(listOf("MachineStatuses", "Members", "MountStatuses"), catalog.curated.map { it.name })
    assertEquals("MountStatuses.block.talos.dev", catalog.curated.last().type)
  }

  @Test
  fun summarisesAResourceByItsPrintColumns() {
    val status = catalog.find("MachineStatuses.runtime.talos.dev")!!
    assertEquals("Stage: running · Ready: true", status.summary(CosiResource("machine", "stage: running\nstatus:\n    ready: true\n    unmetConditions: []\n")))
    assertEquals("Stage: booting", status.summary(CosiResource("machine", "stage: booting\n")))
    val member = catalog.find("Members.cluster.talos.dev")!!
    assertEquals("Hostname: polaris · Addresses: 10.0.0.1, fd00::1", member.summary(CosiResource("polaris", "hostname: polaris\naddresses:\n    - 10.0.0.1\n    - fd00::1\n")))
    // Paths that are not plain dotted ones give no value, as does a spec that is not YAML.
    assertEquals("", catalog.find("Endpoints.kubernetes.talos.dev")!!.summary(CosiResource("e", "endpoints:\n    - host: a\n      port: 6443\n")))
    assertEquals("", status.summary(CosiResource("machine", "")))
  }
}

class TalosGateTest {
  private val catalog = Definitions.catalog()

  private fun type(spec: String) = TalosCatalog.parse(spec)!!

  @Test
  fun refusesSensitiveTypes() {
    assertFalse(TalosGate.allows(type(Definitions.osRoot)))
    assertFalse(TalosGate.allows(type(Definitions.wireguard)))
    assertTrue(TalosGate.allows(type(Definitions.machineStatuses)))
    // A marking this version does not know is still a marking.
    assertFalse(TalosGate.allows(type(Definitions.spec("Things.runtime.talos.dev", "runtime", listOf("thing"), sensitivity = "restricted"))))
  }

  @Test
  fun refusesTheSecretsNamespaceAndTheMachineConfigWhateverTheDefinitionSays() {
    assertFalse(type(Definitions.trustd).sensitive)
    assertFalse(TalosGate.allows(type(Definitions.trustd)))
    assertFalse(type(Definitions.machineConfigs).sensitive)
    assertFalse(TalosGate.allows(type(Definitions.machineConfigs)))
    assertFalse(TalosGate.allows(type(Definitions.spec("machineconfigs.config.talos.dev", "config", listOf("mc")))))
    assertFalse(TalosGate.allows(type(Definitions.spec("Anything.runtime.talos.dev", "Secrets", listOf("anything")))))
    // The control plane's manifests carry the bootstrap token's Secret.
    assertFalse(TalosGate.allows(type(Definitions.spec("Manifests.kubernetes.talos.dev", "controlplane", listOf("manifest")))))
    assertTrue(TalosGate.allows(type(Definitions.spec("ManifestStatuses.kubernetes.talos.dev", "controlplane", listOf("manifeststatus")))))
  }

  @Test
  fun leavesRefusedTypesOutOfTheCatalogAndCountsThem() {
    assertEquals(4, catalog.hidden)
    assertEquals(7, catalog.types.size)
    val refused = listOf("OSRootSecrets.secrets.talos.dev", "TrustdCertificates.secrets.talos.dev", "MachineConfigs.config.talos.dev", "KubeSpanIdentities.kubespan.talos.dev")
    refused.forEach { id ->
      assertNull(catalog.find(id))
      assertNull(catalog.resolve(id))
      assertFalse(catalog.types.any { it.type == id })
      assertFalse(catalog.matching("").any { it.type == id })
    }
    assertNull(catalog.resolve("mc"))
    assertNull(catalog.resolve("osrootsecrets"))
  }

  @Test
  fun admitsOnlyWhatTheCatalogHolds() {
    assertEquals("cluster", TalosGate.admit(catalog, "Members.cluster.talos.dev").defaultNamespace)
    assertThrows(TalosRefused::class.java) { TalosGate.admit(catalog, "OSRootSecrets.secrets.talos.dev") }
    assertThrows(TalosRefused::class.java) { TalosGate.admit(catalog, "MachineConfigs.config.talos.dev") }
    assertThrows(TalosRefused::class.java) { TalosGate.admit(catalog, "Unknown.example.dev") }
    // An alias or another case is not an id.
    assertThrows(TalosRefused::class.java) { TalosGate.admit(catalog, "members") }
    assertThrows(TalosRefused::class.java) { TalosGate.admit(TalosCatalog(emptyList()), "Members.cluster.talos.dev") }
  }

  @Test
  fun masksOnlyTheMachineToken() {
    assertTrue(TalosGate.masked(type(Definitions.spec("UniqueMachineTokens.runtime.talos.dev", "runtime", emptyList()))))
    listOf("KernelCmdlines.runtime.talos.dev", "Environments.runtime.talos.dev", "MetaKeys.runtime.talos.dev", "MachineStatuses.runtime.talos.dev", "Members.cluster.talos.dev").forEach {
      assertFalse(it, TalosGate.masked(type(Definitions.spec(it, "runtime", emptyList()))))
    }
  }
}

class CosiYamlTest {
  @Test
  fun laysOutMetadataAndSpecAsTalosctlDoes() {
    val r =
      CosiResource(
        id = "machine",
        yamlSpec = "stage: running\nstatus:\n    ready: true\n",
        namespace = "runtime",
        type = "MachineStatuses.runtime.talos.dev",
        version = "12",
        owner = "runtime.MachineStatusController",
        phase = "running",
        created = Instant.parse("2026-12-01T10:00:00Z"),
        updated = Instant.parse("2026-12-04T17:22:40Z"),
        labels = mapOf("b" to "2", "a" to "1"),
      )
    assertEquals(
      "metadata:\n    namespace: runtime\n    type: MachineStatuses.runtime.talos.dev\n    id: machine\n    version: 12\n    owner: runtime.MachineStatusController\n    phase: running\n" +
        "    created: 2026-12-01T10:00:00Z\n    updated: 2026-12-04T17:22:40Z\n    labels:\n        a: 1\n        b: 2\n",
      r.metadataYaml(),
    )
    assertEquals("spec:\n    stage: running\n    status:\n        ready: true\n", r.specYaml())
    assertEquals("metadata:\n    id: bare\n", CosiResource("bare", "").metadataYaml())
  }
}
