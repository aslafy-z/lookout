package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.Carried
import casa.nerds.lookout.kube.Carrier
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.talos.Definitions
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.store.Uses
import java.time.Instant

class SearchUiStateTest {

  private val index =
    listOf(
      IndexedObject("ConfigMap", "monitoring", "loki"),
      IndexedObject("ConfigMap", "monitoring", "alloy"),
      IndexedObject("Pod", "monitoring", "loki-0"),
      IndexedObject("Pod", "media", "jellyfin-0"),
    )

  private fun state(q: String) = searchUiState("c", index, null, q, 50, null, null, talos = false)

  @Test
  fun theKindInTheQueryNarrowsAndTheChipsStillCountEveryKind() {
    val s = state("ns:monitoring kind:cm ")
    assertEquals("ConfigMap", s.kindFilter)
    assertEquals(listOf("alloy", "loki"), s.hits.map { it.obj.name })
    assertEquals(listOf("ConfigMap" to 2, "Pod" to 1), s.kindCounts)
  }

  @Test
  fun nothingFoundWhereAListWasRefusedOrFailedIsNoCount() {
    fun blank(found: List<IndexedObject>, refused: List<String> = emptyList(), unread: List<String> = emptyList(), problem: String? = null) =
      searchUiState("c", found, problem?.let(::raw), "", 50, null, null, talos = false, refused = refused, unread = unread)
    val empty = blank(emptyList())
    assertTrue("an empty cluster", empty.counted && !empty.limited)
    val refused = blank(emptyList(), refused = listOf("Pod", "Secret"))
    assertTrue(refused.limited && !refused.counted)
    assertEquals("the notice tells it", emptyList<String>(), refused.notSearched)
    val failed = blank(emptyList(), unread = listOf("Secret", "Job"))
    assertEquals(listOf("Job", "Secret"), failed.notRead)
    assertFalse(failed.counted || failed.limited)
    assertFalse(blank(emptyList(), problem = "timeout").counted)
    val some = blank(index, refused = listOf("Secret"), unread = listOf("Job"))
    assertTrue("what it holds is counted", some.counted && !some.limited && some.notRead.isEmpty())
  }

  @Test
  fun poolCompletesFromThePoolsOfTheNodes() {
    val nodes = index + listOf(IndexedObject("Node", null, "a", pool = "batch"), IndexedObject("Node", null, "b", pool = "batch"), IndexedObject("Node", null, "c", pool = "web"), IndexedObject("Node", null, "d"))
    fun pools(q: String) = searchUiState("c", nodes, null, q, 50, null, null, talos = false)
    assertEquals(listOf("pool:batch", "pool:web"), pools("pool:").completions)
    assertEquals(listOf("pool:batch"), pools("pool:b").completions)
    assertEquals(listOf("a", "b"), pools("pool:batch").hits.map { it.obj.name })
    // The filter is offered only where a node has a pool.
    assertTrue(pools("").pools)
    assertEquals(false, state("").pools)
  }

  @Test
  fun thePageListsTheValuesOfTheFilterBeingTyped() {
    val all =
      index +
        listOf(
          IndexedObject("Namespace", null, "default"),
          IndexedObject("Namespace", null, "media"),
          IndexedObject("Pod", "media-dev", "web-0", node = "worker-1"),
          IndexedObject("Node", null, "worker-1", pool = "batch"),
          IndexedObject("Node", null, "worker-2"),
        )
    fun choices(q: String) = searchUiState("c", all, null, q, 50, null, null, talos = false).valueChoices.map { it.token to it.count }
    assertEquals(listOf("ns:media" to 1, "ns:media-dev" to 1, "ns:monitoring" to 3, "ns:default" to 0), choices("ns:"))
    assertEquals("found inside a name too", listOf("ns:media-dev" to 1), choices("ns:DEV"))
    // Counted in what the rest of the query keeps.
    assertEquals(listOf("ns:monitoring" to 2, "ns:default" to 0, "ns:media" to 0, "ns:media-dev" to 0), choices("kind:cm ns:"))
    assertEquals(listOf("on:worker-1" to 1, "on:worker-2" to 0), choices("on:"))
    assertEquals(listOf("pool:batch" to 1), choices("pool:"))
    assertEquals("the closest when none holds it", listOf("ns:monitoring" to 3), choices("ns:monitring"))
    assertEquals(emptyList<Pair<String, Int>>(), choices("ns:nowhere"))
    // A whole name, a finished word or another filter lists what is found.
    listOf("ns:media", "ns:me ", "kind:", "media").forEach { assertEquals(it, emptyList<Pair<String, Int>>(), choices(it)) }
  }

