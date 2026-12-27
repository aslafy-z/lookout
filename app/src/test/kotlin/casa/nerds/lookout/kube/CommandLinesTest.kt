package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The credentials in what a container is given to run: the same ones hidden on its page, in its YAML, by the editor and in a request. */
class CommandLinesTest {
  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun words(vararg said: String) = JsonArray(said.map { JsonPrimitive(it) }).toString()

  private fun container(fields: String) = """{"name":"web","image":"web:1",$fields}"""

  private fun pod(fields: String): JsonObject = obj("""{"apiVersion":"v1","kind":"Pod","metadata":{"name":"web","namespace":"shop","resourceVersion":"41"},"spec":{"containers":[${container(fields)}]}}""")

  private fun ok(read: YamlRead): JsonObject = (read as YamlRead.Ok).obj

  private fun refused(text: String, base: JsonObject) = assertEquals(text, YamlProblem.Hidden, (YamlEdit.read(text, base) as? YamlRead.Bad)?.problem)

  /** The YAML the editor opens on, once checked that it gives [live] back. */
  private fun yaml(live: JsonObject): String {
    val base = YamlEdit.clean(live)
    return YamlEdit.write(base).also { assertEquals(it, base, ok(YamlEdit.read(it, base))) }
  }

  private fun command(fields: String): String = ContainerStart.rows(obj(container(fields))).single().second.en()

  /** [line] as the YAML has it in a command, and as the page has it. */
  private fun shown(line: String): Pair<String, String> {
    val live = pod(""""command":${words("sh", "-c", line)}""")
    val hidden = ChartValues.hidden(live)
    assertEquals(live, ChartValues.meant(hidden, live, live))
    val written = (InlineCredentials.at(hidden, listOf("spec", "containers", "0", "command", "2")) as JsonPrimitive).content
    return written.replace(Regex(", value \\d+>"), ">") to command(""""command":${words("sh", "-c", line)}""").removePrefix("sh -c ")
  }

  @Test
  fun aLineHidesTheSameOnThePageAndInTheYaml() {
    val lines =
      listOf(
        "web --password made-up-1 --level info" to "web --password <hidden> --level info",
        "web --password='made up 1' --level=info" to "web --password='<hidden>' --level=info",
        "export DB_PASSWORD=made-up-1; web -v" to "export DB_PASSWORD=<hidden>; web -v",
        "API_TOKEN=made-up-1 DB_PASSWORD=made-up-2 web -v" to "API_TOKEN=<hidden> DB_PASSWORD=<hidden> web -v",
        "mysqladmin ping --password made-up-1|grep alive" to "mysqladmin ping --password <hidden>|grep alive",
        "bash -c 'web --password made-up-1' && echo 'done'" to "bash -c 'web --password <hidden>' && echo 'done'",
        "sh -c \"web --password 'made up 1' --level info\"" to "sh -c \"web --password '<hidden>' --level info\"",
        "curl -H 'Authorization: Bearer made-up-1' https://api.example.com" to "curl -H 'Authorization: Bearer <hidden>' https://api.example.com",
        "curl -H 'Authorization: made-up-1' https://api.example.com" to "curl -H 'Authorization: <hidden>' https://api.example.com",
        "curl -H \"X-Api-Key: made-up-1\" https://api.example.com?token=made-up-2&page=2" to "curl -H \"X-Api-Key: <hidden>\" https://api.example.com?token=<hidden>&page=2",
        "curl -d '{\"password\":\"made up 1\",\"level\":1}'" to "curl -d '{\"password\":\"<hidden>\",\"level\":1}'",
        "curl -d \"{\\\"password\\\": \\\"made up 1\\\", \\\"level\\\":1}\"" to "curl -d \"{\\\"password\\\": \\\"<hidden>\\\", \\\"level\\\":1}\"",
        "web --set a.password=made-up-1,b.level=info" to "web --set a.password=<hidden>,b.level=info",
        "java -Dpassword=made-up-1 -Xmx1g" to "java -Dpassword=<hidden> -Xmx1g",
        "web \"--password\" \"made up 1\" --level info" to "web \"--password\" \"<hidden>\" --level info",
        "psql -c \"ALTER USER web PASSWORD 'made up 1'\" -v" to "psql -c \"ALTER USER web PASSWORD '<hidden>'\" -v",
        "psql -c 'ALTER USER web PASSWORD '\\''made-up-1'\\'';' -v" to "psql -c 'ALTER USER web PASSWORD '\\''<hidden>'\\'';' -v",
        "mysql -e \"CREATE USER web IDENTIFIED BY 'made-up-1'; FLUSH PRIVILEGES\"" to "mysql -e \"CREATE USER web IDENTIFIED BY '<hidden>'; FLUSH PRIVILEGES\"",
        "mysql -e 'ALTER USER web IDENTIFIED BY \"made up 1\"' -v" to "mysql -e 'ALTER USER web IDENTIFIED BY \"<hidden>\"' -v",
        "mysql -e \"ALTER USER web IDENTIFIED BY \\\"made up 1\\\"\" -v" to "mysql -e \"ALTER USER web IDENTIFIED BY \\\"<hidden>\\\"\" -v",
        "mysql -e 'SET PASSWORD FOR web = PASSWORD(\"made-up-1\")' -v" to "mysql -e 'SET PASSWORD FOR web = PASSWORD(\"<hidden>\")' -v",
        "mysql -e \"ALTER USER web IDENTIFIED WITH caching_sha2_password BY 'made-up-1'\"" to "mysql -e \"ALTER USER web IDENTIFIED WITH caching_sha2_password BY '<hidden>'\"",
      )
    assertEquals(lines.joinToString("\n") { (_, hidden) -> "$hidden\n$hidden" }, lines.joinToString("\n") { (line, _) -> shown(line).toList().joinToString("\n") })
  }

