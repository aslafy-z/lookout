package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a container's row says of its command and its environment. */
class ContainerStartTest {
  private fun rows(container: String): List<String> = ContainerStart.rows(Json.parseToJsonElement("{$container}")).map { (label, value) -> "${label.en()}: ${value.en()}" }

  private fun environment(vararg variables: String): List<String> = rows(""""env":[${variables.joinToString(",")}]""").single().removePrefix("Environment: ").lines()

  private fun set(name: String, value: String) = """{"name":"$name","value":"$value"}"""

  @Test
  fun theCommandIsTheOneOfTheSpec() {
    assertEquals("the image decides", emptyList<String>(), rows(""""name":"web""""))
    assertEquals(listOf("Command: web serve --port 8080"), rows(""""command":["web"],"args":["serve","--port","8080"]"""))
    assertEquals(listOf("Command: --verbose, given to the image's own command"), rows(""""args":["--verbose"]"""))
  }

  @Test
  fun aCommandHidesItsCredentials() {
    fun command(vararg words: String) = rows(""""command":[${words.joinToString(",") { "\"$it\"" }}]""").single().removePrefix("Command: ")
    assertEquals("web --password=<hidden> --user=me", command("web", "--password=s3cret", "--user=me"))
    assertEquals("web --token <hidden> --verbose", command("web", "--token", "s3cret", "--verbose"))
    assertEquals("a flag that takes no word", "web --token --verbose", command("web", "--token", "--verbose"))
    assertEquals("sh -c export DB_PASSWORD=<hidden>; web", command("sh", "-c", "export DB_PASSWORD=s3cret; web"))
    assertEquals("web --db postgres://<hidden>@db/web", command("web", "--db", "postgres://web:s3cret@db/web"))
    assertEquals("git clone https://<hidden>@git.example/web", command("git", "clone", "https://abcdefghij0123456789@git.example/web"))
    assertEquals("web --db postgres://<hidden>@db/web", command("web", "--db", "postgres://web:s3@cret@db/web"))
    assertEquals("git clone ssh://git@git.example:22/web", command("git", "clone", "ssh://git@git.example:22/web"))
    assertEquals("web --key-file=/tls/key --private-key-path /tls", command("web", "--key-file=/tls/key", "--private-key-path", "/tls"))
  }

  @Test
  fun aVariableSaysItsValueOrWhereItComesFrom() {
    assertEquals(
      listOf("LOG_LEVEL=info", "EMPTY=", "DB_HOST: cm/web · host", "DB_PASSWORD: secret/db · password", "POD_IP: status.podIP", "CPUS: limits.cpu"),
      environment(
        set("LOG_LEVEL", "info"),
        """{"name":"EMPTY"}""",
        """{"name":"DB_HOST","valueFrom":{"configMapKeyRef":{"name":"web","key":"host"}}}""",
        """{"name":"DB_PASSWORD","valueFrom":{"secretKeyRef":{"name":"db","key":"password"}}}""",
        """{"name":"POD_IP","valueFrom":{"fieldRef":{"fieldPath":"status.podIP"}}}""",
        """{"name":"CPUS","valueFrom":{"resourceFieldRef":{"resource":"limits.cpu"}}}""",
      ),
    )
  }

  @Test
  fun aCredentialTypedInTheSpecIsNotShown() {
    assertEquals(
      listOf("DB_PASSWORD=<hidden>", "API_KEY=<hidden>", "RABBITMQ_ERLANG_COOKIE=<hidden>", "TOKEN_FILE=/run/token", "MAX_TOKENS=4096", "DB=postgres://<hidden>@db/web", "OPTS=-Dpassword=<hidden> -Xmx1g"),
      environment(set("DB_PASSWORD", "s3cret"), set("API_KEY", "abc"), set("RABBITMQ_ERLANG_COOKIE", "abc"), set("TOKEN_FILE", "/run/token"), set("MAX_TOKENS", "4096"), set("DB", "postgres://web:s3cret@db/web"), set("OPTS", "-Dpassword=s3cret -Xmx1g")),
    )
  }

  @Test
  fun aNameThatOnlySoundsLikeACredentialShowsItsValue() {
    val names = listOf("TOKEN_TTL", "PASSWORD_MIN_LENGTH", "token.expiration", "db.password.ref", "auth.existingSecret", "auth.existingSecretPasswordKey", "secretName", "passwordSecretRef", "tokenExpirationSeconds")
    assertEquals(names.map { "$it=15" }, environment(*names.map { set(it, "15") }.toTypedArray()))
    assertEquals(listOf("automountServiceAccountToken=false", "DB_PASSWORD=<hidden>"), environment(set("automountServiceAccountToken", "false"), set("DB_PASSWORD", "15")))
  }

  @Test
  fun aCredentialInAHeaderIsNotShown() {
    fun value(text: String) = environment(set("X", text)).single().removePrefix("X=")
    assertEquals("Authorization=Basic <hidden>,tenant=shop", value("Authorization=Basic dXNlcjpw,tenant=shop"))
    assertEquals("authorization=Bearer%20<hidden>", value("authorization=Bearer%20abc123"))
    assertEquals("curl -H 'Authorization: <hidden>' https://web", value("curl -H 'Authorization: s3cret' https://web"))
    assertEquals("Bearer <hidden>", value("Bearer eyJhbGciOi"))
    assertEquals("Authorization: <hidden>, tenant: shop", value("Authorization: ApiKey abc123, tenant: shop"))
    assertEquals("--header=Authorization: <hidden> https://web", value("--header=Authorization: abc123 https://web"))
    assertEquals("Authorization=<hidden> LEVEL=info", value("Authorization=abc123 LEVEL=info"))
    assertEquals("--header=Authorization: Bearer <hidden> --verbose", value("--header=Authorization: Bearer abc123 --verbose"))
    assertEquals("Authorization: Bearer $(REF)", value("Authorization: Bearer $(REF)"))
    assertEquals("basic authentication", value("basic authentication"))
    assertEquals("--authorization-mode=RBAC", value("--authorization-mode=RBAC"))
  }

  @Test
  fun theObjectsReadWholeComeFirstAndTheLastOfTwoValuesHolds() {
    val whole = """"envFrom":[{"configMapRef":{"name":"web"}},{"prefix":"DB_","secretRef":{"name":"db"}}]"""
    assertEquals(listOf("Environment: all of cm/web\nall of secret/db, each as DB_…\nA=2"), rows("""$whole,"env":[${set("A", "1")},${set("A", "2")}]"""))
  }

  @Test
  fun aLongListAndALongValueAreCut() {
    val lines = environment(*(1..32).map { set("V$it", "x") }.toTypedArray())
    assertEquals(listOf("V30=x", "2 more"), lines.takeLast(2))
    assertEquals("LONG=" + "x".repeat(120) + "…", environment(set("LONG", "x".repeat(200))).single())
  }
}