  @Test
  fun whatIsUsedOftenComesBeforeItsLikesOnly() {
    val all = listOf("grafana", "grafana-agent", "grafana-db", "old-grafana").map { IndexedObject("Deployment", "monitoring", it) } + IndexedObject("Namespace", null, "media") + IndexedObject("Namespace", null, "monitoring")
    fun used(vararg names: String) = names.flatMap { listOf(it, it, it) }.foldIndexed(Uses.NONE) { i, uses, name -> uses.opened("Deployment", "monitoring", name, (i + 1) * 7_200_000L) }
    fun names(q: String, uses: Uses) = searchUiState("c", all, null, q, 50, null, null, talos = false, used = uses).hits.map { it.obj.name }
    assertEquals(listOf("grafana", "grafana-db", "grafana-agent", "old-grafana"), names("grafana", Uses.NONE))
    assertEquals("before the names that start the same", listOf("grafana", "grafana-agent", "grafana-db", "old-grafana"), names("grafana", used("grafana-agent")))
    assertEquals("never before a better match", listOf("grafana", "grafana-db", "grafana-agent", "old-grafana"), names("grafana", used("old-grafana")))
    assertEquals("a list by namespace keeps its order", names("ns:monitoring", Uses.NONE), names("ns:monitoring", used("old-grafana")))
    val values = searchUiState("c", all, null, "ns:", 50, null, null, talos = false, used = used("grafana")).valueChoices.map { it.name }
    assertEquals(listOf("monitoring", "media"), values)
  }

  @Test
  fun labelsCompleteFromTheObjectsTheRestOfTheQueryKeeps() {
    val key = "app.kubernetes.io/name"
    val labelled =
      listOf(
        IndexedObject("Pod", "media", "jellyfin-0", mapOf(key to "jellyfin")),
        IndexedObject("Pod", "shop", "web-0", mapOf(key to "web")),
        IndexedObject("Service", "shop", "web", mapOf(key to "web", "tier" to "front")),
        IndexedObject("ReplicaSet", "shop", "web-1", mapOf("only-here" to "x")),
      )
    fun of(q: String) = searchUiState("c", labelled, null, q, 50, null, null, talos = false)
    assertEquals(listOf("$key="), of("app.kube").labelKeys)
    assertEquals(listOf("$key=web", "$key=jellyfin"), of("$key=").completions)
    assertEquals(listOf("$key=jellyfin"), of("ns:media $key=").completions)
    assertEquals(listOf("web-0"), of("kind:pod $key=web").hits.map { it.obj.name })
    assertEquals(emptyList<String>(), of("kind:pod tie").labelKeys)
    assertEquals(listOf("tier="), of("svc tie").labelKeys)
    assertEquals(listOf("tier="), of("tie").labelKeys)
    assertEquals("a ReplicaSet is not listed", emptyList<String>(), of("only").labelKeys)
    assertEquals(emptyList<String>(), of("$key=web ").completions)
  }

  @Test
  fun aMistakeListsTheClosestNamesAndSaysSo() {
    val s = state("jelyfin")
    assertEquals("jelyfin", s.closeTo)
    assertEquals("jellyfin-0", s.hits.first().obj.name)
    assertNull(state("jellyfin").closeTo)
    val ns = index + IndexedObject("Namespace", null, "monitoring")
    fun of(q: String) = searchUiState("c", ns, null, q, 50, null, null, talos = false).completions
    assertEquals(listOf("ns:monitoring"), of("ns:monitring"))
    assertEquals(listOf("ns:monitoring"), of("ns:moni"))
  }

  @Test
  fun aRowDoesNotSayTheNamespaceTheQueryNames() {
    assertTrue(state("ns:monitoring").inNamespace)
    assertTrue(state("ns:monitoring al").inNamespace)
    assertFalse(state("kind:cm").inNamespace)
    assertEquals("one kind, by namespace", listOf("ConfigMap"), state("kind:cm ").hits.map { it.obj.kind }.distinct())
  }

  @Test
  fun withoutAKindNothingIsSelected() {
    val s = state("ns:monitoring")
    assertEquals(null, s.kindFilter)
    assertEquals(3, s.hits.size)
  }