  @Test
  fun aLineThatOnlyNamesWhereOneIsStaysAsItIs() {
    val lines =
      listOf(
        "mysql --password \"\$MYSQL_ROOT_PASSWORD\" -h db",
        "mysql --password=\$MYSQL_PASSWORD -h db",
        "PASSWORD=$(cat /run/password) web -v",
        "curl -d '{\"password\":\"'\$PASSWORD'\"}' https://api.example.com",
        "docker login --password-stdin registry.example.com",
        "web --token --verbose",
        "web --token-file /run/token --secret-name web",
        "run --image=registry.example.com/acme/token-api:v1",
        "kubelet --authorization-mode=RBAC",
        "grep -q 'password=' /etc/app.conf || echo 'missing'",
        "web --sort-key name --label-key=app --tls-key /pki/tls.key",
        "psql -c \"ALTER USER web PASSWORD '\$PGPASSWORD'\"",
        "psql -c \"ALTER USER web PASSWORD NULL\"",
        "mysql -e 'ALTER USER web IDENTIFIED BY \"'\$PASSWORD'\"'",
        "echo PASSWORD \"is set\"",
        "kubectl delete secret 'web-login'",
      )
    assertEquals(lines.joinToString("\n") { "$it\n$it" }, lines.joinToString("\n") { shown(it).toList().joinToString("\n") })
  }

  @Test
  fun aLineThatGoesOnAfterABackslashIsOne() {
    val live = pod(""""command":${words("sh", "-c", "web --password \\\n  made-up-1 \\\n  --token \\\n  --level info")}""")
    val written = (InlineCredentials.at(ChartValues.hidden(live), listOf("spec", "containers", "0", "command", "2")) as JsonPrimitive).content
    assertEquals("web --password \\\n  <hidden> \\\n  --token \\\n  --level info", written)
    assertFalse("made-up" in command(""""command":${words("sh", "-c", "web --password \\\n  made-up-1")}"""))
  }

  @Test
  fun aWordAfterAnotherValueDoesNotStandForIt() {
    assertEquals("web --password=\"<hidden>\" -v", ChartValues.hiddenInLine("web --password=\"made-up-1 --token <hidden>\" -v"))
  }

  @Test
  fun twoCredentialsOfALineComeBackEachInItsPlace() {
    // The word of the second, `<hidden, value 2>`, has the comma a value within braces ends at.
    assertEquals("run; -H \"X-Api-Key: <hidden>\" -d \"{\\\"password\\\": \\\"<hidden>\\\", \\\"level\\\": \\\"info\\\"}\"", shown("run; -H \"X-Api-Key: made-up-1\" -d \"{\\\"password\\\": \\\"made-up-2\\\", \\\"level\\\": \\\"info\\\"}\"").first)
  }

