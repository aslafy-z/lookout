package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.PullLogins.Companion.matches
import casa.nerds.lookout.kube.PullLogins.Held
import casa.nerds.lookout.text.en
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PullLoginsTest {
  private val server = MockWebServer()
  private val image = "ghcr.io/acme/api:v3"

  @After fun stop() = server.close()

  private fun config(vararg logins: Pair<String, String>) = logins.joinToString(",", """{"auths":{""", "}}") { (registry, login) -> """"$registry":$login""" }

  private fun secret(config: String, key: String = ".dockerconfigjson", type: String = "kubernetes.io/dockerconfigjson") =
    """{"kind":"Secret","type":"$type","data":{"$key":"${Base64.getEncoder().encodeToString(config.encodeToByteArray())}"}}"""

  private fun registries(secret: String) = PullLogins.registries(Json.parseToJsonElement(secret) as JsonObject)

  private fun lack(vararg held: Pair<String, Held?>, image: String = this.image) =
    PullLogins(image, held.map { it.first }, held.mapNotNull { (name, what) -> what?.let { name to it } }.toMap()).lack()?.en()

  @Test
  fun aLoginFitsTheImagesTheKubeletGivesItTo() {
    for (key in listOf("ghcr.io", "https://ghcr.io", "https://ghcr.io/v2/", "ghcr.io/acme", "*.io")) assertTrue(key, matches(key, image))
    for (key in listOf("docker.io", "ghcr.io:5000", "ghcr.io/other", "*.ghcr.io", "")) assertFalse(key, matches(key, image))
    assertTrue(matches("*.azurecr.io", "acme.azurecr.io/api:v3"))
    assertTrue(matches("registry.example.com:5000", "registry.example.com:5000/api"))
    assertFalse(matches("registry.example.com", "registry.example.com:5000/api"))
  }

  @Test
  fun anImageThatNamesNoRegistryIsOfDockerHub() {
    for (image in listOf("nginx:1.25", "acme/api", "docker.io/acme/api:v3")) {
      assertEquals(image, "docker.io", PullLogins.registry(image))
      for (key in listOf("https://index.docker.io/v1/", "docker.io")) assertTrue("$key $image", matches(key, image))
      assertFalse(image, matches("ghcr.io", image))
    }
    assertTrue(matches("docker.io/acme", "acme/api"))
    assertFalse(matches("docker.io/acme", "nginx"))
    assertEquals("localhost:5000", PullLogins.registry("localhost:5000/api"))
  }

  @Test
  fun aSecretHasTheRegistriesItHoldsALoginFor() {
    assertEquals(listOf("ghcr.io", "quay.io"), registries(secret(config("ghcr.io" to """{"auth":"dTpw"}""", "quay.io" to """{"username":"u","password":"p"}"""))))
    assertEquals("its logins are kept by the desktop of who made it", emptyList<String>(), registries(secret("""{"auths":{"https://index.docker.io/v1/":{}},"credsStore":"desktop"}""")))
    assertEquals("the format before", listOf("ghcr.io"), registries(secret("""{"ghcr.io":{"auth":"dTpw"}}""", ".dockercfg", "kubernetes.io/dockercfg")))
    assertEquals(emptyList<String>(), registries(secret("not JSON")))
    assertEquals(emptyList<String>(), registries("""{"kind":"Secret","type":"kubernetes.io/dockerconfigjson","data":{"token":"dTpw"}}"""))
  }

  // The kubelet goes by the type of the Secret, then takes the one key of that type.
  @Test
  fun aSecretOfAnotherTypeIsNeverSent() {
    val login = config("ghcr.io" to """{"auth":"dTpw"}""")
    assertEquals(emptyList<String>(), registries(secret(login, type = "Opaque")))
    assertEquals(emptyList<String>(), registries(secret(login, type = "kubernetes.io/dockercfg")))
    answers("ghcr" to secret(login, type = "Opaque"))
    val logins = PullLogins(image, listOf("ghcr"), read("ghcr"))
    assertEquals(emptyList<String>(), logins.given)
    assertEquals("pull secret ghcr is of type Opaque, which the kubelet does not read", logins.lack()?.en())
  }

  // The kubelet of a cloud's machine logs in there by itself, as the role of the machine.
  @Test
  fun theMachineMayHaveTheLoginOfItsCloud() {
    for (registry in listOf("123456789012.dkr.ecr.eu-west-1.amazonaws.com", "europe-docker.pkg.dev", "gcr.io", "eu.gcr.io", "acme.azurecr.io")) {
      assertEquals(registry, "the pod names no pull secret, and its machine has no login with the right to it", lack(image = "$registry/acme/api:v3"))
    }
    for (registry in listOf("public.ecr.aws", "quay.io", "gcr.io.example.com")) assertEquals(registry, "the pod names no pull secret", lack(image = "$registry/acme/api:v3"))
  }

  @Test
  fun whatIsMissingIsSaid() {
    assertEquals("the pod names no pull secret", lack())
    assertEquals("pull secret ghcr does not exist", lack("ghcr" to Held.Missing))
    assertEquals("pull secret hub has no login for ghcr.io, only for docker.io", lack("hub" to Held.Registries(listOf("https://index.docker.io/v1/"))))
    assertEquals("pull secret hub has no login for ghcr.io, only for docker.io, quay.io/acme", lack("hub" to Held.Registries(listOf("docker.io", "index.docker.io", "quay.io/acme"))))
    assertEquals("none of the pull secrets hub, quay has a login for ghcr.io", lack("hub" to Held.Registries(listOf("docker.io")), "quay" to Held.Registries(emptyList())))
    assertEquals("pull secret ghcr holds no login", lack("ghcr" to Held.Registries(emptyList())))
    assertNull("it has one", lack("gone" to Held.Missing, "ghcr" to Held.Registries(listOf("ghcr.io"))))
    assertNull("the one not read may have it", lack("gone" to Held.Missing, "ghcr" to null))
  }

  @Test
  fun theReasonOfThePullNamesTheLogin() {
    fun said(end: String, held: Held?) = ImagePull.said("failed to pull and unpack image \"$image\": $end", image, held?.let { PullLogins(image, listOf("regcred"), mapOf("regcred" to it)) } ?: PullLogins(image, emptyList()))!!.en()
    val refused = "failed to authorize: 403 Forbidden"
    val login = Held.Registries(listOf("ghcr.io"))
    assertEquals("The registry of ghcr.io/acme/api:v3 refuses the pull: the pod names no pull secret", said(refused, null))
    assertEquals("The registry of ghcr.io/acme/api:v3 refuses the login of pull secret regcred: wrong, expired or without the right", said(refused, login))
    val either = "pull access denied, repository does not exist or may require authorization"
    assertEquals("ghcr.io/acme/api:v3 does not exist, or its registry wants credentials: pull secret regcred does not exist", said(either, Held.Missing))
    assertEquals("ghcr.io/acme/api:v3 does not exist, or the login of pull secret regcred has no right to it", said(either, login))
    val limited = "429 Too Many Requests"
    assertEquals("The registry of ghcr.io/acme/api:v3 limits how often it is pulled, and the limit is reached: the pod names no pull secret", said(limited, null))
    assertEquals("a login given is not the reason", "The registry of ghcr.io/acme/api:v3 limits how often it is pulled, and the limit is reached", said(limited, login))
    assertEquals("no login finds an image that is not there", "ghcr.io/acme/api:v3 is not in its registry", said("not found", null))
  }

  @Test
  fun onlyAPullThatWantsALoginAsksForThem() {
    fun asked(message: String) =
      PullLogins.asked(
        KubePod(
          PodMeta(name = "api-1", namespace = "shop"),
          PodSpec(containers = listOf(ContainerSpec("app", image = image)), imagePullSecrets = listOf(NamedRef("regcred"), NamedRef("regcred"), NamedRef(""))),
          PodStatus(phase = "Pending", containerStatuses = listOf(ContainerStatus("app", state = ContainerState(waiting = StateWaiting("ImagePullBackOff", message))))),
        )
      )
    assertEquals(PullLogins(image, listOf("regcred")), asked("unexpected status: 401 Unauthorized"))
    assertNull(asked("$image: not found"))
    assertNull(asked("Back-off pulling image"))
  }

  @Test
  fun aSecretThatMayNotBeReadIsLeftOut() {
    answers("ghcr" to secret(config("ghcr.io" to """{"auth":"dTpw"}""")), "hidden" to null)
    assertEquals(mapOf("ghcr" to Held.Registries(listOf("ghcr.io")), "gone" to Held.Missing), read("ghcr", "hidden", "gone"))
  }

  /** Has the cluster hold [secrets] in the namespace "shop"; one that is null may not be read. */
  private fun answers(vararg secrets: Pair<String, String?>) {
    val held = secrets.associate { (name, body) -> "/api/v1/namespaces/shop/secrets/$name" to body }
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          when (val path = request.target) {
            in held -> held[path]?.let { MockResponse(body = it) } ?: MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
            else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""")
          }
      }
    server.start()
  }

  private fun read(vararg secrets: String) = runBlocking { PullLogins.read(KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()), "shop", secrets.toList()) }
}