  @Test
  fun aWordThatNamesACustomKindListsItsObjectsBeforeTheNameMatches() {
    val kind = ApiKind(ResourceType("CephCluster", "ceph.rook.io", "v1", "cephclusters", namespaced = true), "cephcluster", emptyList())
    val cat = ApiCatalog(listOf(kind))
    val objects = listOf(IndexedObject("CephCluster", "rook-ceph", "rook-ceph", group = "ceph.rook.io"))
    val idx = index + IndexedObject("ConfigMap", "rook-ceph", "grafana-dashboard-cephcluster")
    val s = searchUiState("c", idx, null, "cephcluster", 50, cat, CustomList(kind, objects, null), talos = false)
    assertEquals(listOf("rook-ceph", "grafana-dashboard-cephcluster"), s.hits.map { it.obj.name })
    assertEquals(null, s.kindFilter)
    assertEquals(null, searchUiState("c", idx, null, "cephcluster", 50, cat, CustomList(kind, null, raw("forbidden")), talos = false).problem)
  }

  private val withReleases =
    index + IndexedObject("Release", "helm-demo", "shop", group = "helm.sh") + IndexedObject("Release", "media", "jellyfin", group = "helm.sh") + IndexedObject("ConfigMap", "kube-system", "helm-values")

  @Test
  fun theWordHelmListsTheReleasesBeforeTheNameMatches() {
    val s = searchUiState("c", withReleases, null, "helm", 50, null, null, talos = false)
    assertEquals(listOf("shop", "jellyfin", "helm-values"), s.hits.map { it.obj.name })
    assertEquals(listOf("jellyfin", "shop"), searchUiState("c", withReleases, null, "releases", 50, null, null, talos = false).hits.map { it.obj.name }.sorted())
  }

  @Test
  fun aReleaseIsFoundByItsNameAndByItsKind() {
    assertEquals(listOf("Release" to "shop"), searchUiState("c", withReleases, null, "shop", 50, null, null, talos = false).hits.map { it.obj.kind to it.obj.name })
    val named = searchUiState("c", withReleases, null, "helm jelly", 50, null, null, talos = false)
    assertEquals("Release", named.kindFilter)
    assertEquals(listOf("jellyfin"), named.hits.map { it.obj.name })
    assertEquals(listOf("shop", "jellyfin"), searchUiState("c", withReleases, null, "kind:release ", 50, null, null, talos = false).hits.map { it.obj.name })
  }

  @Test
  fun aKindWordThatIsAPartOfANameFindsTheNameToo() {
    val idx = listOf(IndexedObject("Node", null, "exporter-host"), IndexedObject("DaemonSet", "monitoring", "prometheus-node-exporter"), IndexedObject("Pod", "monitoring", "prometheus-node-exporter-x2x7q"))
    fun asked(q: String) = searchUiState("c", idx, null, q, 50, null, null, talos = false)
    val both = asked("node exporter")
    assertEquals(listOf("exporter-host", "prometheus-node-exporter", "prometheus-node-exporter-x2x7q"), both.hits.map { it.obj.name })
    // No chip is selected over a list of several kinds, and each counts what the list has.
    assertNull(both.kindFilter)
    assertEquals(mapOf("Node" to 1, "DaemonSet" to 1, "Pod" to 1), both.kindCounts.toMap())
    assertEquals(listOf("prometheus-node-exporter-x2x7q"), asked("node exporter kind:pod ").hits.map { it.obj.name })
    assertEquals(listOf("exporter-host"), asked("kind:node exporter").hits.map { it.obj.name })
  }

  @Test
  fun theKindPickerStartsWithTheKindsBrowseHasNoRowFor() {
    val cat = ApiCatalog(listOf(builtIn("Pod", "po"), builtIn("ConfigMap", "cm"), ApiKind(ResourceType("Widget", "example.com", "v1", "widgets", namespaced = true), "widget", emptyList())))
    fun choices(q: String) = searchUiState("c", index, null, q, 50, cat, null, talos = false)
    assertEquals(listOf("Widget", "ConfigMap", "Pod"), choices("kind:").kindChoices.map { it.kind })
    // The bar over the keyboard keeps the common kinds first, as the list does once a letter is typed.
    assertEquals(listOf("kind:cm", "kind:pod", "kind:widget"), choices("kind:").completions)
    assertEquals(listOf("Pod"), choices("kind:po").kindChoices.map { it.kind })
  }

  @Test
  fun aKindOfBrowseWhoseNameIsAnothersIsAskedByItsGroup() {
    val database = ApiKind(ResourceType("Cluster", "postgresql.cnpg.io", "v1", "clusters", namespaced = true), "cluster", emptyList())
    val fleet = ApiKind(ResourceType("Cluster", "cluster.x-k8s.io", "v1", "clusters", namespaced = true), "cluster", emptyList())
    val idx = index + IndexedObject("Cluster", "db", "pg-main", group = "postgresql.cnpg.io")
    assertEquals(mapOf("Cluster" to "clusters.postgresql.cnpg.io"), searchUiState("c", idx, null, "", 50, ApiCatalog(listOf(database, fleet)), null, talos = false).kindWords)
    assertEquals(emptyMap<String, String>(), searchUiState("c", idx, null, "", 50, ApiCatalog(listOf(database)), null, talos = false).kindWords)
  }

