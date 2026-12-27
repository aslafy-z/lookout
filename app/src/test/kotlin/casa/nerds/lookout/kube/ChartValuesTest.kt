package casa.nerds.lookout.kube

import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The credentials among the values of a chart typed in an object: a word each in its YAML, put back by the editor. */
class ChartValuesTest {
  private val at = listOf("spec", "source", "helm", "values")

  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun app(values: String, field: String = "values"): JsonObject =
    obj(
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"name":"web","namespace":"apps","resourceVersion":"41"},
         "spec":{"source":{"repoURL":"https://charts.example.com","chart":"web","helm":{"$field":${JsonPrimitive(values)}}}}}"""
    )

  private fun release(values: String): JsonObject =
    obj("""{"apiVersion":"helm.toolkit.fluxcd.io/v2","kind":"HelmRelease","metadata":{"name":"web","namespace":"apps","resourceVersion":"41"},"spec":{"interval":"5m","values":$values}}""")

  private fun text(obj: JsonObject): String = (InlineCredentials.at(obj, at) as JsonPrimitive).content

  private fun ok(read: YamlRead): JsonObject = (read as YamlRead.Ok).obj

  private fun refused(text: String, base: JsonObject, written: JsonObject = base) = assertEquals(text, YamlProblem.Hidden, (YamlEdit.read(text, base, written) as? YamlRead.Bad)?.problem)

  /** Hides what [values] holds, and checks that it comes back as it was. */
  private fun hidden(values: String): String {
    val live = app(values)
    val shown = ChartValues.hidden(live)
    assertEquals(live, ChartValues.meant(shown, live, live))
    return text(shown)
  }

  @Test
  fun aWordStandsForEachInAnyStyle() {
    val values =
      """
      auth:
        # password: made-up-1
        password: made-up-2 # of the shop
        apiKey: &key made-up-3
        other: *key
        token: {{ .Values.token }}
        existingSecret: web-login
        passwordKey: admin
        secretToken: ""
      {{- if .Values.on }}
        secretKey: made-up-4
      {{- end }}
      env:
      - name: DB_PASSWORD
        value: made-up-2
      - value: made-up-5
        name: API_TOKEN
      - {name: OTHER_TOKEN, value: made-up-6}
      - name: LOG_LEVEL
        value: info
        password: 'it''s made up'
      config: '{"password":"made-up-7","level":"info"}'
      app.yaml: |
        db:
          password: made-up-8
          host: db
        all: ["a", {token: made-up-9,
          level: info}, "b"]
      app.json: |-
        {
          "password": "made-up-10",
          "port": 5432, "token": 123
        }
      tls:
        tls.key: |
          made
            up

          11
        tls.crt: public
      last:
        password:
          made-up-12
        secret: >-
          made
          up 13
      """
        .trimIndent()
    val shown =
      """
      auth:
        # password: <hidden, value 1>
        password: <hidden, value 2> # of the shop
        apiKey: &key <hidden, value 3>
        other: *key
        token: {{ .Values.token }}
        existingSecret: web-login
        passwordKey: admin
        secretToken: ""
      {{- if .Values.on }}
        secretKey: <hidden, value 4>
      {{- end }}
      env:
      - name: DB_PASSWORD
        value: <hidden, value 2>
      - value: <hidden, value 5>
        name: API_TOKEN
      - {name: OTHER_TOKEN, value: "<hidden, value 6>"}
      - name: LOG_LEVEL
        value: info
        password: '<hidden, value 7>'
      config: '{"password":"<hidden, value 8>","level":"info"}'
      app.yaml: |
        db:
          password: <hidden, value 9>
          host: db
        all: ["a", {token: "<hidden, value 10>",
          level: info}, "b"]
      app.json: |-
        {
          "password": "<hidden, value 11>",
          "port": 5432, "token": "<hidden, value 12>"
        }
      tls:
        tls.key: |
          <hidden, value 13>
        tls.crt: public
      last:
        password:
          <hidden, value 14>
        secret: >-
          <hidden, value 15>
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
    assertEquals("password: <hidden>\nhost: db\n", hidden("password: made-up\nhost: db\n"))
    assertEquals("a quoted star is no alias", "password: \"<hidden>\"", hidden("password: \"*made-up\""))
  }

  @Test
  fun whatHoldsItSaysItToo() {
    val values =
      """
      passwords: [made-up-1, "made-up-2"]
      apiTokens:
      - made-up-3
        # - made-up-4
      - {name: ci, value: made-up-5}
      global: {imagePullSecrets: [registry], apiKeys: [made-up-6]}
      tokens: {ci: made-up-10, existingSecret: web-tokens}
      dbPasswords:
        admin: made-up-11
        secretName: web-db
        reader: {role: read}
      apiKeys:
      - name: ci
        role: read
      DB_PASSWORD: {value: made-up-7}
      API_TOKEN:
        value: made-up-8
        description: of the shop
      secrets:
        web:
          stringData:
            user: made-up-9
            port: {{ .Values.port }}
            app.yaml: |
              level: info
          enabled: true
      """
        .trimIndent()
    val shown =
      """
      passwords: ["<hidden, value 1>", "<hidden, value 2>"]
      apiTokens:
      - <hidden, value 3>
        # - <hidden, value 4>
      - {name: ci, value: "<hidden, value 5>"}
      global: {imagePullSecrets: [registry], apiKeys: ["<hidden, value 6>"]}
      tokens: {ci: "<hidden, value 7>", existingSecret: web-tokens}
      dbPasswords:
        admin: <hidden, value 8>
        secretName: web-db
        reader: {role: read}
      apiKeys:
      - name: ci
        role: read
      DB_PASSWORD: {value: "<hidden, value 9>"}
      API_TOKEN:
        value: <hidden, value 10>
        description: of the shop
      secrets:
        web:
          stringData:
            user: <hidden, value 11>
            port: {{ .Values.port }}
            app.yaml: |
              <hidden, value 12>
          enabled: true
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
  }

  @Test
  fun aPrivateKeyIsOneUnderAnyName() {
    val values =
      """
      tls:
        privateKey: "-----BEGIN PRIVATE KEY-----
      made-up
      -----END PRIVATE KEY-----"
        host: web
      ingress:
        secrets:
        - name: web
          key: |
            -----BEGIN RSA PRIVATE KEY-----
            made-up
          certificate: |
            -----BEGIN CERTIFICATE-----
      app.yaml: |
        tls:
          key: |
            -----BEGIN PRIVATE KEY-----
            made up
          host: web
      run.sh: |
        cat > key <<END
        -----BEGIN PRIVATE KEY-----
        made-up
      """
        .trimIndent()
    val shown =
      """
      tls:
        privateKey: "<hidden, value 1>"
        host: web
      ingress:
        secrets:
        - name: web
          key: |
            <hidden, value 2>
          certificate: |
            -----BEGIN CERTIFICATE-----
      app.yaml: |
        tls:
          key: |
            <hidden, value 3>
          host: web
      run.sh: |
        <hidden, value 4>
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
  }

  @Test
  fun aLineThatSetsOneIsReadInAnyFile() {
    val values =
      """
      app.properties: |
        user = admin
        db.password=made-up-1
        token => "made-up-2" ; of the shop
      run.sh: |
        export API_TOKEN="made-up-3"
        PASSWORD=$(cat /run/password)
        SECRET=${'$'}SECRET
        [ "${'$'}TOKEN" = "x" ] || exit
      args:
      - DB_PASSWORD=made-up-4
      - "API_TOKEN=made-up-5"
      - LOG_LEVEL=info
      more: [DB_PASSWORD=made-up-6, "API_TOKEN=made-up-7", LOG_LEVEL=info]
      """
        .trimIndent()
    val shown =
      """
      app.properties: |
        user = admin
        db.password=<hidden, value 1>
        token => "<hidden, value 2>" ; of the shop
      run.sh: |
        export API_TOKEN="<hidden, value 3>"
        PASSWORD=$(cat /run/password)
        SECRET=${'$'}SECRET
        [ "${'$'}TOKEN" = "x" ] || exit
      args:
      - DB_PASSWORD=<hidden, value 4>
      - "API_TOKEN=<hidden, value 5>"
      - LOG_LEVEL=info
      more: ["<hidden, value 6>", "API_TOKEN=<hidden, value 7>", LOG_LEVEL=info]
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
  }

  @Test
  fun eachOneSetOnALineIsHiddenAlone() {
    val values =
      """
      javaOpts: "-Xmx1g -Dspring.datasource.password=made-up-1 -Dlevel=info"
      database: Host=db;Username=web;Password=made-up-2;Timeout=5
      url: "https://api.example.com/v1?user=web&token=made-up-3&page=2"
      args:
      - --user=web --password=made-up-4 --level=info
      - "--from-literal=password=made-up-5"
      flow: [--user=web --password=made-up-6, --level=info]
      run.sh: |
        export LEVEL=info DB_PASSWORD="made up 7"
        run -e API_TOKEN=made-up-8 -e LEVEL=info web
        sh -c "run --password=made-up-9 && echo done"
        PASSWORD=$(cat /run/password) API_TOKEN=${'$'}TOKEN run
      app.properties: |
        db.password=made up 10, with a comma
        db.user=web
      """
        .trimIndent()
    val shown =
      """
      javaOpts: "-Xmx1g -Dspring.datasource.password=<hidden, value 1> -Dlevel=info"
      database: Host=db;Username=web;Password=<hidden, value 2>;Timeout=5
      url: "https://api.example.com/v1?user=web&token=<hidden, value 3>&page=2"
      args:
      - --user=web --password=<hidden, value 4> --level=info
      - "--from-literal=password=<hidden, value 5>"
      flow: ["<hidden, value 6>", --level=info]
      run.sh: |
        export LEVEL=info DB_PASSWORD="<hidden, value 7>"
        run -e API_TOKEN=<hidden, value 8> -e LEVEL=info web
        sh -c "run --password=<hidden, value 9> && echo done"
        PASSWORD=$(cat /run/password) API_TOKEN=${'$'}TOKEN run
      app.properties: |
        db.password=<hidden, value 10>
        db.user=web
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
  }

  @Test
  fun aValueSetOnALineEndsWhereTheNextIsSet() {
    val cases =
      listOf(
        "password=a;b" to "password=<hidden>",
        "password=my pass phrase" to "password=<hidden>",
        // Nothing tells `b=c` from a setting of its own.
        "Password=a;b=c;Host=db" to "Password=<hidden>;b=c;Host=db",
        "--password=ab\"c d\" --level=info" to "--password=<hidden> --level=info",
        "--password=ab\"c level=d\" --level=info" to "--password=<hidden> --level=info",
        "--password=it's --level=info" to "--password=<hidden> --level=info",
        "A_TOKEN=x B_TOKEN=x" to "A_TOKEN=<hidden> B_TOKEN=<hidden>",
      )
    for ((line, shown) in cases) assertEquals("args: $shown", hidden("args: $line"))
  }

  @Test
  fun aLineIsEditedAroundTheOnesItSets() {
    val line = "args: --user=web --password=made-up-1 --token=made-up-2"
    val base = YamlEdit.clean(app(line))
    val typed = YamlEdit.write(base)
    assertTrue(typed, "--user=web --password=<hidden, value 1> --token=<hidden, value 2>" in typed)
    assertEquals(line.replace("web", "admin"), text(ok(YamlEdit.read(typed.replace("--user=web", "--user=admin"), base))))
    assertEquals("args: --token=made-up-2 --password=made-up-1", text(ok(YamlEdit.read(typed.replace(Regex("--user=web (--password=.*>) (--token=.*>)"), "$2 $1"), base))))
    refused(typed.replace("--password=<hidden, value 1>", "--user=<hidden, value 1>"), base)
    refused(typed.replace("--password=<hidden, value 1>", "--password=<hidden, value 2>"), base)
  }

  @Test
  fun eachDocumentOfATextIsReadByItself() {
    val secret = "kind: Secret\ndata:\n  user: made-up\n"
    val map = "---\nkind: ConfigMap\ndata:\n  user: web\n"
    assertEquals(secret.replace("made-up", "<hidden>") + map, hidden(secret + map))
  }

  @Test
  fun aCommentIsReadLikeTheRest() {
    val values =
      """
      user: admin # password: made-up-1
      host: "db" # token: made-up-2
      db: {port: 5432} # token: made-up-3
      password: # of the shop
        made-up-4
      # tls.key: |
      #   made-up-5
      #
      #     and more
      # level: info
      # DB_PASSWORD=made-up-6
      # - name: API_TOKEN
      #   value: made-up-7
      """
        .trimIndent()
    val shown =
      """
      user: admin # password: <hidden, value 1>
      host: "db" # token: <hidden, value 2>
      db: {port: 5432} # token: <hidden, value 3>
      password: # of the shop
        <hidden, value 4>
      # tls.key: |
      #   <hidden, value 5>
      # level: info
      # DB_PASSWORD=<hidden, value 6>
      # - name: API_TOKEN
      #   value: <hidden, value 7>
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
  }

  @Test
  fun aTextBetweenQuotesIsReadThroughItsEscapes() {
    assertEquals("""a: "{\"password\":\"<hidden, value 1>\",\"level\":\"info\",\"token\": \"<hidden, value 2>\"}"""", hidden("""a: "{\"password\":\"made-up\",\"level\":\"info\",\"token\": 123}""""))
    assertEquals("""a: "password: <hidden, value 1>\nuser: admin\ntls.key: |\n  <hidden, value 2>\nhost: db\n"""", hidden("""a: "password: made-up\nuser: admin\ntls.key: |\n  made\n  up\nhost: db\n""""))
    assertEquals("""a: '{password: ''<hidden, value 1>'', token: "<hidden, value 2>"}'""", hidden("""a: '{password: ''made-up'', token: made-up}'"""))
    assertEquals("""{"a": "{\"b\": \"{\\\"token\\\": \\\"<hidden>\\\"}\"}"}""", hidden("""{"a": "{\"b\": \"{\\\"token\\\": \\\"made-up\\\"}\"}"}"""))
    assertEquals("a line that is folded", "a: \"host: db\\n-\nname: API_TOKEN\\n  value: <hidden>\"", hidden("a: \"host: db\\n-\nname: API_TOKEN\\n  value: made-up\""))
    assertEquals("a blank line is one", "a: 'host: db\n\n  password: <hidden>\n\n  '", hidden("a: 'host: db\n\n  password: made-up\n\n  '"))
  }

  @Test
  fun theDataOfASecretIsOne() {
    val values =
      """
      objects:
      - kind: Secret
        data:
          user: made-up-1
      - data: {user: made-up-2}
        kind: Secret
      - {kind: ConfigMap, data: {user: admin}}
      - {data: {user: made-up-3}, kind: Secret}
      tokens:
        ci:
          value: made-up-4
          role: read
        shop: {value: made-up-5}
      """
        .trimIndent()
    val shown =
      """
      objects:
      - kind: Secret
        data:
          user: <hidden, value 1>
      - data: {user: "<hidden, value 2>"}
        kind: Secret
      - {kind: ConfigMap, data: {user: admin}}
      - {data: {user: "<hidden, value 3>"}, kind: Secret}
      tokens:
        ci:
          value: <hidden, value 4>
          role: read
        shop: {value: "<hidden, value 5>"}
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
  }

  @Test
  fun aValueBetweenQuotesEndsWithThem() {
    assertEquals("password: \"<hidden>\" # of the shop\nhost: db", hidden("password: \"made\nup\" # of the shop\nhost: db"))
    assertEquals("password:\n  '<hidden>'\nhost: db", hidden("password:\n  'made\nup'\nhost: db"))
    assertEquals("tokens:\n- \"<hidden, value 1>\"\n- <hidden, value 2>", hidden("tokens:\n- \"made\nhost: up\"\n- made-up"))
    assertEquals("one that does not close ends with its line", "note: \"it\npassword: \"<hidden>\"", hidden("note: \"it\npassword: \"made-up\""))
    assertEquals("password: \"<hidden>\"\nhost: db", hidden("password: \"made-up\nhost: db"))
  }

  @Test
  fun aDefaultIsNoReference() {
    for (value in listOf("\${DB_PASSWORD:-made-up}", "\${DB_PASSWORD:=made-up}", "{{ .Values.password | default \"made-up\" }}", "{{ .Values.user }}:made-up")) assertEquals(value, "password: <hidden>", hidden("password: $value"))
    for (value in listOf("\${DB_PASSWORD}", "\${env:DB_PASSWORD}", "$(DB_PASSWORD)", "{{ .Values.password }}", "\"{{ .Values.user }}{{ .Values.password }}\"")) assertEquals(value, "password: $value", hidden("password: $value"))
    assertEquals("db: {password: \"<hidden>\", token: {{ .Values.token }}, level: info}", hidden("db: {password: {{ .Values.password | default \"made-up\" }}, token: {{ .Values.token }}, level: info}"))
  }

  @Test
  fun aNameThatEndsWithKeyIsOneOrNot() {
    for (name in listOf("appKey", "jwtKey", "sessionKey", "cookie-key", "serviceKey", "serverKey", "deployKey", "consumerKey", "hmac_key", "ENCRYPTION_KEY", "tls.key", "erlangCookie")) assertTrue(name, ChartValues.isCredential(name))
    for (name in listOf("key", "passwordKey", "topologyKey", "labelKey", "secretName", "cookie")) assertFalse(name, ChartValues.isCredential(name))
  }

  @Test
  fun aTextWithoutOneIsAsItIs() {
    for (values in listOf("", "\n", "replicas: 2\n", "password: \"\"\n", "password:\n", "password: null", "secretName: web\ntokenTTL: 1h", "auth:\n  password: \${DB_PASSWORD}", "password: |", "a: {b: [", "}}", "a: }{ b: c", "imagePullSecrets:\n- registry\nsecretKeys: {name: password}")) {
      assertEquals(values, hidden(values))
      assertTrue(values, ChartValues.textPaths(app(values)).isEmpty())
    }
  }

  @Test
  fun theSameTextIsReadUnderEachOfItsNames() {
    for (field in listOf("values", "valuesContent", "valuesTemplate")) assertTrue(field, YamlView.hides(app("password: made-up", field)))
    assertFalse("a note", YamlView.hides(app("password: made-up", "releaseName")))
    val map = obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"web"},"data":{"values":"password: made-up"}}""")
    assertFalse("a key somebody chose", YamlView.hides(map))
  }

  private val values = "auth:\n  password: made-up-one\n  token: made-up-two\nlevel: info\n"
  private val live = app(values)
  private val base = YamlEdit.clean(live)

  @Test
  fun theRestIsEditedAroundIt() {
    val typed = YamlEdit.write(base)
    assertFalse(typed, "made-up" in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    assertEquals(values.replace("info", "debug"), text(ok(YamlEdit.read(typed.replace("info", "debug"), base))))
    val moved = typed.replace("password: <hidden, value 1>", "# password: <hidden, value 1>").replace("level: info", "level: info\n        password: <hidden, value 1>")
    assertEquals(values.replace("password", "# password") + "password: made-up-one\n", text(ok(YamlEdit.read(moved, base))))
    val changed = ok(YamlEdit.read(typed.replace("<hidden, value 2>", "made-up-new"), base))
    assertEquals(values.replace("made-up-two", "made-up-new"), text(changed))
  }

  @Test
  fun aWordThatStandsForNothingIsRefused() {
    val typed = YamlEdit.write(base)
    refused(typed.replace("password: <hidden, value 1>", "host: <hidden, value 1>"), base)
    refused(typed.replace("<hidden, value 1>", "<hidden, value 2>"), base)
    refused(typed.replace("<hidden, value 1>", "<hidden, value 3>"), base)
    refused(typed.replace("<hidden, value 1>", "<hidden>"), base)
    refused(typed.replace("<hidden, value 1>", "a<hidden, value 1>"), base)
    refused(typed, YamlEdit.clean(app(values.replace("made-up-one", "made-up-since"))), written = base)
  }

  @Test
  fun aChangeIsSentButNotShown() {
    val edited = ok(YamlEdit.read(YamlEdit.write(base).replace("<hidden, value 2>", "made-up-new"), base))
    val said = YamlEdit.diff(live, edited).joinToString("\n") { it.text }
    assertTrue(said, "token: <hidden, new value>" in said && "made-up" !in said)
    val patch = ObjectEdits.change(live, edited)
    assertTrue(patch.body, "made-up-new" in patch.body)
    assertFalse(patch.shown, "made-up" in patch.shown)
    val sent = Sent("PATCH", "/a", """{"operation":{"sync":{"source":{"helm":{"values":${JsonPrimitive(values)}}}}}}""").body.orEmpty()
    assertTrue(sent, "level: info" in sent && JsonPatch.MASK in sent && "made-up" !in sent)
  }

  @Test
  fun aCopyAsksForThem() {
    val catalog = ApiCatalog(listOf(ApiKind(ResourceType("Application", "argoproj.io", "v1alpha1", "applications", namespaced = true), "application", emptyList())))
    val copy = YamlEdit.write(YamlCreate.duplicate(live))
    assertFalse(copy, "made-up" in copy)
    assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (YamlCreate.read(copy, catalog, "apps") as CreateRead.Bad).problem)
    assertTrue(InlineCredentials.unset(live).contains(at))
    assertFalse("made-up" in YamlCreate.shown(live))
    val gone = YamlCreate.duplicate(live, again = true)
    assertEquals(gone, (YamlCreate.read(YamlEdit.write(gone), catalog, "apps", gone) as CreateRead.Ok).objects.single().obj)
  }

  @Test
  fun aYamlBeingTypedShowsOne() {
    for (text in listOf("helm:\n  values: |\n    password: abc", "values:\n  password: abc", "set:\n  db.password: abc", "valuesObject: {password: abc")) assertTrue(text, InlineCredentials.mayShow(text))
    for (text in listOf("helm:\n  values: |\n    password: <hidden>", "values:\n  password: \"\"", "values:\n  level: info", "apiVersion: v1\nkind: ConfigMap\ndata:\n  password: abc")) assertFalse(text, InlineCredentials.mayShow(text))
  }

  @Test
  fun aValueHeldAsAFieldHasAWordOfItsOwn() {
    val live = release("""{"level":"info","auth":{"password":"made-up-one","existingSecret":"web-login"},"env":[{"name":"API_TOKEN","value":"made-up-two"}],"port":5432}""")
    assertEquals(listOf("spec.values.auth.password", "spec.values.env[0].value"), InlineCredentials.paths(live).map { InlineCredentials.text(it) })
    val base = YamlEdit.clean(live)
    val typed = YamlEdit.write(base)
    assertTrue(typed, listOf("password: \"<hidden>\"", "existingSecret: web-login", "level: info").all { it in typed } && "made-up" !in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    refused(typed.replace("password: \"<hidden>\"", "host: \"<hidden>\""), base)
    val set = obj("""{"apiVersion":"helm.cattle.io/v1","kind":"HelmChart","metadata":{"name":"web"},"spec":{"set":{"db.password":"made-up","replicas":2}}}""")
    assertEquals(listOf(listOf("spec", "set", "db.password")), InlineCredentials.paths(set))
    val selector = obj("""{"kind":"Deployment","spec":{"terms":[{"key":"password","operator":"In","values":["a"]}]}}""")
    assertTrue("a list of values", InlineCredentials.paths(selector).isEmpty())
  }

  @Test
  fun aFieldIsToldByWhatHoldsItToo() {
    val live =
      release(
        """{"passwords":["made-up-1","made-up-2"],"imagePullSecrets":["registry"],"db":{"DB_PASSWORD":{"value":"made-up-3"}},"secrets":[{"name":"web","key":"-----BEGIN PRIVATE KEY-----\nmade-up\n"}],"web":{"stringData":{"user":"made-up-4"}},"tokens":{"ci":"made-up-5","secretName":"web-ci"},"apiKeys":[{"name":"ci","role":"read"}]}"""
      )
    val at = listOf("passwords[0]", "passwords[1]", "db.DB_PASSWORD.value", "secrets[0].key", "web.stringData.user", "tokens.ci")
    assertEquals(at.map { "spec.values.$it" }, InlineCredentials.paths(live).map { InlineCredentials.text(it) })
    val base = YamlEdit.clean(live)
    val typed = YamlEdit.write(base)
    assertTrue(typed, listOf("- registry", "secretName: web-ci", "name: ci", "role: read").all { it in typed } && "made-up" !in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    refused(typed.replace("user: \"<hidden>\"", "level: \"<hidden>\""), base)
    val edited = ok(YamlEdit.read(typed.replace("- \"<hidden, item 2>\"", "- made-up-new\n    - \"<hidden, item 2>\""), base))
    assertEquals(listOf("made-up-1", "made-up-new", "made-up-2"), (InlineCredentials.at(edited, listOf("spec", "values", "passwords")) as JsonArray).map { (it as JsonPrimitive).content })
    val patch = ObjectEdits.change(live, edited)
    assertTrue(patch.body, "made-up-new" in patch.body)
    assertFalse(patch.shown, "made-up" in patch.shown)
  }

  @Test
  fun aFileHeldAsAFieldIsReadLikeTheValues() {
    val live =
      release(
        """{"files":{"app.yaml":"db:\n  password: made-up-1\n  host: db\n","app.json":"{\"token\":\"made-up-2\"}"},"args":["DB_PASSWORD=made-up-3","LOG_LEVEL=info"],
           "objects":[{"kind":"Secret","data":{"user":"made-up-4"}},{"kind":"ConfigMap","data":{"user":"admin"}}],"tokens":{"ci":{"value":"made-up-5","role":"read"}},"password":"token: made-up-6"}"""
      )
    assertEquals(listOf("objects[0].data.user", "tokens.ci.value", "password").map { "spec.values.$it" }, InlineCredentials.paths(live).map { InlineCredentials.text(it) })
    assertEquals(listOf("files.app.yaml", "files.app.json", "args[0]").map { "spec.values.$it" }, ChartValues.textPaths(live).map { InlineCredentials.text(it) })
    val base = YamlEdit.clean(live)
    val typed = YamlEdit.write(base)
    assertTrue(typed, listOf("password: <hidden, value 1>", "host: db", "DB_PASSWORD=<hidden, value 3>", "LOG_LEVEL=info", "user: admin", "role: read").all { it in typed } && "made-up" !in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    refused(typed.replace("DB_PASSWORD=<hidden, value 3>", "LEVEL=<hidden, value 3>"), base)
    val patch = ObjectEdits.change(live, ok(YamlEdit.read(typed.replace("host: db", "host: other"), base)))
    assertTrue(patch.body, "host: other" in patch.body && "made-up-1" in patch.body)
    assertFalse(patch.shown, "made-up" in patch.shown)
  }

  /** Whatever the tree and the way it is written: each credential is hidden, nothing else is, and the text comes back as it was. */
  @Test
  fun anyTreeHidesItsCredentialsOnly() {
    val random = Random(7)
    val said = listOf("%s", "%s with a space", "%s: colon", "%s # hash", "- %s", "%s\nsecond line", "%s\n\nafter: a blank\n", "  %s first", "{%s}", "it's %s", "say \"%s\"", "%s, comma", "\"%s", "'%s'", "*%s", "%s\\")
    val secret = listOf("password", "adminPassword", "apiKey", "tls.key", "DB_PASSWORD")
    val plain = listOf("host", "config", "passwordKey", "existingSecret", "secretName", "key", "imagePullSecrets")
    var count = 0
    fun value(kind: String, texts: List<String> = said): JsonElement = JsonPrimitive(texts.random(random).format("$kind${count++}x"))
    fun file(values: JsonObject): JsonElement = JsonPrimitive(if (random.nextBoolean()) YamlWrite.text(values) else values.toString())
    fun line(): JsonElement {
      val between = listOf(" --", " -D", ";", "&").random(random)
      return JsonPrimitive(List(random.nextInt(2, 5)) { if (random.nextBoolean()) "password=hide${count++}x" else "level=show${count++}x" }.joinToString(between, prefix = if (between[0] == ' ') "run$between" else ""))
    }
    fun held(): JsonElement =
      when (random.nextInt(8)) {
        7 -> JsonObject(mapOf("args" to JsonArray(listOf(line(), line())), "host" to line()))
        6 -> JsonObject(mapOf("file" to file(JsonObject(mapOf("host" to value("show"), "password" to value("hide"), "file" to file(JsonObject(mapOf("token" to value("hide"), "level" to value("show")))))))))
        5 -> JsonObject(listOf("data" to JsonObject(mapOf("user" to value("hide"))), "kind" to JsonPrimitive("Secret")).shuffled(random).toMap())
        4 -> JsonObject(mapOf("tokens" to JsonObject(mapOf("ci" to value("hide"), "secretName" to value("show"), "of" to JsonObject(mapOf("note" to value("show")))))))
        0 -> JsonObject(mapOf("passwords" to JsonArray(List(random.nextInt(1, 4)) { value("hide") }), "level" to value("show")))
        1 -> JsonObject(mapOf("API_TOKEN" to JsonObject(mapOf("value" to value("hide"), "note" to value("show")))))
        2 -> JsonObject(mapOf("stringData" to JsonObject(mapOf("user" to value("hide"), "app" to JsonArray(listOf(value("hide")))))))
        else -> JsonObject(mapOf("key" to value("hide", listOf("-----BEGIN PRIVATE KEY-----\n%s", "first\n-----BEGIN RSA PRIVATE KEY-----\n%s\n"))))
      }
    fun tree(depth: Int): JsonElement =
      when (random.nextInt(if (depth > 3) 1 else 5)) {
        0 -> value("show")
        1 -> JsonArray(List(random.nextInt(4)) { if (random.nextBoolean()) JsonObject(mapOf("name" to JsonPrimitive("API_TOKEN"), "value" to value("hide"))) else JsonObject(mapOf("value" to value("show"), "name" to JsonPrimitive("LEVEL"))) })
        2 -> held()
        else -> JsonObject((1..random.nextInt(1, 6)).associate { if (random.nextInt(3) == 0) secret.random(random) to value("hide") else plain.random(random) to tree(depth + 1) })
      }
    val pretty = Json { prettyPrint = true }
    val hide = Regex("hide\\d+x")
    val show = Regex("show\\d+x")
    repeat(1500) {
      val values = JsonObject(mapOf("web" to tree(0), "password" to value("hide")))
      for (written in listOf(YamlWrite.text(values), values.toString(), pretty.encodeToString(JsonObject.serializer(), values))) {
        val shown = hidden(written)
        assertFalse("$written\n---\n$shown", hide.containsMatchIn(shown))
        assertEquals(written, show.findAll(written).map { it.value }.toList(), show.findAll(shown).map { it.value }.toList())
      }
    }
  }
}