  @Test
  fun aFlagAndItsValueAreTwoItems() {
    val live = pod(""""command":${words("web", "--api-token")},"args":${words("made-up-1", "--password", "made-up-2", "--level", "info", "--token", "$(API_TOKEN)", "--secret", "--fast")}""")
    assertEquals(listOf("spec.containers[0].args[0]", "spec.containers[0].args[2]"), InlineCredentials.paths(live).map { InlineCredentials.text(it) })
    assertEquals("web --api-token <hidden> --password <hidden> --level info --token $(API_TOKEN) --secret --fast", ContainerStart.rows((live.getValue("spec").jsonObject.getValue("containers") as JsonArray).single()).single().second.en())
    val base = YamlEdit.clean(live)
    val text = yaml(live)
    assertTrue(text, "<hidden, item 1.1>" in text && "<hidden, item 1.3>" in text && "info" in text && "made-up" !in text)
    val swapped = text.replace("item 1.1", "item 1.9").replace("item 1.3", "item 1.1").replace("item 1.9", "item 1.3")
    assertEquals("each goes with its word", listOf("made-up-2", "--password", "made-up-1"), args(ok(YamlEdit.read(swapped, base))).take(3))
    assertEquals("under another such flag", "made-up-2", args(ok(YamlEdit.read(text.replace("--password", "--db-password"), base)))[2])
    refused(text.replace("--password", "--user"), base)
    refused(text.replace("info", "<hidden, item 1.3>"), base)
  }

  private fun args(obj: JsonObject): List<String> = (InlineCredentials.at(obj, listOf("spec", "containers", "0", "args")) as JsonArray).map { (it as JsonPrimitive).content }

  @Test
  fun probesHooksAndVariablesAreReadSo() {
    fun exec(vararg said: String) = """{"exec":{"command":${words(*said)}}}"""
    val live =
      pod(
        """"env":[{"name":"JAVA_OPTS","value":"-Dpassword=made-up-1 -Xmx1g"},{"name":"DB_PASSWORD","value":"made-up-2"}],
           "livenessProbe":${exec("mysqladmin", "ping", "--password", "made-up-3")},"readinessProbe":${exec("sh", "-c", "redis-cli --token=made-up-4 ping")},
           "lifecycle":{"preStop":${exec("web", "drain", "--token", "made-up-5")}}"""
      )
    val text = yaml(live)
    assertTrue(text, "-Dpassword=<hidden, value 1> -Xmx1g" in text && "--token=<hidden, value 2> ping" in text && "<hidden, item 1.4>" in text && "made-up" !in text)
    assertFalse("made-up" in YamlView.render(live))
    assertTrue("behind Show", "made-up-3" in YamlView.render(live, redact = false))
  }

  @Test
  fun aMapOfNamesToValuesHidesTheOnesNamedSo() {
    fun kind(group: String, kind: String, spec: String) = obj("""{"apiVersion":"$group","kind":"$kind","metadata":{"name":"web","namespace":"shop","resourceVersion":"41"},"spec":$spec}""")
    val flux = kind("kustomize.toolkit.fluxcd.io/v1", "Kustomization", """{"path":"./web","postBuild":{"substitute":{"db_password":"made-up-1","region":"eu","secret_name":"web"}}}""")
    assertEquals(listOf("spec.postBuild.substitute.db_password"), InlineCredentials.paths(flux).map { InlineCredentials.text(it) })
    val text = yaml(flux)
    assertTrue(text, "region: eu" in text && "secret_name: web" in text && "made-up" !in text)
    val metrics = kind("operator.victoriametrics.com/v1beta1", "VMAgent", """{"extraArgs":{"remoteWrite.basicAuth.password":"made-up-1","loggerLevel":"INFO"}}""")
    assertTrue(yaml(metrics), "loggerLevel: INFO" in yaml(metrics) && "made-up" !in yaml(metrics))
  }

  private fun deployment(vararg args: String): JsonObject =
    obj(
      """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop","resourceVersion":"41"},
         "spec":{"template":{"spec":{"containers":[${container(""""args":${words(*args)}""")}]}}}}"""
    )

  @Test
  fun aRequestShowsNone() {
    val live = deployment("--password", "made-up-1", "--token=made-up-2", "--level=info")
    val changed = listOf(arrayOf("--level=debug", "--password", "made-up-3", "--token=made-up-4"), arrayOf("--password", "made-up-3", "--token=made-up-2", "--level=info", "--api-key", "made-up-5"), arrayOf("--token=made-up-2"))
    for (args in changed) {
      val patch = ObjectEdits.change(live, YamlEdit.clean(deployment(*args)))
      assertFalse(patch.shown, "made-up" in patch.shown)
      assertFalse("made-up" in YamlEdit.diff(live, deployment(*args)).joinToString("\n") { it.text })
    }
    val template = live.getValue("spec").jsonObject.getValue("template")
    val sent = Sent("PATCH", "/a", """[{"op":"replace","path":"/spec/template","value":$template}]""").body.orEmpty()
    assertTrue(sent, "--level=info" in sent && JsonPatch.MASK in sent && "made-up" !in sent)
    assertFalse("made-up" in YamlCreate.shown(live))
  }