  /** Two rows with one key would end the app. */
  @Test
  fun anObjectReadAtTwoMomentsIsOneRow() {
    val kind = ApiKind(ResourceType("Backup", "velero.io", "v1", "backups", namespaced = true), "backup", emptyList())
    val indexed = IndexedObject("Backup", "velero", "backup-nightly", mapOf("run" to "1"), group = "velero.io")
    val read = indexed.copy(labels = mapOf("run" to "2"))
    for (q in listOf("backups", "backup nightly")) {
      val s = searchUiState("c", listOf(indexed), null, q, 50, ApiCatalog(listOf(kind)), CustomList(kind, listOf(read), null), talos = false)
      assertEquals(q, listOf(read), s.hits.map { it.obj })
    }
  }

  private fun builtIn(kind: String, short: String) = ApiKind(ResourceTypes.forKind(kind)!!, kind.lowercase(), listOf(short))

  @Test
  fun aKindOfKubernetesOutOfTheIndexIsReadWhenItIsNamed() {
    val volumes = builtIn("PersistentVolume", "pv")
    assertTrue(volumes.builtIn)
    assertFalse(volumes.indexed)
    val cat = ApiCatalog(listOf(volumes, builtIn("Pod", "po")))
    val objects = listOf(IndexedObject("PersistentVolume", null, "pvc-1"), IndexedObject("PersistentVolume", null, "pvc-2"))
    for (word in listOf("kind:pv ", "kind:persistentvolume ", "kubectl get persistentvolumes")) {
      val s = searchUiState("c", index, null, word, 50, cat, CustomList(volumes, objects, null), talos = false)
      assertEquals(word, listOf("pvc-1", "pvc-2"), s.hits.map { it.obj.name })
      assertEquals("PersistentVolume", s.kindFilter)
    }
    // It is one of the other kinds Browse counts, and an indexed one is not.
    assertEquals(1, searchUiState("c", index, null, "", 50, cat, null, talos = false).otherKinds)
  }

  @Test
  fun aKindBrowseHasARowForIsNotCountedAmongTheOthers() {
    val backups = ApiKind(ResourceType("Backup", "velero.io", "v1", "backups", namespaced = true), "backup", emptyList())
    val cat = ApiCatalog(listOf(backups))
    assertEquals(1, searchUiState("c", index, null, "", 50, cat, null, talos = false).otherKinds)
    assertEquals(0, searchUiState("c", index + IndexedObject("Backup", "velero", "nightly", group = "velero.io"), null, "", 50, cat, null, talos = false).otherKinds)
  }

  private val machines = TalosTypes(Definitions.catalog(), null)

  private fun talos(q: String, idx: List<IndexedObject> = index, types: TalosTypes? = machines, cat: ApiCatalog? = null) = searchUiState("c", idx, null, q, 50, cat, null, talos = true, types)

  @Test
  fun aWordThatNamesATalosTypeListsItBeforeTheObjects() {
    val idx = index + IndexedObject("ConfigMap", "kube-system", "machinestatus-notes")
    val s = talos("MachineStatus", idx)
    assertEquals(TalosTypeHit("MachineStatuses.runtime.talos.dev", "MachineStatuses", "runtime.talos.dev"), s.talosNamed)
    assertEquals(listOf("machinestatus-notes"), s.hits.map { it.obj.name })
    assertEquals(emptyList<TalosTypeHit>(), s.talosTypes)
    assertFalse(s.indexing)
  }

  @Test
  fun aWordThatStartsTalosTypesListsThem() {
    val s = talos("mount")
    assertEquals(null, s.talosNamed)
    assertEquals(listOf("MountStatuses.block.talos.dev", "MountStatuses.runtime.talos.dev"), s.talosTypes.map { it.type })
    assertEquals(0, s.talosMore)
    // Two letters name a type by its alias only: "di" is not "disks".
    assertEquals(emptyList<TalosTypeHit>(), talos("di").talosTypes)
    assertEquals("Disks", talos("disk").talosNamed?.name)
  }

