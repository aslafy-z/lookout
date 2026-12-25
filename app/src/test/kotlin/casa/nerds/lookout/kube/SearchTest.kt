package casa.nerds.lookout.kube

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {

  private val index =
    listOf(
      IndexedObject("Deployment", "media", "jellyfin", mapOf("app" to "jellyfin")),
      IndexedObject("Pod", "media", "jellyfin-6d9f-tq2", mapOf("app" to "jellyfin")),
      IndexedObject("Service", "media", "jellyfin"),
      IndexedObject("Deployment", "media", "jellyseerr"),
      IndexedObject("Secret", "media", "jellyfin-api-key"),
      IndexedObject("Deployment", "staging", "jellyfin"),
      IndexedObject("Node", null, "jupiter"),
    )

  @Test
  fun aKindChipWritesItsKindIntoTheQuery() {
    assertEquals("ns:monitoring kind:cm ", Search.withKind("ns:monitoring", "ConfigMap"))
    assertEquals("ns:monitoring jelly kind:deploy ", Search.withKind("ns:monitoring kind:cm jelly ", "Deployment"))
    assertEquals("kind:PersistentVolume ", Search.withKind("", "PersistentVolume"))
    assertEquals("ns:monitoring ", Search.withKind("ns:monitoring kind:cm", null))
    assertEquals("", Search.withKind("kind:cm ", null))
  }

  @Test
  fun everyWordOfASearchMatchesTheNameOrTheNamespace() {
    val ceph =
      listOf(
        IndexedObject("Namespace", null, "rook-ceph"),
        IndexedObject("Deployment", "rook-ceph", "rook-ceph-operator"),
        IndexedObject("Deployment", "rook-ceph", "csi-rbdplugin-provisioner"),
        IndexedObject("ConfigMap", "monitoring", "grafana-dashboard-ceph-cluster"),
      )
    assertEquals(listOf("rook-ceph", "rook-ceph-operator", "csi-rbdplugin-provisioner"), Search.search(ceph, Search.parse("rook ceph")).map { it.obj.name })
    assertEquals(listOf("csi-rbdplugin-provisioner"), Search.search(ceph, Search.parse("ceph rbd")).map { it.obj.name })
  }

  @Test
  fun parsesFilters() {
    assertEquals(SearchQuery("jelly", "media", "Deployment", mapOf("app" to "x")), Search.parse("ns:media deploy/jelly app=x"))
  }

  @Test
  fun aPastedUrlIsReadAsItsHost() {
    assertEquals(SearchQuery("shop.example.com", "shop", null, emptyMap()), Search.parse("https://shop.example.com/cart?id=3 ns:shop"))
    assertEquals("10.0.0.7", Search.parse("http://10.0.0.7:8080/healthz").text)
  }

  @Test
  fun understandsAPastedKubectlLine() {
    val q = Search.parse("kubectl -n media logs pod/immich-ml-7f9c -f")
    assertEquals(SearchQuery("immich-ml-7f9c", "media", "Pod", emptyMap()), q)
  }

  @Test
  fun aPastedLineKeepsItsKindItsNameAndItsFiltersOnly() {
    fun q(text: String = "", kind: String? = null, labels: Map<String, String> = emptyMap(), ns: String? = "shop") = SearchQuery(text, ns, kind, labels)
    assertEquals(q(kind = "Pod"), Search.parse("kubectl --context prod get pods -n shop"))
    assertEquals(q(kind = "Service"), Search.parse("kubectl get services -n shop -o wide"))
    assertEquals(q("web-1"), Search.parse("kubectl logs -f web-1 -c app --tail 100 -n shop"))
    assertEquals(q("web-1"), Search.parse("$ kubectl -n shop exec -it web-1 -- sh -c ls"))
    assertEquals(q("web", "Service"), Search.parse("kubectl port-forward -n shop svc/web 8080:80"))
    assertEquals(q("web", "Deployment"), Search.parse("k rollout restart deployment web --namespace=shop"))
    assertEquals(q(kind = "Pod", labels = mapOf("app" to "web", "tier" to "front")), Search.parse("kubectl get po -n shop -l app=web,tier==front,env!=dev"))
    assertEquals(q(kind = "Pod", labels = mapOf("app" to "web")), Search.parse("kubectl get po -n shop --selector='app=web'"))
    // A verb is one only where kubectl has it: the name after a kind stays.
    assertEquals(q("restart", "Job"), Search.parse("kubectl get job restart -n shop"))
    // The catalog of the cluster knows the kinds the grammar does not.
    assertEquals(q("web", "certificate"), Search.parse("kubectl describe certificate web -n shop"))
    assertEquals(q("web", "certificate"), Search.parse("kubectl get certificate/web -n shop"))
    // Several kinds, or all of them, name none.
    for (kinds in listOf("all", "pods,svc")) assertEquals(q(), Search.parse("kubectl get $kinds -n shop"))
    assertEquals(q("web-1", "Pod"), Search.parse("describe pod/web-1 -n shop"))
  }

  @Test
  fun aKindIsNamedByItsPluralToo() {
    for ((word, kind) in listOf("services" to "Service", "nodes" to "Node", "configmaps" to "ConfigMap", "persistentvolumes" to "PersistentVolume", "Pod" to "Pod")) assertEquals(kind, Search.parse("kind:$word ").kind)
    assertEquals("Service", Search.parse("services/web").kind)
  }

  @Test
  fun aVerbOfKubectlAmongWordsIsAWord() {
    for (word in listOf("logs", "top", "exec", "edit", "restart", "victoria logs")) assertEquals(word, Search.parse(word).text)
  }

  @Test
  fun theLineBrowseGivesAsAnExampleIsUnderstood() {
    val hint = Regex("""name="search_paste_hint">Paste a kubectl line such as (.*?) and it""").find(File("src/main/res/values/strings.xml").readText())!!.groupValues[1]
    assertEquals(SearchQuery("x", "media", "Pod", emptyMap()), Search.parse(hint))
    assertEquals(SearchQuery("web-1", "media", null, emptyMap()), Search.parse("-n media logs web-1"))
    assertEquals(SearchQuery("logs", "media", null, emptyMap()), Search.parse("-n media logs"))
  }

  @Test
  fun aPastedLineEndsWhereTheShellTakesOver() {
    assertEquals(SearchQuery("web", null, "Pod", emptyMap()), Search.parse("kubectl get pods -A | grep web"))
    assertEquals(SearchQuery("web", null, "Pod", emptyMap()), Search.parse("kubectl get pods -A | grep -i 'web' | wc -l"))
    for (line in listOf("kubectl get secret db -o yaml | base64 -d", "kubectl get secret db -o yaml | grep key", "kubectl get secret db > db.yaml", "kubectl get secret db; ls", "kubectl get secret db && ls")) {
      assertEquals(line, SearchQuery("db", null, "Secret", emptyMap()), Search.parse(line))
    }
    // What a grep looks for in a log is no name, nor is what it leaves out.
    assertEquals("web-1", Search.parse("kubectl logs web-1 | grep error").text)
    assertEquals("", Search.parse("kubectl get pods | grep -v Running").text)
    assertEquals("web-1", Search.parse("kubectl exec web-1 -- sh -c 'ps | grep x'").text)
  }

  @Test
  fun aValueGluedToItsFlagIsRead() {
    assertEquals(SearchQuery("", "shop", "Pod", mapOf("app" to "web")), Search.parse("kubectl -nshop get pods -lapp=web"))
  }

  @Test
  fun aBareKindWordKeepsEveryWordForTheNames() {
    val q = Search.parse("node exporter")
    assertEquals("Node", q.kind)
    assertEquals("exporter", q.text)
    assertEquals("node exporter", q.words)
    // With a kind given as such, or from a kubectl line, there is nothing to guess.
    assertEquals(SearchQuery("node exporter", null, "Pod", emptyMap()), Search.parse("node exporter kind:pod"))
    for (strict in listOf("kind:node exporter", "node/exporter", "kubectl get node exporter")) assertEquals(SearchQuery("exporter", null, "Node", emptyMap()), Search.parse(strict))
  }

  @Test
  fun workloadsRankAboveTheirPodsAndServices() {
    val hits = Search.search(index, Search.parse("jellyfin"))
    assertEquals("Deployment", hits.first().obj.kind)
    assertTrue(hits.take(3).all { it.obj.name == "jellyfin" })
  }

  @Test
  fun namespaceFilterNarrows() {
    val hits = Search.search(index, Search.parse("ns:staging jelly"))
    assertEquals(listOf("staging"), hits.map { it.obj.namespace }.distinct())
  }

  @Test
  fun lettersInOrderStillMatch() {
    assertEquals("jellyseerr", Search.search(index, Search.parse("jlsr")).single().obj.name)
  }

  @Test
  fun substringMatchesHideLetterOnlyMatches() {
    val extra = listOf(IndexedObject("Node", null, "lookout-control-plane"), IndexedObject("Deployment", "kube-system", "coredns"))
    assertEquals(listOf("coredns"), Search.search(index + extra, Search.parse("core")).map { it.obj.name })
  }

  @Test
  fun marksTheMatchedRange() {
    val hit = Search.search(index, Search.parse("seerr")).single()
    assertEquals(listOf(5 until 10), hit.matched)
  }

  private val pods =
    listOf(
      IndexedObject("Pod", "media", "jellyfin-1", node = "jupiter"),
      IndexedObject("Pod", "media", "immich-ml-2", node = "saturn", problem = "CrashLoopBackOff"),
      IndexedObject("Pod", "db", "pg-0", node = "jupiter", problem = "Unschedulable"),
      IndexedObject("Deployment", "media", "immich-ml", problem = "1 pod CrashLoopBackOff"),
    )

  @Test
  fun onKeepsPodsOfThatMachine() {
    assertEquals(listOf("pg-0", "jellyfin-1"), Search.search(pods, Search.parse("on:jupiter")).map { it.obj.name }.sortedDescending())
  }

  @Test
  fun poolKeepsTheNodesOfThatPool() {
    val others = listOf(IndexedObject("Node", null, "batch-x7k2q"), IndexedObject("Node", null, "batch-m4pd9"), IndexedObject("Node", null, "web-b2c4d"), IndexedObject("Deployment", "media", "batch"))
    val index = Search.index(emptyList(), others, emptyMap(), nodePools = mapOf("batch-x7k2q" to "batch", "batch-m4pd9" to "batch", "web-b2c4d" to "web"))
    assertEquals("batch", Search.parse("pool:batch").pool)
    assertEquals(false, Search.parse("pool:batch").isEmpty)
    assertEquals(listOf("batch-m4pd9", "batch-x7k2q"), Search.search(index, Search.parse("pool:batch")).map { it.obj.name })
    assertEquals(listOf("batch-x7k2q"), Search.search(index, Search.parse("pool:batch x7")).map { it.obj.name })
    assertEquals(emptyList<String>(), Search.search(index, Search.parse("pool:gpu")).map { it.obj.name })
    assertEquals("pool:" to "ba", Search.completing("pool:ba"))
  }

  @Test
  fun isFailingListsEverythingFailingAndCombines() {
    assertEquals(3, Search.search(pods, Search.parse("is:failing")).size)
    assertEquals(listOf("pg-0"), Search.search(pods, Search.parse("is:failing on:jupiter")).map { it.obj.name })
    assertEquals(listOf("immich-ml"), Search.search(pods, Search.parse("is:failing deploy/")).map { it.obj.name })
  }

  @Test
  fun completesTheLastNamespaceOrMachineWord() {
    assertEquals("on:" to "jup", Search.completing("is:failing on:jup"))
    assertEquals("ns:" to "", Search.completing("ns:"))
    assertEquals(null, Search.completing("ns:media "))
    assertEquals("is:failing on:jupiter ", Search.complete("is:failing on:jup", "on:jupiter"))
    assertEquals("ns:media ", Search.complete("ns:me", "ns:media"))
  }

  @Test
  fun completesKindsByTheirShortName() {
    assertEquals("kind:" to "de", Search.completing("kind:de"))
    assertEquals("deploy", Search.short("Deployment"))
    assertEquals("pod", Search.short("Pod"))
    assertEquals("Deployment", Search.parse("kind:deploy ").kind)
  }

  @Test
  fun aKindAloneListsEverythingByNamespaceThenName() {
    val hits = Search.search(index, Search.parse("kind:deploy "))
    assertEquals(listOf("media/jellyfin", "media/jellyseerr", "staging/jellyfin"), hits.map { "${it.obj.namespace}/${it.obj.name}" })
  }

  @Test
  fun anAddressFindsItsPodOrMachine() {
    val objects =
      listOf(
        IndexedObject("Pod", "media", "jellyfin-1", addresses = listOf("10.244.3.17")),
        IndexedObject("Node", null, "jupiter", addresses = listOf("192.168.1.145", "fd00::5")),
        IndexedObject("Deployment", "media", "plex"),
      )
    val pod = Search.search(objects, Search.parse("10.244.3.17")).single()
    assertEquals("jellyfin-1", pod.obj.name)
    assertEquals("10.244.3.17", pod.via)
    val node = Search.search(objects, Search.parse("192.168.1")).single()
    assertEquals("jupiter", node.obj.name)
    assertEquals("192.168.1.145", node.via)
  }

  @Test
  fun anAddressFindsItsServiceWithItsPortOrWithout() {
    val objects = listOf(IndexedObject("Service", "shop", "web", addresses = listOf("10.96.0.12", "192.0.2.10", "fd00:96::a")), IndexedObject("Service", "shop", "db"))
    for ((typed, address) in listOf("10.96.0.12" to "10.96.0.12", "192.0.2.10:443" to "192.0.2.10", "[fd00:96::a]:443" to "fd00:96::a", "http://10.96.0.12:80/cart" to "10.96.0.12")) {
      val hit = Search.search(objects, Search.parse(typed)).single()
      assertEquals(typed, "web" to address, hit.obj.name to hit.via)
    }
    val otherwise = listOf("::ffff:10.96.0.12" to "10.96.0.12", "::ffff:10.96.0.12:443" to "10.96.0.12", "[::FFFF:10.96.0.12]:443" to "10.96.0.12", "fd00:96:0:0::a" to "fd00:96::a", "[fd00:96:0::a]:443" to "fd00:96::a")
    for ((typed, address) in otherwise) assertEquals(typed, address, Search.search(objects, Search.parse(typed)).single().via)
  }

  @Test
  fun readsTheTalosToken() {
    assertEquals(null, Search.parse("members").talos)
    assertEquals("", Search.parse("talos:").talos)
    val q = Search.parse("talos:links eth0")
    assertEquals("links", q.talos)
    assertEquals("eth0", q.text)
    assertFalse(q.isEmpty)
    assertEquals("talos:" to "li", Search.completing("talos:li"))
  }

  /** A Deployment with two ReplicaSets and their pods, the same names in staging, and a CronJob with a Job and its pod. */
  private val family =
    listOf(
      IndexedObject("Deployment", "media", "web", uid = "d1"),
      IndexedObject("ReplicaSet", "media", "web-6d9f", uid = "r1", owners = listOf("d1")),
      IndexedObject("ReplicaSet", "media", "web-77aa", uid = "r2", owners = listOf("d1")),
      IndexedObject("Pod", "media", "web-6d9f-aaaaa", uid = "p1", owners = listOf("r1")),
      IndexedObject("Pod", "media", "web-77aa-bbbbb", uid = "p2", owners = listOf("r2")),
      IndexedObject("Pod", "media", "other-ccccc", uid = "p3", owners = listOf("r9")),
      IndexedObject("Deployment", "staging", "web", uid = "d2"),
      IndexedObject("ReplicaSet", "staging", "web-1234", uid = "r3", owners = listOf("d2")),
      IndexedObject("Pod", "staging", "web-1234-ddddd", uid = "p4", owners = listOf("r3")),
      IndexedObject("CronJob", "media", "backup", uid = "c1"),
      IndexedObject("Job", "media", "backup-29400000", uid = "j1", owners = listOf("c1")),
      IndexedObject("Pod", "media", "backup-29400000-eeeee", uid = "p5", owners = listOf("j1")),
      IndexedObject("ConfigMap", "media", "web-config", uid = "m1"),
    )

  private fun names(q: String, users: Set<String>? = null) = Search.search(family, Search.parse(q), users).map { "${it.obj.namespace}/${it.obj.name}" }.sorted()

  @Test
  fun ofReadsAnOwnerByItsKindAndName() {
    val q = Search.parse("kind:pod of:deploy/web ns:media")
    assertEquals(KindName("Deployment", "web"), q.owner)
    assertEquals("Pod", q.kind)
    assertEquals("media", q.namespace)
    assertEquals(KindName("CronJob", "backup"), Search.parse("of:cronjob/backup").owner)
    assertEquals(KindName("ReplicaSet", "web-6d9f"), Search.parse("of:rs/web-6d9f").owner)
    assertEquals(KindName("PersistentVolumeClaim", "data"), Search.parse("uses:pvc/data").uses)
    assertEquals(KindName(null, "web"), Search.parse("of:web").owner)
  }

  @Test
  fun ofFollowsOwnershipThroughEveryLevel() {
    assertEquals(listOf("media/web-6d9f", "media/web-6d9f-aaaaa", "media/web-77aa", "media/web-77aa-bbbbb"), names("of:deploy/web ns:media"))
    assertEquals(listOf("media/web-6d9f-aaaaa", "media/web-77aa-bbbbb"), names("kind:pod of:deploy/web ns:media"))
    assertEquals(listOf("media/backup-29400000", "media/backup-29400000-eeeee"), names("of:cronjob/backup"))
  }

  @Test
  fun aReplicaSetShowsOnlyWhenTheQueryAsksForItsOwnerOrItsKind() {
    assertEquals(listOf("media/web", "media/web-6d9f-aaaaa", "media/web-77aa-bbbbb", "media/web-config", "staging/web", "staging/web-1234-ddddd"), names("web"))
    assertEquals(listOf("media/web-6d9f", "media/web-77aa", "staging/web-1234"), names("kind:rs web"))
  }

  @Test
  fun anOwnerNameInSeveralNamespacesListsTheirsUnlessNsPicksOne() {
    assertEquals(listOf("media/web-6d9f-aaaaa", "media/web-77aa-bbbbb", "staging/web-1234-ddddd"), names("kind:pod of:deploy/web"))
    assertEquals(listOf("staging/web-1234-ddddd"), names("kind:pod of:deploy/web ns:staging"))
  }

  @Test
  fun anUnknownOwnerListsNothingAndIsNamed() {
    assertEquals(emptyList<String>(), names("of:deploy/gone"))
    assertEquals("deploy/gone", Search.missing(family, Search.parse("of:deploy/gone")))
    assertEquals(null, Search.missing(family, Search.parse("of:deploy/web")))
    assertEquals("cm/gone", Search.missing(family, Search.parse("uses:cm/gone")))
    assertEquals(null, Search.missing(family, Search.parse("uses:cm/web-config")))
  }

  @Test
  fun usesKeepsThePodsThatReadTheObject() {
    assertEquals(listOf("media/backup-29400000-eeeee", "media/web-6d9f-aaaaa"), names("uses:cm/web-config", users = setOf("media/web-6d9f-aaaaa", "media/backup-29400000-eeeee")))
    assertEquals(listOf("media"), Search.usesNamespaces(family, Search.parse("uses:cm/web-config")))
    assertEquals(listOf("staging"), Search.usesNamespaces(family, Search.parse("uses:cm/web-config ns:staging")))
  }

  @Test
  fun isFailingTakesTheWorkloadsNowListsAsShortOfPods() {
    val others =
      listOf(
        IndexedObject("Deployment", "shop", "web", uid = "d1"),
        IndexedObject("Deployment", "shop", "api", uid = "d2"),
        IndexedObject("ReplicaSet", "shop", "alone", uid = "r1"),
        IndexedObject("ReplicaSet", "shop", "web-6d9f", uid = "r2", owners = listOf("d1")),
      )
    val now = java.time.Instant.parse("2026-12-07T23:00:00Z")
    val quota = WorkloadCondition("ReplicaFailure", "True", "FailedCreate", "pods \"web-6d9f-x\" is forbidden: exceeded quota: q", "2026-12-07T22:00:00Z")
    val replicas =
      listOf(
        ReplicaCount(WorkloadRef("Deployment", "shop", "web"), 3, 0, listOf(quota)),
        ReplicaCount(WorkloadRef("ReplicaSet", "shop", "alone"), 2, 1),
        // Short with nothing said: a rollout under way, not failing.
        ReplicaCount(WorkloadRef("Deployment", "shop", "api"), 2, 1),
      )
    val warnings = mapOf(WorkloadRef("ReplicaSet", "shop", "alone") to WorkloadWarning("Error creating: admission webhook \"deny\" denied the request: no", now.minusSeconds(3600), now.minusSeconds(60)))
    val index = Search.index(emptyList(), others, emptyMap(), replicas, warnings, now)
    fun failing(q: String) = Search.search(index, Search.parse(q)).map { "${it.obj.kind}/${it.obj.name} ${it.obj.problem}" }
    assertEquals(listOf("Deployment/web 0/3 exceeded quota: q", "ReplicaSet/alone 1/2 admission webhook \"deny\" denied the request: no"), failing("is:failing"))
    assertEquals(listOf("Deployment/web 0/3 exceeded quota: q"), failing("is:failing kind:deploy"))
    // Without `is:failing`, a ReplicaSet stays out of a search that does not ask for its kind.
    assertEquals(emptyList<String>(), failing("alone"))
    assertEquals(emptyList<String>(), Search.search(Search.index(emptyList(), others, emptyMap()), Search.parse("is:failing")))
  }

  @Test
  fun ofAndUsesComplete() {
    assertEquals("of:" to "dep", Search.completing("kind:pod of:dep"))
    assertEquals("uses:" to "pvc/da", Search.completing("uses:pvc/da"))
  }

  @Test
  fun usersAreThePodsWhoseRefsNameTheObject() {
    val refs = mapOf("media" to mapOf("web-1" to listOf(Ref("ConfigMap", "media", "web-config"), Ref("Secret", "media", "pull")), "db-0" to listOf(Ref("PersistentVolumeClaim", "media", "data"))))
    assertEquals(setOf("media/web-1"), Search.users(refs, KindName("ConfigMap", "web-config")))
    assertEquals(setOf("media/db-0"), Search.users(refs, KindName(null, "data")))
    assertEquals(emptySet<String>(), Search.users(refs, KindName("Secret", "web-config")))
  }

  @Test
  fun onlyAMachineAndANamespaceAreSearchedIn() {
    val on = Search.within(IndexedObject("Node", null, "node-a"))
    assertEquals("on:node-a ", on)
    assertEquals("node-a", Search.parse(on!!).node)
    val ns = Search.within(IndexedObject("Namespace", null, "shop"))
    assertEquals("ns:shop ", ns)
    assertEquals("shop", Search.parse(ns!!).namespace)
    assertNull(Search.within(IndexedObject("Pod", "shop", "web-1", node = "node-a")))
    // A kind of the same name in another API group is no machine.
    assertNull(Search.within(IndexedObject("Node", null, "node-a", group = "example.org")))
  }

  private val near =
    listOf(
      IndexedObject("Deployment", "monitoring", "grafana"),
      IndexedObject("Pod", "monitoring", "grafana-59666f7c59-7kwbz"),
      IndexedObject("Service", "media", "immich-server"),
      IndexedObject("Pod", "media", "gorgeous-rabbit-fan-nap"),
    )

  @Test
  fun aNameTypedWithAMistakeIsFoundAsAClosestOne() {
    fun hits(q: String) = Search.search(near, Search.parse(q))
    val typo = hits("grafna")
    assertEquals(listOf("grafana", "grafana-59666f7c59-7kwbz"), typo.filter { it.close }.map { it.obj.name })
    assertTrue("before the names with its letters in order", typo.first().close)
    assertEquals(listOf(0..6), typo.first().matched)
    assertEquals(listOf("immich-server"), hits("imich sevrer").map { it.obj.name })
    assertEquals("the namespace too", listOf("immich-server"), hits("meida server").map { it.obj.name })
    assertEquals("within the filters", listOf("grafana-59666f7c59-7kwbz"), hits("kind:pod ns:monitoring grafna").map { it.obj.name })
  }

  @Test
  fun everyWordIsMarkedWhereItWasFound() {
    val hit = Search.search(near, Search.parse("server media immich")).single()
    assertEquals(listOf("server", "immich"), hit.matched.map(hit.obj.name::substring))
    assertEquals(listOf("media"), hit.inNamespace.map(hit.obj.namespace!!::substring))
    val letters = Search.search(near, Search.parse("grfn")).first { !it.close }
    assertEquals("grfn", letters.matched.joinToString("") { letters.obj.name.substring(it) })
    val typo = Search.search(near, Search.parse("meida server")).single()
    assertEquals(listOf("media"), typo.inNamespace.map(typo.obj.namespace!!::substring))
  }

  @Test
  fun aNameThatHoldsTheTextLeavesTheCloseOnesOut() {
    val hits = Search.search(near + IndexedObject("ConfigMap", "x", "grafna"), Search.parse("grafna"))
    assertEquals(listOf("grafna"), hits.map { it.obj.name })
    assertFalse(hits.single().close)
  }

  /** The words of [query] by how they were read: `+` a filter, `-` left out, as they are when looked for. */
  private fun read(query: String) = Search.words(query).joinToString(" ") { (range, role) -> (if (role == ReadWord.Role.FILTER) "+" else if (role == ReadWord.Role.IGNORED) "-" else "") + query.substring(range) }

  @Test
  fun eachWordSaysHowItWasRead() {
    assertEquals("+ns:shop web +is:failing", read("ns:shop  web is:failing "))
    assertEquals("+deploy/web +app=web +of:cm/a +uses:cm/b +on:n1 +pool:p +is:talos", read("deploy/web app=web of:cm/a uses:cm/b on:n1 pool:p is:talos"))
    // A filter without its value yet, and a word that names a kind and a part of a name.
    assertEquals("ns: kind: of: app=", read("ns: kind: of: app="))
    assertEquals("node exporter", read("node exporter"))
    // One value is used, the last.
    assertEquals("-ns:a web +ns:b", read("ns:a web ns:b"))
    assertEquals("-app=a +app=b +tier=c", read("app=a app=b tier=c"))
    assertEquals("deploy/web +kind:pod", read("deploy/web kind:pod"))
    assertEquals("+ns:shop web ---context -prod", read("ns:shop web --context prod"))
  }

  @Test
  fun aPastedLineSaysWhatItLeavesOut() {
    assertEquals("-$ -kubectl -get +pods +-n +shop +-l +app=web --o -wide", read("$ kubectl get pods -n shop -l app=web -o wide"))
    assertEquals("-kubectl -exec web-1 --- -sh --c -ls", read("kubectl exec web-1 -- sh -c ls"))
    assertEquals("-kubectl -get +pods -| -grep web -| -wc --l", read("kubectl get pods | grep web | wc -l"))
    assertEquals("-kubectl -get -all +-n +shop", read("kubectl get all -n shop"))
  }

  @Test
  fun aPastedLineIsRewrittenInTheWordsOfAQuery() {
    assertEquals("kind:pod ns:shop app=web ", Search.rewritten("kubectl get pods -n shop -l app=web"))
    assertEquals("kind:pod ns:media immich-ml-7f9c ", Search.rewritten("$ kubectl -n media logs pod/immich-ml-7f9c -f"))
    assertEquals("kind:certificate ns:shop web ", Search.rewritten("kubectl describe certificate web -n shop -o yaml"))
    // What it cannot ask stays in sight.
    assertEquals("kind:pod ns:shop --context prod ", Search.rewritten("kubectl --context prod get pods -n shop"))
    assertEquals("kind:pod app=web -l env!=dev ", Search.rewritten("kubectl get po -l app=web,env!=dev"))
    for (other in listOf("", "web", "ns:shop web", "node exporter", "kubectl", "kubectl get all")) assertNull(other, Search.rewritten(other))
  }

  @Test
  fun aRewrittenLineAsksTheSame() {
    for (line in listOf(
      "kubectl -nshop get pods -lapp=web", "kubectl logs -f web-1 -c app --tail 100 -n shop", "kubectl port-forward -n shop svc/web 8080:80", "kubectl get job restart -n shop",
      "kubectl get pods -A | grep web", "kubectl logs logs -n shop", "k rollout restart deployment web --namespace=shop", "kubectl get pods --field-selector status.phase=Failed",
    )) assertEquals(line, Search.parse(line), Search.parse(Search.rewritten(line)!!))
  }
}
