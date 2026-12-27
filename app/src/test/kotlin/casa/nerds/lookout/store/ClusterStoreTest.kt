package casa.nerds.lookout.store

import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.Impersonation
import casa.nerds.lookout.kube.KubeconfigException
import java.io.File
import java.util.Base64
import kotlinx.coroutines.test.runTest
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClusterStoreTest {
  @get:Rule val folder = TemporaryFolder()

  private val prefs = FakePrefs()
  private val dir: File
    get() = File(folder.root, "kubeconfigs")

  /** A store over the same files and settings, as the app makes at each start. */
  private suspend fun store() = ClusterStore(dir, prefs, FakeBox()).also { it.load() }

  /** A kubeconfig of [contexts] (name to server), each its own cluster, all signing in with [token]. */
  private fun kubeconfig(current: String, vararg contexts: Pair<String, String>, token: String = "abc123", dangling: String? = null) =
    buildString {
      appendLine("apiVersion: v1")
      appendLine("kind: Config")
      appendLine("current-context: $current")
      appendLine("clusters:")
      contexts.forEach { (name, server) -> append("- name: $name\n  cluster:\n    server: $server\n") }
      appendLine("users:")
      append("- name: robot\n  user:\n    token: $token\n")
      appendLine("contexts:")
      contexts.forEach { (name, _) -> append("- name: $name\n  context: {cluster: $name, user: robot}\n") }
      // A context whose cluster the file does not hold.
      dangling?.let { append("- name: $it\n  context: {cluster: nowhere, user: robot}\n") }
    }

  private val lab = "lab" to "https://10.0.0.1:6443"
  private val home = "home" to "https://10.0.0.2:6443"
  private val work = "work" to "https://k8s.example.com"

  private fun files() = dir.list().orEmpty().sorted()

  @Test
  fun anImportIsSealedOnDiskAndItsCurrentContextIsPutInUse() = runTest {
    val s = store()
    assertEquals(listOf("lab", "home"), s.import(kubeconfig("home", lab, home, token = "s3cret-token")).map { it.context })
    assertEquals(listOf("lab", "home"), s.clusters.value.map { it.context })
    assertEquals("home", s.selected.value?.context)
    val file = dir.listFiles()!!.single()
    assertTrue(file.name.endsWith(".enc"))
    val onDisk = file.readBytes().decodeToString()
    assertFalse(onDisk.contains("s3cret-token"))
    assertFalse(onDisk.contains("10.0.0.2"))
    // The next start reads the same clusters and keeps the one in use.
    val again = store()
    assertEquals(s.clusters.value, again.clusters.value)
    assertEquals("home", again.selected.value?.context)
    assertEquals("https://10.0.0.2:6443", again.resolve(again.selected.value!!).server)
  }

  @Test
  fun aSecondFileDoesNotTakeOverTheClusterInUse() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    s.import(kubeconfig("work", work))
    assertEquals("lab", s.selected.value?.context)
    assertEquals(2, files().size)
    s.select(s.clusters.value.single { it.context == "work" })
    assertEquals("work", store().selected.value?.context)
  }

  @Test
  fun theSameContextsOnTheSameServersReplaceTheFileAndKeepWhatIsKeptPerCluster() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, token = "old"))
    val before = s.clusters.value.single()
    s.setReadOnly(before.key, true)
    s.setNamespaces(before.key, listOf("apps", "apps", "web"))
    s.import(kubeconfig("lab", lab, token = "new"))
    val after = s.clusters.value.single()
    assertEquals(before.key, after.key)
    assertEquals(1, files().size)
    assertEquals(setOf(before.key), s.readOnly.value)
    assertEquals(mapOf(before.key to listOf("apps", "web")), s.namespaces.value)
    // Another server under the same context name is another cluster.
    s.import(kubeconfig("lab", "lab" to "https://10.9.9.9:6443"))
    assertEquals(2, files().size)
    assertEquals(2, s.clusters.value.map { it.fileId }.distinct().size)
  }

  @Test
  fun aNamespaceRemovedByHandStaysOffWhenItsFileIsImportedAgain() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    val key = s.clusters.value.single().key
    s.setNamespaces(key, listOf("typed"))
    assertTrue(s.takeNamespaces(key, listOf("billing", "ops")))
    assertEquals(listOf("typed", "billing", "ops"), s.namespaces.value[key])
    s.setNamespaces(key, listOf("typed", "billing"))
    // As the next start reads them.
    val again = store()
    assertFalse("nothing new in the file", again.takeNamespaces(key, listOf("billing", "ops")))
    assertEquals(listOf("typed", "billing"), again.namespaces.value[key])
    assertEquals("still offered", listOf("billing", "ops"), again.namedNamespaces.value[key])
    assertTrue(again.takeNamespaces(key, listOf("billing", "ops", "search")))
    assertEquals(listOf("typed", "billing", "search"), again.namespaces.value[key])
    val _ = again.remove(again.clusters.value.single().fileId)
    assertEquals(emptyMap<String, List<String>>(), again.namedNamespaces.value)
    assertEquals(emptyMap<String, List<String>>(), store().namedNamespaces.value)
  }

  @Test
  fun aFileWithOneContextMoreGivesTheStoredOnesNewCredentialsAndAddsTheOther() = runTest {
    // The first run stores the ticked contexts only; the whole file comes back a month later.
    val s = store()
    s.import(kubeconfig("lab", lab, home, token = "old"))
    val before = s.clusters.value.map { it.key }
    before.forEach { s.setReadOnly(it, true) }
    s.setName(before.first(), "Rack")
    s.import(kubeconfig("lab", lab, home, work, token = "new"))
    assertEquals(listOf("lab", "home", "work"), s.clusters.value.map { it.context })
    assertEquals(before, s.clusters.value.map { it.key }.take(2))
    assertEquals("the read-only switch is not lost", before.toSet(), s.readOnly.value)
    assertEquals("Rack", s.nameOf(s.clusters.value.first()))
    assertEquals(1, files().size)
    s.clusters.value.forEach { assertEquals(Auth.Token("new"), s.resolve(it).auth) }
  }

  @Test
  fun aFileWithOneContextLessLeavesTheOtherAsItWas() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home, token = "old"))
    val before = s.clusters.value.associate { it.context to it.key }
    s.import(kubeconfig("lab", lab, token = "new"))
    assertEquals(before, s.clusters.value.associate { it.context to it.key })
    // Both files name their user alike: the context left out keeps its own credentials.
    assertEquals(mapOf("lab" to Auth.Token("new"), "home" to Auth.Token("old")), s.clusters.value.associate { it.context to s.resolve(it).auth })
    assertEquals(1, files().size)
    // And again, as the next start reads them.
    s.import(kubeconfig("lab", lab, token = "newer"))
    val again = store()
    assertEquals(mapOf("lab" to Auth.Token("newer"), "home" to Auth.Token("old")), again.clusters.value.associate { it.context to again.resolve(it).auth })
  }

  @Test
  fun aNewContextUnderAStoredNameOfAnotherServerGetsAFileOfItsOwn() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    s.import(kubeconfig("lab", "lab" to "https://10.9.9.9:6443", home, token = "new"))
    assertEquals(2, files().size)
    assertEquals(listOf("https://10.0.0.1:6443", "https://10.0.0.2:6443", "https://10.9.9.9:6443"), s.clusters.value.mapNotNull { it.server }.sorted())
    assertEquals(Auth.Token("new"), s.resolve(s.clusters.value.single { it.context == "home" }).auth)
  }

  @Test
  fun aClusterThatMovedStartsReadOnlyLikeTheStoredOneOfItsName() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    s.setReadOnly(s.clusters.value.single { it.context == "lab" }.key, true)
    val moved = "lab" to "https://10.9.9.9:6443"
    val plan = KubeImport.plan(s.clusters.value, mapOf(moved, "home" to "https://10.8.8.8:6443", work))
    assertEquals(mapOf("lab" to listOf("https://10.0.0.1:6443"), "home" to listOf("https://10.0.0.2:6443")), plan.namesakes.mapValues { (_, same) -> same.map { it.address } })
    s.import(kubeconfig("lab", moved, "home" to "https://10.8.8.8:6443", work))
    assertEquals(setOf("https://10.0.0.1:6443", "https://10.9.9.9:6443"), s.clusters.value.filter { it.key in s.readOnly.value }.map { it.address }.toSet())
  }

  @Test
  fun anImportReturnsTheClustersItReachedAndStartsTheNewOnesReadOnlyWhenAsked() = runTest {
    val s = store()
    assertEquals(setOf("lab", "home"), s.import(kubeconfig("lab", lab, home)).map { it.context }.toSet())
    val reached = s.import(kubeconfig("lab", lab, work, token = "new"), readOnly = true)
    assertEquals(setOf("lab", "work"), reached.map { it.context }.toSet())
    // The one that was there keeps its own switch.
    assertEquals(listOf("work"), s.clusters.value.filter { it.key in s.readOnly.value }.map { it.context })
    // Another server under a stored name is another cluster: the stored one was not reached.
    val moved = s.import(kubeconfig("lab", "lab" to "https://10.9.9.9:6443"))
    assertEquals(listOf("https://10.9.9.9:6443"), moved.map { it.address })
  }

  @Test
  fun aFileTakesOnlyTheClustersItHolds() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    val plan = KubeImport.plan(s.clusters.value, mapOf(lab, "home" to "https://10.8.8.8:6443"))
    assertEquals(listOf("lab"), s.clusters.value.filter(plan::takes).map { it.context })
  }

  @Test
  fun aServerWrittenWithItsDefaultPortIsTheSameServer() = runTest {
    val s = store()
    s.import(kubeconfig("work", work))
    s.import(kubeconfig("work", "work" to "https://k8s.example.com:443", token = "new"))
    assertEquals(Auth.Token("new"), s.resolve(s.clusters.value.single()).auth)
    assertTrue(KubeImport.sameServer(null, null))
    assertFalse(KubeImport.sameServer("https://k8s.example.com", "https://k8s.example.com:6443"))
    assertFalse(KubeImport.sameServer("not a server", null))
  }

  @Test
  fun anImportAsksForOneSignInAtMost() {
    assertEquals("a", KubeImport.toSignIn(listOf("a"), selected = "home"))
    assertEquals("b", KubeImport.toSignIn(listOf("a", "b", "c"), selected = "b"))
    assertEquals(null, KubeImport.toSignIn(listOf("a", "b", "c"), selected = "home"))
    assertEquals(null, KubeImport.toSignIn(emptyList(), selected = "home"))
  }

  @Test
  fun aContextOnTheDeviceTwiceTakesTheNewCredentialsInBothPlaces() = runTest {
    // Copies made before the contexts were matched one by one.
    File(dir, "11111111-1111-1111-1111-111111111111.enc").also { dir.mkdirs() }.writeBytes(FakeBox().seal(kubeconfig("lab", lab, home, token = "old").toByteArray()))
    File(dir, "22222222-2222-2222-2222-222222222222.enc").writeBytes(FakeBox().seal(kubeconfig("lab", lab, token = "old").toByteArray()))
    val s = store()
    s.import(kubeconfig("lab", lab, token = "new"))
    assertEquals(2, files().size)
    s.clusters.value.filter { it.context == "lab" }.also { assertEquals(2, it.size) }.forEach { assertEquals(Auth.Token("new"), s.resolve(it).auth) }
  }

  @Test
  fun aFileThatHoldsNoContextOrNoYamlIsRefusedAndNothingIsStored() = runTest {
    val s = store()
    assertTrue(runCatching { s.import("apiVersion: v1\nkind: Config\nclusters: []\n") }.exceptionOrNull() is KubeconfigException)
    assertTrue(runCatching { s.import("{{ not yaml") }.isFailure)
    assertEquals(emptyList<String>(), files())
    assertEquals(emptyList<StoredCluster>(), s.clusters.value)
    assertNull(s.selected.value)
  }

  @Test
  fun aColorIsKeptAcrossStartsAndForgottenWithItsFile() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    s.import(kubeconfig("work", work))
    val labKey = s.clusters.value.single { it.context == "lab" }.key
    val workKey = s.clusters.value.single { it.context == "work" }.key
    s.setColor(labKey, ClusterColor.GREEN)
    s.setColor(workKey, ClusterColor.RED)

    val again = store()
    assertEquals(mapOf(labKey to ClusterColor.GREEN, workKey to ClusterColor.RED), again.colors.value)
    again.setColor(labKey, null)
    assertEquals(mapOf(workKey to ClusterColor.RED), store().colors.value)

    again.remove(s.clusters.value.single { it.context == "work" }.fileId)
    assertEquals(emptyMap<String, ClusterColor>(), again.colors.value)
    assertEquals(emptyMap<String, ClusterColor>(), store().colors.value)
  }

  @Test
  fun removingTheFileInUseHandsOverAndForgetsWhatWasKeptForIt() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    s.import(kubeconfig("work", work))
    val labFile = s.selected.value!!.fileId
    val gone = s.clusters.value.filter { it.fileId == labFile }.map { it.key }
    gone.forEach { s.setReadOnly(it, true) }
    s.setNamespaces(gone.first(), listOf("apps"))
    val workKey = s.clusters.value.single { it.context == "work" }.key
    s.setReadOnly(workKey, true)

    assertEquals(gone, s.remove(labFile))
    assertEquals(listOf("work"), s.clusters.value.map { it.context })
    assertEquals("work", s.selected.value?.context)
    assertEquals(setOf(workKey), s.readOnly.value)
    assertEquals(emptyMap<String, List<String>>(), s.namespaces.value)
    assertEquals(1, files().size)
    // As the next start reads them.
    val again = store()
    assertEquals(setOf(workKey), again.readOnly.value)
    assertEquals(emptyMap<String, List<String>>(), again.namespaces.value)
    assertEquals("work", again.selected.value?.context)
  }

  @Test
  fun removingAFileNotInUseLeavesTheSelection() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    s.import(kubeconfig("work", work))
    s.remove(s.clusters.value.single { it.context == "work" }.fileId)
    assertEquals("lab", s.selected.value?.context)
  }

  @Test
  fun removingTheLastFileLeavesNoneInUse() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    s.remove(s.selected.value!!.fileId)
    assertNull(s.selected.value)
    assertEquals(emptyList<StoredCluster>(), s.clusters.value)
    assertNull(store().selected.value)
  }

  @Test
  fun theDemoIsAddedOnceAndAnImportTakesOverFromIt() = runTest {
    val s = store()
    s.addDemo()
    s.addDemo()
    assertEquals(listOf(ClusterStore.DEMO_CONTEXT), s.clusters.value.map { it.context })
    assertTrue(s.selected.value!!.demo)
    s.import(kubeconfig("lab", lab))
    assertEquals("lab", s.selected.value?.context)
    assertTrue(store().clusters.value.any { it.demo })
    s.remove(ClusterStore.DEMO_FILE)
    assertFalse(s.clusters.value.any { it.demo })
    assertFalse(store().clusters.value.any { it.demo })
    assertEquals("lab", s.selected.value?.context)
  }

  @Test
  fun aContextThatCannotOpenIsListedWithItsProblemAndNotPutInUse() = runTest {
    val s = store()
    s.import(kubeconfig("broken", lab, dangling = "broken"))
    val broken = s.clusters.value.single { it.context == "broken" }
    assertNotNull(broken.problem)
    assertNull(broken.server)
    assertEquals("lab", s.selected.value?.context)
    // A file of no usable context puts nothing in use.
    s.remove(broken.fileId)
    s.import("apiVersion: v1\nkind: Config\ncurrent-context: broken\nclusters: []\nusers: []\ncontexts:\n- name: broken\n  context: {cluster: nowhere, user: robot}\n")
    assertEquals(listOf("broken"), s.clusters.value.map { it.context })
    assertNull(s.selected.value)
  }

  @Test
  fun aFileThatCannotBeOpenedIsLeftOutAndTheOthersLoad() = runTest {
    store().import(kubeconfig("lab", lab))
    // Sealed by another key (the Keystore lost its own), and sealed but no kubeconfig.
    File(dir, "11111111-1111-1111-1111-111111111111.enc").writeBytes("junk".toByteArray())
    File(dir, "22222222-2222-2222-2222-222222222222.enc").writeBytes(FakeBox().seal("{{ not yaml".toByteArray()))
    // Left behind by a write cut short: not a stored file.
    File(dir, "33333333-3333-3333-3333-333333333333.tmp").writeBytes(FakeBox().seal(kubeconfig("work", work).toByteArray()))
    val s = store()
    assertEquals(listOf("lab"), s.clusters.value.map { it.context })
    assertEquals("lab", s.selected.value?.context)
    assertEquals(
      listOf("11111111-1111-1111-1111-111111111111" to UnreadableFile.Why.SEALED, "22222222-2222-2222-2222-222222222222" to UnreadableFile.Why.NOT_KUBECONFIG),
      s.unreadable.value.map { it.fileId to it.why }.sortedBy { it.first },
    )
  }

  @Test
  fun anUnreadableFileIsRemovedWithWhatWasKeptForItsContexts() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    val lost = "11111111-1111-1111-1111-111111111111"
    // Sealed by a key the Keystore no longer holds, after a context of it was set read-only and given namespaces.
    File(dir, "$lost.enc").writeBytes("junk".toByteArray())
    s.setReadOnly("$lost/old", true)
    s.setNamespaces("$lost/old", listOf("apps"))
    val labKey = s.clusters.value.single().key
    s.setReadOnly(labKey, true)
    val again = store()
    assertEquals(listOf(lost), again.unreadable.value.map { it.fileId })
    assertEquals(listOf("$lost/old"), again.remove(lost))
    assertFalse(File(dir, "$lost.enc").exists())
    assertEquals(emptyList<UnreadableFile>(), again.unreadable.value)
    assertEquals(setOf(labKey), again.readOnly.value)
    assertEquals(emptyMap<String, List<String>>(), again.namespaces.value)
    // The cluster in use stays, and the next start finds nothing to list.
    assertEquals("lab", again.selected.value?.context)
    assertEquals(emptyList<UnreadableFile>(), store().unreadable.value)
  }

  @Test
  fun withNoFileNothingIsInUseAndAForgottenSelectionIsDropped() = runTest {
    assertEquals(emptyList<StoredCluster>(), store().clusters.value)
    prefs.edit().putString("selected", "gone/lab").apply()
    val s = store()
    assertNull(s.selected.value)
    // Nothing in use: the next import is put in use.
    s.import(kubeconfig("lab", lab))
    assertEquals("lab", s.selected.value?.context)
    assertNotEquals("gone/lab", s.selected.value?.key)
  }

  @Test
  fun theReadOnlySwitchIsKeptPerClusterAcrossStarts() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    val (a, b) = s.clusters.value.map { it.key }
    s.setReadOnly(a, true)
    s.setReadOnly(b, true)
    s.setReadOnly(b, false)
    assertEquals(setOf(a), s.readOnly.value)
    assertEquals(setOf(a), store().readOnly.value)
    s.setNamespaces(a, emptyList())
    assertEquals(emptyMap<String, List<String>>(), store().namespaces.value)
  }

  @Test
  fun aNameIsKeptPerClusterAcrossStartsAndLeavesTheKubeconfigAlone() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    val (a, b) = s.clusters.value
    val sealed = dir.listFiles()!!.single().readBytes()
    s.setName(a.key, "  Homelab  ")
    assertEquals(mapOf(a.key to "Homelab"), s.names.value)
    assertEquals("Homelab", s.nameOf(a))
    assertEquals(b.context, s.nameOf(b))
    // The context keeps its name in the file and in the store.
    assertEquals(listOf("lab", "home"), s.clusters.value.map { it.context })
    assertTrue(sealed.contentEquals(dir.listFiles()!!.single().readBytes()))
    assertEquals(mapOf(a.key to "Homelab"), store().names.value)
  }

  @Test
  fun aBlankNameOrTheContextNameGoesBackToTheContextName() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    val c = s.clusters.value.single()
    s.setName(c.key, "Homelab")
    s.setName(c.key, " ")
    assertEquals(emptyMap<String, String>(), s.names.value)
    s.setName(c.key, "Homelab")
    s.setName(c.key, "lab")
    assertEquals(emptyMap<String, String>(), s.names.value)
    s.setName(c.key, "Homelab")
    s.setName(c.key, null)
    assertEquals("lab", s.nameOf(c))
    assertEquals(emptyMap<String, String>(), store().names.value)
  }

  @Test
  fun removingAFileForgetsTheNamesOfItsContextsOnly() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    s.import(kubeconfig("work", work))
    val labFile = s.clusters.value.first { it.context == "lab" }.fileId
    val work = s.clusters.value.single { it.context == "work" }
    s.clusters.value.filter { it.fileId == labFile }.forEach { s.setName(it.key, "old ${it.context}") }
    s.setName(work.key, "Office")
    s.remove(labFile)
    assertEquals(mapOf(work.key to "Office"), s.names.value)
    assertEquals(mapOf(work.key to "Office"), store().names.value)
  }

  @Test
  fun anAddressGivenStandsInForTheKubeconfigsUntilItGoes() = runTest {
    val s = store()
    val key = s.import(kubeconfig("lab", "lab" to "https://127.0.0.1:6443", home)).first { it.context == "lab" }.key
    fun ClusterStore.lab() = clusters.value.single { it.context == "lab" }
    assertTrue(s.lab().here)
    s.setServer(key, "192.168.1.20:6443")
    assertEquals("https://192.168.1.20:6443", s.lab().server)
    assertEquals("https://127.0.0.1:6443", s.lab().address)
    assertTrue(s.lab().moved)
    assertFalse(s.lab().here)
    assertEquals("https://192.168.1.20:6443", s.selected.value?.server)

    val again = store()
    val context = again.resolve(again.lab())
    assertEquals("https://192.168.1.20:6443", context.server)
    assertEquals("127.0.0.1", context.writtenHost)
    assertEquals("https://10.0.0.2:6443", again.clusters.value.single { it.context == "home" }.server)
    // The same file again is the same cluster, and leaves the address alone.
    assertEquals(key, again.import(kubeconfig("lab", "lab" to "https://127.0.0.1:6443", token = "other")).single().key)
    assertEquals("https://192.168.1.20:6443", again.lab().server)

    again.setServer(key, "https://127.0.0.1:6443/")
    assertFalse(again.lab().moved)
    assertNull(again.resolve(again.lab()).writtenHost)
    again.setServer(key, "https://192.168.1.20:6443")
    val _ = again.remove(again.lab().fileId)
    assertTrue(prefs.all.keys.none { it.startsWith("server|") })
  }

  @Test
  fun atTheAddressOfTheDeviceItselfTheCaTellsTwoClustersApart() = runTest {
    fun k3s(ca: HeldCertificate, token: String, server: String = "https://127.0.0.1:6443") =
      """
      clusters: [{name: default, cluster: {server: "$server", certificate-authority-data: ${Base64.getEncoder().encodeToString(ca.certificatePem().toByteArray())}}}]
      users: [{name: default, user: {token: $token}}]
      contexts: [{name: default, context: {cluster: default, user: default}}]
      """
        .trimIndent()
    val (one, two) = List(2) { HeldCertificate.Builder().certificateAuthority(0).build() }
    val s = store()
    val first = s.import(k3s(one, "one")).single().key
    s.setServer(first, "https://192.168.1.20:6443")
    val second = s.import(k3s(two, "two")).single().key
    assertNotEquals(first, second)
    assertEquals(Auth.Token("one"), s.resolve(s.clusters.value.single { it.key == first }).auth)
    assertEquals("https://127.0.0.1:6443", s.clusters.value.single { it.key == second }.server)
    // The file of each again brings its own credentials.
    assertEquals(first, s.import(k3s(one, "one again")).single().key)
    assertEquals(Auth.Token("one again"), s.resolve(s.clusters.value.single { it.key == first }).auth)
    // At an address of its own, a cluster made anew is the same one.
    val lab = s.import(k3s(one, "lab", "https://10.0.0.1:6443")).single().key
    assertEquals(lab, s.import(k3s(two, "lab", "https://10.0.0.1:6443")).single().key)
  }

  @Test
  fun actAsIsKeptPerClusterAndComesBackAtTheNextStart() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab, home))
    val (labCluster, homeCluster) = s.clusters.value
    assertEquals(Impersonation.NONE, s.actAsOf(labCluster))
    val alice = Impersonation("alice", listOf("devs", "oncall"), "42", mapOf("scopes" to listOf("view")))
    s.setActAs(labCluster.key, alice.copy(user = " alice ", groups = listOf("devs", "", "oncall")))
    assertEquals(alice, s.actAsOf(labCluster))
    assertEquals(Impersonation.NONE, s.actAsOf(homeCluster))
    val again = store()
    assertEquals(alice, again.actAsOf(again.clusters.value.first()))
    // Emptied, the kubeconfig's (none) is back and nothing is kept.
    again.setActAs(labCluster.key, Impersonation(" "))
    assertEquals(emptyMap<String, Impersonation>(), store().actAs.value)
  }

  @Test
  fun theKubeconfigAsFieldsAreTheDefaultTheSettingStandsInFor() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab).replace("    token: abc123\n", "    token: abc123\n    as: ci-bot\n    as-groups: [deployers]\n"))
    val c = s.clusters.value.single()
    val fromFile = Impersonation("ci-bot", listOf("deployers"))
    assertEquals(fromFile, c.kubeconfigActAs)
    assertEquals(fromFile, s.actAsOf(c))
    // Cleared by the person: the credentials act as themselves, whatever the file says.
    s.setActAs(c.key, Impersonation.NONE)
    assertEquals(Impersonation.NONE, store().let { it.actAsOf(it.clusters.value.single()) })
    // Set back to what the file says: nothing of the person's is kept.
    s.setActAs(c.key, fromFile)
    assertEquals(emptyMap<String, Impersonation>(), s.actAs.value)
    s.setActAs(c.key, Impersonation("other"))
    s.remove(c.fileId)
    assertEquals(emptyMap<String, Impersonation>(), store().actAs.value)
  }

  @Test
  fun aFileImportedAgainWithAnotherAsIsWhoTheClusterActsAs() = runTest {
    val s = store()
    s.import(kubeconfig("lab", lab))
    val before = s.clusters.value.single()
    s.import(kubeconfig("lab", lab).replace("    token: abc123\n", "    token: abc123\n    as: viewer\n"))
    assertEquals(before.key, s.clusters.value.single().key)
    assertEquals(Impersonation("viewer"), s.actAsOf(before))
  }
}
