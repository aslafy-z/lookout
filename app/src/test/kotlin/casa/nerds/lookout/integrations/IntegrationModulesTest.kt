package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AlertInstance
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.ItemId
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.now.NowChecking
import casa.nerds.lookout.ui.now.NowPart
import casa.nerds.lookout.ui.now.NowRefusals
import casa.nerds.lookout.ui.now.whereOf
import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrationModulesTest {
  private val item = AttentionItem.OfModule(IntegrationKind.CROSSPLANE, "Website", "platform.example.com", "web", "blog", raw("not ready"), failing = true, Reason.FAILING)

  @Test
  fun eachModuleHasItsKindAndItsPartOfNow() {
    assertEquals(IntegrationModules.all.size, IntegrationModules.all.flatMap { it.kinds }.toSet().size - (ScrapeModule.kinds.size - 1))
    for (module in IntegrationModules.all) {
      assertTrue(NowPart.OfModule(module.kind) in NowPart.all)
      for (kind in module.kinds) assertEquals(module.lists, NowRefusals.lists(kind))
    }
  }

  @Test
  fun anItemOfAModuleOpensItsObjectAndWaitsOnItsOwnRead() {
    assertEquals(ObjectKey("Website", "web", "blog", "platform.example.com"), item.target(null))
    assertEquals(NowPart.OfModule(IntegrationKind.CROSSPLANE), NowChecking.sourceOf(item))
    // A snooze is kept by this id across versions of the app.
    assertEquals(ItemId("Website", "web", "blog", "crossplane"), item.id)
  }

  @Test
  fun theSnapshotKeepsWhatAModuleTold() {
    val saved = NowSnapshot(emptyList(), null, NowSummary(), savedAt = 1, modules = mapOf(IntegrationKind.CROSSPLANE to listOf(item)))
    assertEquals(saved, Json.decodeFromString(NowSnapshot.serializer(), Json.encodeToString(NowSnapshot.serializer(), saved)))
  }

  private fun velero(kind: String, trouble: String) = AttentionItem.OfModule(IntegrationKind.VELERO, kind, "velero.io", "velero", "nightly", raw("said"), failing = true, trouble)

  @Test
  fun aScheduleThatIsLateIsSnoozedApartFromItsFailedBackups() {
    assertEquals(ItemId("Schedule", "velero", "nightly", "velero", ItemId.TIMING), velero("Schedule", VeleroTrouble.SCHEDULE_LATE).id)
    assertEquals(ItemId("Schedule", "velero", "nightly", "velero"), velero("Schedule", VeleroTrouble.BACKUP_FAILED).id)
    val kopiur = AttentionItem.OfModule(IntegrationKind.KOPIUR, "SnapshotSchedule", KopiurPages.GROUP, "web", "notes", raw("said"), failing = false, KopiurTrouble.SCHEDULE_BLOCKED)
    assertEquals(ItemId("SnapshotSchedule", "web", "notes", "kopiur", ItemId.TIMING), kopiur.id)
  }

  @Test
  fun aSnoozeHoldsByItsStoredId() {
    assertEquals("HelmRelease|media|web|flux", FluxModule.item("HelmRelease", "media", "web", raw("said"), failing = true).id.key)
    assertEquals("Deployment|media|worker|oom-below-target", VpaModule.item(OomKill("media", "Deployment", "worker", "app", "worker-vpa", "250 MiB", "48 MiB", limit = true, killedAt = "2026-12-08T00:59:21Z")).id.key)
    assertEquals("Certificate|edge|site|certificate", CertManagerModule.item("edge", "site", raw("said"), failing = false).id.key)
    assertEquals("Release|media|web|helm", HelmModule.item("media", "web", "failed", 3, null).id.key)
    assertEquals("Cluster|media|pg|database", CloudNativePgModule.item("media", "pg", raw("said"), failing = true).id.key)
  }

  @Test
  fun aKillIsAboutTheWorkloadAndOpensItsVpa() {
    val killed = VpaModule.item(OomKill("media", "Deployment", "worker", "app", "worker-vpa", "250 MiB", "48 MiB", limit = true, killedAt = "2026-12-08T00:59:21Z"))
    assertEquals(ObjectKey("VerticalPodAutoscaler", "media", "worker-vpa", "autoscaling.k8s.io"), killed.target(null))
    assertEquals("Deployment · media", whereOf(killed)?.en())
    assertEquals("app OOMKilled" to "2026-12-08T00:59:21Z", killed.event?.let { it.said.en() to it.at })
    assertEquals("Memory limit 48 MiB, VPA targets 250 MiB", killed.message.en())
  }

  private fun scrape(kind: String, name: String) = Json.parseToJsonElement("""{"kind":"$kind","metadata":{"namespace":"mon","name":"$name","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"selector":{"matchLabels":{"app":"$name"}}}}""").jsonObject

  @Test
  fun aScrapeConvertedFromAnotherIsToldOnce() {
    val lists =
      ScrapeLists(
        listOf(ScrapeObjects(Monitoring.PROMETHEUS, "ServiceMonitor", listOf(scrape("ServiceMonitor", "web"), scrape("ServiceMonitor", "fine"))), ScrapeObjects(Monitoring.VM, "VMServiceScrape", listOf(scrape("VMServiceScrape", "web"), scrape("VMServiceScrape", "own")))),
        ScrapeReport(emptyList(), emptyList()),
        mapOf("Service" to listOf("mon" to mapOf("app" to "fine"))),
      )
    val items = ScrapeModule.problems(lists, Instant.parse("2026-12-08T01:00:00Z"))
    assertEquals(listOf("VMServiceScrape|mon|own|scrape", "ServiceMonitor|mon|web|scrape"), items.map { it.id.key })
    assertEquals(setOf(Reason.SELECTS_NOTHING), items.map { it.trouble }.toSet())
    // The Services were not read: nothing is known of what the selectors pick.
    assertEquals(emptyList<AttentionItem>(), ScrapeModule.problems(lists.copy(candidates = emptyMap()), Instant.parse("2026-12-08T01:00:00Z")))
  }

  @Test
  fun anAlertAboutWhatAScrapeMissesIsToldOnTheScrape() {
    val cart = Subject("Service", "shop", "cart")
    val down = ScrapeModule.item(Monitoring.PROMETHEUS, "ServiceMonitor", "mon", "web", ScrapeTrouble(raw("1 of 2 targets down"), failing = false, listOf(cart)), empty = false)
    assertEquals(Reason.DOWN, down.trouble)
    val folded = Attention.foldAlerts(listOf(down, AttentionItem.Alert("TargetDown", listOf(AlertInstance("a", target = cart)))))
    assertEquals(listOf(down), folded.items)
    assertEquals(mapOf(down.id.key to listOf("TargetDown")), folded.alerts)
  }

  @Test
  fun anAlertAboutTheObjectOfAnItemIsToldOnIt() {
    val cluster = CloudNativePgModule.item("media", "pg", raw("said"), failing = true)
    val folded = Attention.foldAlerts(listOf(cluster, AttentionItem.Alert("ClusterDown", listOf(AlertInstance("a", target = Subject(cluster.kind, "media", "pg"))))))
    assertEquals(listOf(cluster), folded.items)
    assertEquals(mapOf(cluster.id.key to listOf("ClusterDown")), folded.alerts)
  }

  @Test
  fun aKindSeveralIntegrationsHaveSaysWhoseItIs() {
    assertEquals("PostgreSQL cluster · media", whereOf(CloudNativePgModule.item("media", "pg", raw("said"), failing = true))?.en())
    assertEquals("Certificate · edge", whereOf(CertManagerModule.item("edge", "site", raw("said"), failing = false))?.en())
    assertEquals("Velero Restore · velero", whereOf(velero("Restore", VeleroTrouble.RESTORE_FAILED))?.en())
    assertEquals("Website · web", whereOf(item)?.en())
  }

  @Test
  fun theItemsComeInTheOrderOfTheModulesNotOfTheirAnswers() {
    val backup = velero("Backup", VeleroTrouble.BACKUP_FAILED)
    assertEquals(listOf(backup, item), IntegrationModules.items(linkedMapOf(IntegrationKind.CROSSPLANE to listOf(item), IntegrationKind.VELERO to listOf(backup))))
  }

  @Test
  fun aModuleTellsWhatItRunsSoonAndOneThatSchedulesNothingTellsNone() {
    val schedule = Json.parseToJsonElement("""{"metadata":{"name":"nightly","namespace":"velero","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"schedule":"0 2 * * *"},"status":{"phase":"Enabled","lastBackup":"2026-12-07T02:00:03Z"}}""").jsonObject
    val runs = VeleroModule.runsAhead(VeleroLists(listOf(schedule), emptyList(), emptyList(), emptyList()), Instant.parse("2026-12-08T01:30:00Z"))
    assertEquals(listOf(ComingUp.Run("Schedule", "velero", "nightly", Instant.parse("2026-12-08T02:00:00Z"), "velero.io")), runs)
    assertNull(CrossplaneModule.runsAhead(CrossplaneLists(emptyList(), emptyList()), Instant.EPOCH))
  }

  /** The versions of a kind told twice would be those of only one of the two, and a pin or Now would skip a kind told by none. */
  @Test
  fun eachKindOfAModuleIsKnownOnce() {
    assertEquals(emptyList<Pair<String, String>>(), KnownVersions.all.groupBy { it.group to it.kind }.filterValues { it.size > 1 }.keys.toList())
    for (module in IntegrationModules.all) {
      val known = module.known.map { it.group to it.kind }
      for ((group, kinds) in module.watched) for (kind in kinds - module.unserved) assertTrue("$kind of $group", group to kind in known)
      for (type in module.searched) assertTrue("$type", module.known.any { it.group == type.group && it.kind == type.kind && type.version in it.versions })
    }
    assertEquals(listOf("v2", "v1"), KnownVersions.of("apiextensions.crossplane.io", "CompositeResourceDefinition")?.versions)
    assertEquals(listOf("v2alpha1"), KnownVersions.of("velero.io", "DataUpload")?.versions)
    assertEquals(listOf("v1beta1"), KnownVersions.of("karpenter.azure.com", "AKSNodeClass")?.versions)
  }

  @Test
  fun theScreenOfAnObjectSaysWhetherItReadsASecret() {
    val release = ObjectKey(Helm.KIND, "shop", "web", Helm.GROUP)
    assertTrue(IntegrationModules.screenOf(release)!!.readsSecret)
    assertFalse(IntegrationModules.screenOf(release.copy(namespace = null))!!.readsSecret)
    assertNull(IntegrationModules.screenOf(ObjectKey("Deployment", "shop", "web")))
    assertTrue(IntegrationModules.keepsState("helm.sh/release.v1"))
    assertFalse(IntegrationModules.keepsState("Opaque"))
  }

  /** A short name two modules give, or one that Search has of its own, would list the objects of only one of them. */
  @Test
  fun eachShortNameOfAKindIsReadBySearch() {
    for (module in IntegrationModules.all) for ((word, kind) in module.words) {
      assertEquals(word, word.lowercase())
      assertEquals("$word of ${module.kind}", kind, Search.kindFor(word))
    }
    assertEquals(Helm.KIND, Search.kindFor("Releases"))
    assertEquals("Backup", Search.kindFor("backups"))
    assertEquals("Repository", Search.kindFor("kopiarepo"))
  }

  @Test
  fun aKindTheApiServerDoesNotServeIsListedFromItsModule() {
    assertTrue(IntegrationModules.unserved(Helm.KIND))
    assertFalse(IntegrationModules.unserved("Backup"))
    val revision = HelmRevision("web", "shop", 3, Helm.FAILED, null, HelmStorage.SECRET)
    val read = ModuleRead.of(HelmModule, HelmList(listOf(HelmRelease(revision, listOf(revision))), secretsDenied = false), Instant.EPOCH)
    assertEquals(listOf(Triple(Helm.KIND, "shop", Helm.FAILED)), read.indexed.map { Triple(it.kind, it.name, it.problem) })
  }

  @Test
  fun theStatesOfAModuleAreOfOneKind() {
    assertEquals(KarpenterModule, IntegrationModules.stating("karpenter.sh", "NodePool"))
    assertNull(IntegrationModules.stating("karpenter.sh", "NodeClaim"))
  }

  @Test
  fun kindsAreToldApartByGroup() {
    val cluster = Json.parseToJsonElement("""{"metadata":{"name":"x"},"spec":{},"status":{}}""").jsonObject
    fun hasPage(group: String, kind: String) = IntegrationModules.page(group, kind, cluster, Instant.parse("2026-12-05T12:00:00Z")) != null
    assertTrue(hasPage("postgresql.cnpg.io", "Cluster"))
    assertFalse(hasPage("cluster.x-k8s.io", "Cluster"))
    assertFalse(hasPage("networking.istio.io", "Gateway"))
    assertTrue(hasPage("monitoring.coreos.com", "PrometheusRule"))
    assertFalse(hasPage("cert-manager.io", "Order"))
  }

  /** The code of an integration sits beside its module, where a change of it is looked for. */
  @Test
  fun theFilesOfAModuleAreInItsPackage() {
    val root = File("src/main/kotlin/casa/nerds/lookout")
    val shared = listOf("kube", "data").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" }.map { f -> f.name }.toList() }
    assertTrue("run from the app's folder", shared.size > 100)
    for (module in IntegrationModules.all) {
      val name = module.javaClass.simpleName.removeSuffix("Module")
      assertEquals("files of $name outside integrations/", emptyList<String>(), shared.filter { it.startsWith(name) })
    }
  }

  /** Now, the widget, the snapshot and the sheet of a delete ask the list of modules: naming one there is how a part of it gets forgotten. */
  @Test
  fun sharedCodeNamesNoModule() {
    val root = File("src/main/kotlin/casa/nerds/lookout")
    val shared = listOf("ui/now", "ui/search", "widget", "store").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" }.toList() } + listOf("data/ClusterData.kt", "data/DeleteScopes.kt", "kube/Deletes.kt", "kube/Search.kt", "kube/KnownVersions.kt", "kube/ObjectRef.kt", "kube/ScaleUpEvents.kt", "kube/NodePools.kt", "kube/QuietNow.kt", "kube/FormCustoms.kt", "kube/InlineCredentials.kt", "kube/KindPages.kt", "ui/objects/ConfirmDelete.kt", "kube/KubeWrites.kt", "kube/ModuleWrite.kt", "kube/SchemaFields.kt", "ui/objects/ConfirmWrite.kt", "ui/objects/WriteAdmission.kt", "ui/objects/ObjectPageModel.kt", "ui/objects/ObjectViewModel.kt", "ui/objects/ObjectScreen.kt", "kube/Attention.kt", "kube/AttentionGroups.kt", "navigation/NowTargets.kt", "navigation/Owners.kt", "LookoutApp.kt", "navigation/Destinations.kt", "navigation/LargeScreen.kt", "navigation/LargeScreenScene.kt", "navigation/LastView.kt", "navigation/Panes.kt", "navigation/Routes.kt", "ui/orbit/FleetViewModel.kt", "navigation/PinState.kt").map { File(root, it) }
    assertTrue("run from the app's folder", shared.size > 20)
    // Beside the module: the files of a Velero backup are fetched by a write, the payload of a Helm
    // release when its page asks for it, and the charts of its revisions are kept in a file of their own.
    val beside = mapOf(VeleroModule to setOf("ClusterData.kt"), HelmModule to setOf("ClusterData.kt", "Snapshots.kt"))
    for (module in beside.keys) assertFalse(File(root, "data/ClusterData.kt").readText().contains("IntegrationKind.${module.kind}"))
    for (module in IntegrationModules.all) {
      val named = shared.associate { f -> f.name to f.readLines().count { module.kind.name in it || module.kind.title in it } }.filterValues { it > 0 } - beside[module].orEmpty()
      assertEquals("${module.kind} is named in shared code", emptyMap<String, Int>(), named)
      for (other in module.kinds - module.kind) assertFalse("$other is named in shared code", shared.any { other.name in it.readText() })
    }
  }
}
