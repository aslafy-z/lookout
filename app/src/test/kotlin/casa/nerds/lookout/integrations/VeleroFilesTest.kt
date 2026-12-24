package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.text.en
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Velero's files, read as the velero command line reads them: the DownloadRequest, what its
 * status says, the link's ways in, and each file, on what Velero 1.19.0 wrote on a throwaway kind
 * cluster (`src/test/resources/velero/files/`: a log, a resource list, results, volume infos).
 */
class VeleroFilesTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun bytes(name: String) = javaClass.getResource("/velero/files/$name")!!.readBytes()

  private fun file(name: String) = VeleroFiles.gunzip(bytes(name)).first

  @Test
  fun theRequestIsTheOneTheCommandLineMakes() = runTest {
    // builder.ForDownloadRequest(namespace, "<owner>-<uuid>").Target(kind, owner), as `velero backup logs` creates it.
    assertEquals("media-ok-1b4e28ba-2fa1-11d2-883f-0016d3cca427", VeleroFiles.requestName("media-ok", "1b4e28ba-2fa1-11d2-883f-0016d3cca427"))
    server.enqueue(MockResponse(body = "{}"))
    val writes = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())
    writes.apply(VeleroWrites.Download("velero", "media-ok", "Backup", listOf(VeleroFiles.BACKUP_LOG), "media-ok-1b4e"), dryRun = true) { _, _ -> "v1" }
    val r = server.takeRequest()
    assertEquals("POST", r.method)
    assertEquals("/apis/velero.io/v1/namespaces/velero/downloadrequests?fieldManager=lookout&dryRun=All", r.target)
    assertEquals(
      json("""{"apiVersion":"velero.io/v1","kind":"DownloadRequest","metadata":{"name":"media-ok-1b4e","namespace":"velero"},"spec":{"target":{"kind":"BackupLog","name":"media-ok"}}}"""),
      json(r.body!!.utf8()),
    )
  }

  @Test
  fun theStatusGivesTheLink() {
    val processed = json(String(bytes("downloadrequest-processed.json")))
    val link = VeleroFiles.answer(processed) as VeleroFiles.Answer.Link
    assertTrue(link.url, link.url.startsWith("http://minio.velero.svc:9000/velero/backups/media-ok/media-ok-logs.gz?X-Amz-Algorithm="))
    assertEquals(VeleroFiles.Answer.Waiting, VeleroFiles.answer(json("""{"status":{}}""")))
    assertEquals(VeleroFiles.Answer.Waiting, VeleroFiles.answer(json("""{}""")))
    assertEquals(VeleroFiles.Answer.Refused("no such backup"), VeleroFiles.answer(json("""{"status":{"phase":"Failed","message":"no such backup"}}""")))
  }

  @Test
  fun aValidRequestOfSomeoneElseIsUsedAsItIs() {
    val processed = json(String(bytes("downloadrequest-processed.json")))
    val before = Instant.parse("2026-12-08T12:05:00Z")
    assertEquals(VeleroFiles.answer(processed).let { (it as VeleroFiles.Answer.Link).url }, VeleroFiles.reusable(listOf(processed), "BackupLog", "media-ok", before))
    // Another file, another owner, or a link about to expire: none.
    assertNull(VeleroFiles.reusable(listOf(processed), "BackupResults", "media-ok", before))
    assertNull(VeleroFiles.reusable(listOf(processed), "BackupLog", "home-partial", before))
    assertNull(VeleroFiles.reusable(listOf(processed), "BackupLog", "media-ok", Instant.parse("2026-12-08T12:12:30Z")))
  }

  @Test
  fun aServiceHostGoesThroughTheProxyWithItsSignedQuery() {
    val url = "http://minio.velero.svc:9000/velero/backups/media-ok/media-ok-logs.gz?X-Amz-Credential=minio%2F20261208%2Fminio%2Fs3%2Faws4_request&X-Amz-Signature=d865"
    assertEquals("/api/v1/namespaces/velero/services/http:minio:9000/proxy/velero/backups/media-ok/media-ok-logs.gz?X-Amz-Credential=minio%2F20261208%2Fminio%2Fs3%2Faws4_request&X-Amz-Signature=d865", VeleroFiles.proxyPath(url))
    assertEquals("/api/v1/namespaces/storage/services/https:minio:443/proxy/b/k?s=1", VeleroFiles.proxyPath("https://minio.storage.svc.cluster.local/b/k?s=1"))
    assertEquals(Triple("velero", "minio", 9000), VeleroFiles.service(url))
    assertNull(VeleroFiles.proxyPath("https://s3.eu-west-3.amazonaws.com/b/k?s=1"))
    assertNull(VeleroFiles.service("http://10.0.0.5:9000/b/k"))
    assertEquals("minio.velero.svc:9000", VeleroFiles.host(url))
  }

  @Test
  fun aLinkDoesNotLeaveTheProxy() {
    for (path in listOf("/../../x", "/b/%2e%2e/%2E%2e/x", "/b/..%2f..%2fx", "/b/./x", "/..")) assertNull(path, VeleroFiles.proxyPath("http://minio.velero.svc:9000$path?s=1"))
    assertEquals("/api/v1/namespaces/velero/services/http:minio:9000/proxy/b/a..b/.hidden", VeleroFiles.proxyPath("http://minio.velero.svc:9000/b/a..b/.hidden"))
  }

  @Test
  fun overAPortForwardTheLinkKeepsTheHostItWasSignedFor() {
    val request = String(VeleroFiles.httpGet("http://minio.velero.svc:9000/velero/backups/b/b-logs.gz?X-Amz-Signature=ab%2Fcd"), Charsets.ISO_8859_1)
    assertEquals("GET /velero/backups/b/b-logs.gz?X-Amz-Signature=ab%2Fcd HTTP/1.1\r\nHost: minio.velero.svc:9000\r\nAccept-Encoding: identity\r\nConnection: close\r\nUser-Agent: lookout\r\n\r\n", request)
    val service = json("""{"spec":{"ports":[{"name":"s3","port":9000,"targetPort":"api"}]}}""")
    val slices =
      listOf(
        json(
          """{"ports":[{"name":"s3","port":9333}],"endpoints":[{"conditions":{"ready":false},"targetRef":{"kind":"Pod","name":"minio-old"}},
          {"conditions":{"ready":true},"targetRef":{"kind":"Pod","name":"minio-0"}}]}"""
        )
      )
    assertEquals("minio-0" to 9333, VeleroFiles.backend(service, slices, 9000))
    assertNull(VeleroFiles.backend(service, slices, 80))
  }

  @Test
  fun anAnswerIsReadByLengthChunksOrClose() {
    fun answer(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    assertEquals(200 to "hello", VeleroFiles.httpAnswer(answer("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello")).let { it.first to String(it.second) })
    assertEquals(200 to "hello world", VeleroFiles.httpAnswer(answer("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n6;x=y\r\n world\r\n0\r\n\r\n")).let { it.first to String(it.second) })
    assertEquals(403 to "<Error/>", VeleroFiles.httpAnswer(answer("HTTP/1.1 403 Forbidden\r\nContent-Type: application/xml\r\n\r\n<Error/>")).let { it.first to String(it.second) })
  }

  @Test
  fun filesComeGzippedAndALongOneKeepsItsEnd() {
    val log = file("BackupLog-home-partial.gz")
    assertTrue(log.startsWith("time=\""))
    assertTrue(log.contains("level=error"))
    val out = ByteArrayOutputStream()
    GZIPOutputStream(out).use { gz -> repeat(2000) { gz.write("line $it\n".toByteArray()) } }
    val (text, cut) = VeleroFiles.gunzip(out.toByteArray(), limit = 1000)
    assertTrue(cut)
    assertTrue(text.endsWith("line 1999\n"))
    assertTrue(text.length <= 1000)
    assertEquals("plain" to false, VeleroFiles.gunzip("plain".toByteArray()))
  }

  @Test
  fun whatABackupHolds() {
    val contents = VeleroFiles.resourceList(file("BackupResourceList-media-ok.gz"))
    val deployment = contents.first { it.kind == "Deployment" }
    assertEquals("apps/v1", deployment.apiVersion)
    assertEquals(listOf("media" to listOf("jellyfin")), deployment.namespaces)
    val namespace = contents.first { it.kind == "Namespace" }
    assertEquals(listOf("" to listOf("media")), namespace.namespaces)
    // The kinds with most objects first.
    assertEquals(contents.map { it.count }.sortedDescending(), contents.map { it.count })
    assertEquals(listOf("Deployment"), VeleroFiles.filter(contents, "deploy").map { it.kind })
    assertEquals(listOf("jellyfin"), VeleroFiles.filter(contents, "jellyfin").first { it.kind == "Deployment" }.namespaces.single().second)
  }

  @Test
  fun theContentsOfOneNamespaceAreCutFromTheOthers() {
    val contents = VeleroFiles.resourceList("""{"v1/ConfigMap":["shop/a","media/b","media/c"],"apps/v1/Deployment":["shop/web"],"v1/Namespace":["media","shop"]}""")
    assertEquals(listOf("media", "shop"), VeleroFiles.namespaces(contents))
    val media = VeleroFiles.within(contents, "media")
    assertEquals("neither the kinds it has none of nor the objects of the cluster", listOf("ConfigMap" to listOf("media" to listOf("b", "c"))), media.map { it.kind to it.namespaces })
    assertEquals(listOf("ConfigMap", "Deployment"), VeleroFiles.within(contents, "shop").map { it.kind })
  }

  @Test
  fun aKindIsNamedAsAFilterOfVeleroTakesIt() {
    val kinds = VeleroFiles.resourceList("""{"v1/ConfigMap":["shop/a"],"example.com/v1/Policy":["shop/p"]}""").associateBy { it.kind }
    val catalog = ApiCatalog(listOf(ApiKind(ResourceType("Policy", "example.com", "v1", "policies", true), "policy", emptyList())))
    assertEquals("policies.example.com", VeleroFiles.resource(kinds.getValue("Policy"), catalog))
    assertEquals("policy.example.com", VeleroFiles.resource(kinds.getValue("Policy"), null))
    assertEquals("configmap", VeleroFiles.resource(kinds.getValue("ConfigMap"), catalog))
  }

  @Test
  fun errorsAndWarningsByPart() {
    val backup = VeleroFiles.results(file("BackupResults-home-partial.gz"))
    assertEquals(listOf("Velero" to listOf(" message: /Error executing hook error: /command terminated with exit code 1")), backup.errors.map { it.scope.en() to it.messages })
    assertEquals(emptyList<VeleroFiles.Part>(), backup.warnings)
    val restore = VeleroFiles.results(file("RestoreResults-media-copy.gz"))
    assertEquals(listOf("media-copy"), restore.warnings.map { it.scope.en() })
    assertTrue(restore.warnings.single().messages.single().startsWith("could not restore, ConfigMap:kube-root-ca.crt already exists"))
  }

  @Test
  fun theVolumesOfABackup() {
    assertEquals(
      listOf(VeleroFiles.Volume("media/jellyfin-56d979dd49-nlmq4 · cache", "PodVolumeBackup", "succeeded", moved = false, skipped = null, snapshot = "233d62da6b7df63ddb9048b393f9870c")),
      VeleroFiles.volumes(file("BackupVolumeInfos-media-ok.gz")),
    )
  }

  @Test
  fun onlyTheLastFilesReadStayInMemory() {
    val files = List(6) { VeleroFile("velero", "b$it", "Backup", VeleroFiles.BACKUP_LOG) }
    var held = files.foldIndexed(emptyMap<VeleroFile, VeleroFetched>()) { i, all, f -> VeleroFiles.kept(all, f, VeleroFetched("log $i", false, at = i.toLong())) }
    assertEquals(files.takeLast(VeleroFiles.KEPT).toSet(), held.keys)
    // One read again is the newest.
    held = VeleroFiles.kept(held, files[2], VeleroFetched("again", false, at = 9))
    assertEquals("again", held.getValue(files[2]).text)
    assertEquals(VeleroFiles.KEPT, held.size)
  }

  @Test
  fun aReadOnlyClusterGetsTheCommand() {
    assertEquals("velero backup logs media-ok", VeleroFiles.command(VeleroFile("velero", "media-ok", "Backup", VeleroFiles.BACKUP_LOG)))
    assertEquals("velero restore logs r -n backups", VeleroFiles.command(VeleroFile("backups", "r", "Restore", VeleroFiles.RESTORE_LOG)))
    assertEquals("velero backup describe b --details", VeleroFiles.command(VeleroFile("velero", "b", "Backup", VeleroFiles.BACKUP_RESOURCE_LIST)))
    assertEquals("velero restore describe r", VeleroFiles.command(VeleroFile("velero", "r", "Restore", VeleroFiles.RESTORE_RESULTS)))
  }

  @Test
  fun aBackupOffersItsFilesOnceItRan() {
    fun targets(phase: String, errors: Int = 0) =
      VeleroWrites.actions("Backup", json("""{"metadata":{"name":"b","namespace":"velero","uid":"u"},"status":{"phase":"$phase","errors":$errors}}"""), "/p").filterIsInstance<VeleroWrites.Download>().map { it.targets }
    assertEquals(listOf(listOf("BackupLog"), listOf("BackupResourceList", "BackupVolumeInfos")), targets("Completed"))
    assertEquals(listOf(listOf("BackupLog"), listOf("BackupResults"), listOf("BackupResourceList", "BackupVolumeInfos")), targets("PartiallyFailed", 2))
    assertEquals(listOf(listOf("BackupLog")), targets("Failed"))
    assertEquals(emptyList<List<String>>(), targets("FailedValidation"))
    assertEquals(emptyList<List<String>>(), targets("InProgress"))
  }

  @Test
  fun aFileOnScreenStaysWhenThoseHeldAreDropped() {
    val log = VeleroFile("velero", "nightly", "Backup", VeleroFiles.BACKUP_LOG)
    val other = log.copy(owner = "weekly")
    val first = VeleroFetched("one", false, 1)
    val held = VeleroFiles.onScreen(emptyMap(), mapOf(log to first, other to first), setOf(log))
    assertEquals(mapOf(log to first), held)
    assertEquals(held, VeleroFiles.onScreen(held, emptyMap(), setOf(log)))
    assertEquals(mapOf(log to first.copy(text = "two")), VeleroFiles.onScreen(held, mapOf(log to first.copy(text = "two")), setOf(log)))
  }
}