  @Test
  fun aLongListOfTalosTypesIsCutWithItsRestCounted() {
    val many = TalosTypes(casa.nerds.lookout.talos.TalosCatalog.of((1..8).map { casa.nerds.lookout.talos.CosiResource("rd$it", Definitions.spec("Link${it}Statuses.net.talos.dev", "network", listOf("link${it}status"))) }), null)
    val s = talos("link", types = many)
    assertEquals(5, s.talosTypes.size)
    assertEquals(3, s.talosMore)
    assertEquals("link", s.typeWord)
    val scoped = talos("talos:link", types = many)
    assertEquals(8, scoped.talosTypes.size)
    assertEquals(0, scoped.talosMore)
  }

  @Test
  fun kubernetesFiltersKeepTalosTypesOut() {
    assertEquals(null, talos("ns:monitoring members").talosNamed)
    assertEquals(null, talos("members is:failing").talosNamed)
    assertEquals(null, talos("members loki").talosNamed)
  }

  @Test
  fun typesThatHoldSecretsAreListedAsTheOthers() {
    assertEquals("MachineConfigs.config.talos.dev", talos("mc").talosNamed?.type)
    assertEquals(listOf("OSRootSecrets.secrets.talos.dev", "TrustdCertificates.secrets.talos.dev"), talos("talos:secret").talosTypes.map { it.type })
  }

  @Test
  fun aWordThatNamesAKindListsTheKindOverItsObjects() {
    val certificates = ApiKind(ResourceType("Certificate", "cert-manager.io", "v1", "certificates", namespaced = true), "certificate", listOf("cert"))
    val cat = ApiCatalog(listOf(certificates))
    val objects = listOf("argocd" to "argocd-server", "home" to "mqtt").map { (ns, name) -> IndexedObject("Certificate", ns, name, group = "cert-manager.io") }
    fun found(q: String, read: List<IndexedObject>? = objects) = searchUiState("c", index, null, q, 50, cat, CustomList(certificates, read, null), talos = false)
    val s = found("Certificate")
    assertEquals(KindHit("Certificate", "cert-manager.io", 2, "kind:certificate "), s.kindNamed)
    assertEquals("certificate", s.typeWord.lowercase())
    assertTrue(s.typesOverObjects)
    // The rest of the query stays, and the count follows it.
    assertEquals(KindHit("Certificate", "cert-manager.io", 1, "ns:home kind:certificate "), found("ns:home cert").kindNamed)
    assertEquals("cert", found("ns:home cert").typeWord)
    // Nothing is counted before the objects are read.
    assertEquals(null, found("certificate", read = null).kindNamed?.count)
    // A list that keeps to the kind does not say it over itself.
    assertNull(found("kind:certificate ").kindNamed)
    assertNull(found("argocd").kindNamed)
    // A kind of the index is counted there, without a read of its own.
    assertEquals(KindHit("Pod", "", 2, "kind:pod "), searchUiState("c", index, null, "pod", 50, ApiCatalog(listOf(builtIn("Pod", "po"))), null, talos = false).kindNamed)
  }

  @Test
  fun fewerTalosTypesStandOverObjects() {
    val many = TalosTypes(casa.nerds.lookout.talos.TalosCatalog.of((1..8).map { casa.nerds.lookout.talos.CosiResource("rd$it", Definitions.spec("Link${it}Statuses.net.talos.dev", "network", listOf("link${it}status"))) }), null)
    val s = talos("link", index + IndexedObject("ConfigMap", "kube-system", "links"), many)
    assertEquals(3, s.talosTypes.size)
    assertEquals(5, s.talosMore)
    assertTrue(s.typesOverObjects)
  }

  @Test
  fun theTalosTokenListsTypesAndNoObjects() {
    val idx = index + IndexedObject("ConfigMap", "kube-system", "members")
    val all = talos("talos:", idx)
    assertTrue(all.talosScope)
    assertEquals(emptyList<String>(), all.hits.map { it.obj.name })
    assertEquals(11, all.talosTypes.size)
    // The types worth a shortcut come first.
    assertEquals("MachineStatuses", all.talosTypes.first().name)
    assertEquals(listOf("talos:machinestatus", "talos:m", "talos:mountstatus.block"), all.completions.take(3))
    val one = talos("talos:members ", idx)
    assertEquals("Members", one.talosNamed?.name)
    assertEquals(emptyList<TalosTypeHit>(), one.talosTypes)
    assertEquals(emptyList<String>(), one.hits.map { it.obj.name })
    assertEquals(emptyList<Pair<String, Int>>(), one.kindCounts)
  }