  @Test
  fun aCopyAsksForThem() {
    val live = deployment("--password", "made-up-1", "--token=made-up-2")
    val copy = YamlEdit.write(YamlCreate.duplicate(live))
    assertFalse(copy, "made-up" in copy)
    assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (YamlCreate.read(copy, null, "shop") as CreateRead.Bad).problem)
    val gone = YamlCreate.duplicate(live, again = true)
    assertEquals(gone, (YamlCreate.read(YamlEdit.write(gone), null, "shop", gone) as CreateRead.Ok).objects.single().obj)
  }

  @Test
  fun aYamlBeingTypedShowsOne() {
    val shown =
      listOf(
        "args:\n- --password\n- abc",
        "args: [\"--password\", \"abc\"]",
        "args:\n- --token=abc",
        "command: [web, --password=abc]",
        "command:\n- sh\n- -c\n- |\n  export DB_PASSWORD=abc\n  web",
        "command:\n- sh\n- -c\n- |\n  web --password \\\n    abc",
        "command:\n- psql\n- -c\n- ALTER USER web PASSWORD 'abc'",
        "env:\n- name: OPTS\n  value: -Dpassword=abc",
        "substitute:\n  db_password: abc",
      )
    for (text in shown) assertTrue(text, InlineCredentials.mayShow("apiVersion: v1\nkind: Pod\n$text"))
    val plain =
      listOf(
        "args:\n- --password\n- <hidden, item 1.2>",
        "args: [\"--password=<hidden>\"]",
        "args:\n- --password\n- $(DB_PASSWORD)",
        "args:\n- --level\n- info",
        "env:\n- name: OPTS\n  value: -Xmx1g",
        "substitute:\n  region: eu",
      )
    for (text in plain) assertFalse(text, InlineCredentials.mayShow("apiVersion: v1\nkind: Pod\n$text"))
  }

  /** Whatever a script is made of: each credential is hidden, nothing else is, and it comes back as it was. */
  @Test
  fun anyScriptHidesItsCredentialsOnly() {
    val random = Random(11)
    val parts =
      listOf(
        "--password=@",
        "--password @",
        "--password '@ b'",
        "-e API_TOKEN=@",
        "export DB_PASSWORD=\"@\"",
        "-H \"Authorization: Bearer @9\"",
        "-H \"X-Api-Key: @\"",
        "--header 'Authorization: @'",
        "-d '{\"password\": \"@\", \"level\": \"#\"}'",
        "-d \"{\\\"password\\\": \\\"@\\\", \\\"level\\\": \\\"#\\\"}\"",
        "sh -c 'web --token @ && echo #'",
        "\"--secret=@\"",
        "https://api.example.com/?token=@&level=#",
        "--level=#",
        "--level #",
        "web #",
        "--password-stdin #",
        "acme/api-token:#",
        "TOKEN_FILE=#",
        "--token-file \"# --password @\"",
      )
    val hide = Regex("hide\\d+x")
    val show = Regex("show\\d+x")
    var count = 0
    repeat(1500) {
      var line = "run"
      repeat(random.nextInt(1, 6)) {
        line += listOf(" ", " ", " && ", "; ", " | ", "\n", " \\\n  ").random(random) + parts.random(random).replace("@", "hide${count}x").replace("#", "show${count}x")
        count++
      }
      val (written, page) = shown(line)
      assertFalse("$line\n---\n$written", hide.containsMatchIn(written) || hide.containsMatchIn(page))
      assertEquals("$line\n---\n$written", show.findAll(line).map { it.value }.toList(), show.findAll(written).map { it.value }.toList())
    }
  }

  @Test(timeout = 20_000)
  fun aLongLineIsReadAtOnce() {
    val long = listOf("echo ${"aGVsbG8".repeat(30_000)} | base64 -d", "token".repeat(20_000), "password${" ".repeat(50_000)}x", "curl -d '{\"password\":\"${"a\\\"b".repeat(20_000)}\"}'", "web --password${" ".repeat(50_000)}-v", "PASSWORD '${"a''".repeat(20_000)}")
    for (line in long) assertTrue(ChartValues.hiddenInLine(line).isNotEmpty())
  }
}