  @Test
  fun wordsAfterTheTalosTokenAreCarriedAsTheValueFilter() {
    val s = talos("talos:members cp-1")
    assertEquals("Members", s.talosNamed?.name)
    assertEquals("cp-1", s.talosFilter)
    // The other types the word starts are left out once it has rows to find.
    val links =
      TalosTypes(
        casa.nerds.lookout.talos.TalosCatalog.of(
          listOf("LinkStatuses" to "link", "LinkSpecs" to "linkspec").map { (name, alias) -> casa.nerds.lookout.talos.CosiResource(name, Definitions.spec("$name.net.talos.dev", "network", listOf(alias))) }
        ),
        null,
      )
    assertEquals(listOf("LinkSpecs"), talos("talos:link", types = links).talosTypes.map { it.name })
    assertEquals(emptyList<TalosTypeHit>(), talos("talos:link eth0", types = links).talosTypes)
    assertEquals("", talos("members").talosFilter)
  }

  @Test
  fun kindCompletionOffersTalosTypesAfterTheKinds() {
    val kind = ApiKind(ResourceType("MachineDeployment", "cluster.x-k8s.io", "v1", "machinedeployments", namespaced = true), "machinedeployment", emptyList())
    val s = talos("kind:machine", cat = ApiCatalog(listOf(kind)))
    assertEquals(listOf("MachineDeployment"), s.kindChoices.map { it.kind })
    assertEquals(listOf("MachineStatuses", "MachineConfigs"), s.talosTypes.map { it.name })
    // With no kind to complete, the bar offers the Talos types.
    assertEquals(listOf("kind:machinestatus"), talos("kind:machinest").completions)
    // `kind:` alone lists kinds only.
    assertEquals(emptyList<TalosTypeHit>(), talos("kind:").talosTypes)
  }

  @Test
  fun aKindFilterThatNamesNoKindButATalosTypeListsIt() {
    assertEquals("Members", talos("kind:members ").talosNamed?.name)
    // A kind that lists objects keeps to them.
    assertEquals(null, talos("kind:pod ").talosNamed)
  }

  @Test
  fun isTalosKeepsTheTypesAndIsKubernetesTheObjects() {
    val idx = index + IndexedObject("ConfigMap", "kube-system", "members")
    val all = talos("is:talos ", idx)
    assertTrue(all.talosScope)
    assertEquals(11, all.talosTypes.size)
    assertEquals(emptyList<String>(), all.hits.map { it.obj.name })
    val started = talos("is:talos kind:mount", idx)
    assertEquals(listOf("MountStatuses", "MountStatuses"), started.talosTypes.map { it.name })
    assertEquals("kind:mountstatus.block", started.completions.first())
    // The kind or the first word names the type, the rest is for its rows, in any order.
    for (q in listOf("is:talos kind:members cp-1", "members cp-1 is:talos", "talos:members cp-1")) {
      assertEquals(q, "Members" to "cp-1", talos(q, idx).let { it.talosNamed?.name to it.talosFilter })
    }
    val objects = talos("members is:kubernetes", idx)
    assertEquals(listOf("members"), objects.hits.map { it.obj.name })
    assertFalse(objects.mixed)
    assertTrue(talos("members", idx).mixed)
  }

  @Test
  fun aKindOfBothSidesListsTheTalosTypeAndItsObjects() {
    val types = TalosTypes(casa.nerds.lookout.talos.TalosCatalog.of(listOf(casa.nerds.lookout.talos.CosiResource("Services", Definitions.spec("Services.v1alpha1.talos.dev", "runtime", listOf("service", "svc"))))), null)
    val idx = listOf(IndexedObject("Service", "web", "shop"))
    val s = talos("kind:service ", idx, types)
    assertEquals(listOf("shop"), s.hits.map { it.obj.name })
    assertEquals(null, s.talosNamed)
    assertEquals(listOf("Services"), s.talosTypes.map { it.name })
    assertTrue(s.typesOverObjects)
    assertEquals(emptyList<TalosTypeHit>(), talos("kind:service is:kubernetes ", idx, types).talosTypes)
    assertEquals("Services", talos("kind:service is:talos ", idx, types).talosNamed?.name)
  }

  @Test
  fun typesAreReadOnlyForAQueryThatMayNameOne() {
    assertEquals(null, talosWord(""))
    assertEquals(null, talosWord("ns:monitoring "))
    assertEquals(null, talosWord("kind:"))
    assertEquals(null, talosWord("loki grafana"))
    assertEquals("ms", talosWord("ms"))
    assertEquals("", talosWord("talos:"))
    assertEquals("link", talosWord("talos:link eth0"))
    assertEquals("mach", talosWord("kind:mach"))
    assertEquals("members", talosWord("kind:members "))
  }

  @Test
  fun withoutTalosOrBeforeItsTypesAreReadNothingIsListed() {
    assertEquals(null, searchUiState("c", index, null, "members", 50, null, null, talos = false, machines).talosNamed)
    val reading = talos("talos:members", types = TalosTypes(null, null))
    assertTrue(reading.indexing)
    assertFalse(talos("members", types = TalosTypes(null, null)).indexing)
    val failed = talos("talos:members", types = TalosTypes(null, raw("Talos API: no answer in 10 s")))
    assertFalse(failed.indexing)
    assertEquals(raw("Talos API: no answer in 10 s"), failed.problem)
    assertEquals(null, talos("members", types = TalosTypes(null, raw("Talos API: no answer in 10 s"))).problem)
  }

  private val family =
    listOf(
      IndexedObject("Deployment", "media", "web", uid = "d1"),
      IndexedObject("ReplicaSet", "media", "web-1", uid = "r1", owners = listOf("d1")),
      IndexedObject("Pod", "media", "web-1-a", uid = "p1", owners = listOf("r1")),
      IndexedObject("ConfigMap", "media", "web-config"),
      IndexedObject("Service", "media", "web"),
    )

  private fun family(q: String, uses: UsesRead? = null) = searchUiState("c", family, null, q, 50, null, null, talos = false, uses = uses)

  @Test
  fun ofCompletesWithWhatOwnsAndUsesWithWhatAPodReads() {
    assertEquals(listOf("of:deploy/web", "of:rs/web-1"), family("of:we").completions)
    assertEquals(listOf("uses:cm/web-config"), family("uses:cm").completions)
  }

  @Test
  fun completionsIgnoreTheCaseAKeyboardPutsIn() {
    // A phone keyboard corrects `pvc` into `PVC`; Kubernetes names and kinds are lower case.
    assertEquals(listOf("uses:cm/web-config"), family("uses:CM/").completions)
    assertEquals(listOf("of:deploy/web", "of:rs/web-1"), family("of:We").completions)
    assertEquals(listOf("kind:deploy"), family("kind:Dep").completions)
  }

  @Test
  fun anOwnerThatIsNotThereIsSaidAndListsNothing() {
    val s = family("kind:pod of:deploy/gone ")
    assertEquals("deploy/gone", s.notFound)
    assertEquals(emptyList<SearchHit>(), s.hits)
    assertFalse(s.indexing)
    assertEquals(null, family("kind:pod of:deploy/web ").notFound)
  }

  @Test
  fun usesListsThePodsOnceTheirSpecsAreRead() {
    assertTrue(family("uses:cm/web-config ").indexing)
    val read = family("uses:cm/web-config ", UsesRead(setOf("media/web-1-a"), null))
    assertFalse(read.indexing)
    assertEquals(listOf("web-1-a"), read.hits.map { it.obj.name })
    assertEquals(raw("forbidden"), family("uses:cm/web-config ", UsesRead(null, raw("forbidden"))).problem)
  }

  @Test
  fun aHostOrAnImageListsWhatCarriesIt() {
    val all = index + listOf(IndexedObject("Ingress", "shop", "web", problem = "no address"), IndexedObject("Service", "db", "pg"), IndexedObject("Deployment", "shop", "cart"))
    val read =
      CarriedRead(
        mapOf(
          Carried.HOST to listOf(Carrier(IndexedObject("Ingress", "shop", "web"), listOf("shop.example.com"))),
          Carried.IMAGE to listOf(Carrier(IndexedObject("Deployment", "shop", "cart"), listOf("registry.example.com/cart:2"))),
          Carried.POD_IMAGE to listOf(Carrier(IndexedObject("Pod", "shop", "cart-1-a"), listOf("registry.example.com/cart:1"))),
        ),
        null,
      )
    fun of(q: String, carried: CarriedRead? = read) = searchUiState("c", all, null, q, 50, null, null, talos = false, carried = carried)
    val hit = of("https://shop.example.com/cart?id=3").hits.single()
    assertEquals("shop.example.com", hit.via)
    assertEquals("the one of the index, with what it says", "no address", hit.obj.problem)
    assertEquals(listOf("cart"), of("cart:2").hits.map { it.obj.name })
    assertEquals("the pod a rollout has not replaced yet", listOf("cart-1-a" to "registry.example.com/cart:1"), of("cart:1").hits.map { it.obj.name to it.via })
    assertEquals(listOf("web"), of("ns:shop shop.example.com").hits.map { it.obj.name })
    assertEquals(emptyList<SearchHit>(), of("ns:media shop.example.com ").hits)
    assertEquals(emptyList<SearchHit>(), of("kind:svc shop.example.com ").hits)
    assertTrue("while they are read", of("shop.example.com", null).indexing)
    assertFalse("a word of a name reads nothing", of("zzz", null).indexing)
    val part = CarriedRead(read.lists, null, unread = 50)
    assertEquals("the pods left to read", listOf(50, 0), listOf("cart:1", "shop.example.com").map { of(it, part).podsUnread })
    val failed = of("shop.example.com", CarriedRead(mapOf(Carried.HOST to null), raw("forbidden")))
    assertFalse(failed.indexing)
    assertEquals(raw("forbidden"), failed.problem)
    val local = of("pg.db.svc.cluster.local:5432", null)
    assertFalse("its Service is in the index", local.indexing)
    assertEquals(listOf("pg"), local.hits.map { it.obj.name })
  }

  @Test
  fun kindsTheCredentialsMayNotListAreToldAsNotSearched() {
    // A role that may list pods only: a Deployment's name finds nothing, and Search says it did not look there.
    val pods = listOf(IndexedObject("Pod", "shop", "web-1-a"))
    val refused = listOf("Service", "Deployment")
    val byName = searchUiState("c", pods, null, "cart", 50, null, null, talos = false, refused = refused)
    assertTrue(byName.hits.isEmpty())
    assertEquals(listOf("Deployment", "Service"), byName.notSearched)
    assertFalse(byName.kindNotSearched)
    val byKind = searchUiState("c", pods, null, "kind:deploy web", 50, null, null, talos = false, refused = refused)
    assertEquals(listOf("Deployment"), byKind.notSearched)
    assertTrue("said in place of No objects match", byKind.kindNotSearched)
    val podsAsked = searchUiState("c", pods, null, "kind:pod web", 50, null, null, talos = false, refused = refused)
    assertEquals(emptyList<String>(), podsAsked.notSearched)
    assertEquals(emptyList<String>(), searchUiState("c", pods, null, "", 50, null, null, talos = false, refused = refused).notSearched)
  }

  @Test
  fun ofAndUsesClaimNoAbsenceInAKindTheCredentialsMayNotList() {
    val pods = listOf(IndexedObject("Pod", "shop", "web-1-a"))
    val secret = searchUiState("c", pods, null, "uses:secret/db-pass ", 50, null, null, talos = false, refused = listOf("Secret"))
    assertNull(secret.notFound)
    assertEquals(listOf("Secret"), secret.notSearched)
    assertTrue(secret.kindNotSearched)
    val owner = searchUiState("c", pods, null, "of:deployment/web ", 50, null, null, talos = false, refused = listOf("Deployment"))
    assertNull(owner.notFound)
    assertEquals(listOf("Deployment"), owner.notSearched)
    // A kind that was searched still says the object is not there.
    assertEquals("secret/db-pass", searchUiState("c", pods, null, "uses:secret/db-pass ", 50, null, null, talos = false, refused = listOf("Deployment")).notFound)
  }

  @Test
  fun aKindWhoseReadFailedIsToldAsAFailedReadNotARefusal() {
    val pods = listOf(IndexedObject("Pod", "shop", "web-1-a"))
    val s = searchUiState("c", pods, null, "kind:secret db", 50, null, null, talos = false, unread = listOf("Secret"))
    assertEquals(emptyList<String>(), s.notSearched)
    assertEquals(listOf("Secret"), s.notRead)
    assertTrue(s.kindNotSearched)
  }

  @Test
  fun anIndexThatHoldsWhatItReadStaysSearchableUnderAStaleLine() {
    val offline = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("no network"))
    val pods = Loaded(listOf("p"), fetchedAt = 2_000L, error = offline)
    val metadata = Loaded(listOf("m"), fetchedAt = 1_000L, error = offline)
    val problem = IndexProblem.of(pods, metadata)!!
    // Dated by the older of the lists it holds.
    assertEquals(1_000L, problem.since)
    assertEquals(Freshness.Stale(Instant.ofEpochMilli(1_000L)), problem.stale?.freshness)
    val s = searchUiState("c", index, null, "loki", 50, null, null, talos = false, stale = problem.stale)
    assertEquals(listOf("loki", "loki-0"), s.hits.map { it.obj.name }.sorted())
    assertNull(s.problem)
    assertEquals(problem.stale, s.stale)
  }

  @Test
  fun anIndexThatHoldsNothingSaysWhyInsteadOfAStaleLine() {
    val offline = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("no network"))
    val problem = IndexProblem.of(Loaded<List<String>>(error = offline), Loaded(listOf("m"), fetchedAt = 1_000L))!!
    assertNull(problem.since)
    assertNull(problem.stale)
    assertNull(IndexProblem.of(Loaded(listOf("p"), fetchedAt = 1L), Loaded(listOf("m"), fetchedAt = 1L)))
  }
}
