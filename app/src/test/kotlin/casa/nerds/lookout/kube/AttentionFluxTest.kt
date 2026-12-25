package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.FluxLists
import casa.nerds.lookout.integrations.FluxModule
import casa.nerds.lookout.integrations.FluxPages
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionFluxTest {

  private val now = Instant.parse("2026-12-04T14:06:00Z")

  private fun flux(name: String, ready: String? = "True", created: String = "2026-11-01T00:00:00Z", suspendedAt: String? = null, suspended: Boolean = suspendedAt != null, reason: String = "ReconciliationFailed", message: String = "kustomize build failed") =
    Json.parseToJsonElement(
      """{"metadata":{"namespace":"flux-system","name":"$name","creationTimestamp":"$created","managedFields":[
        {"manager":"kustomize-controller","time":"2026-12-04T14:00:00Z","fieldsV1":{"f:status":{"f:conditions":{}}}}
        ${suspendedAt?.let { """,{"manager":"flux","time":"$it","fieldsV1":{"f:spec":{"f:suspend":{}}}}""" }.orEmpty()}]},
        "spec":{"suspend":$suspended},
        "status":{"conditions":[${ready?.let { """{"type":"Ready","status":"$it","reason":"$reason","message":"$message"}""" }.orEmpty()}]}}"""
    ) as JsonObject

  @Test
  fun aFailedReconciliationIsListedWithItsReason() {
    val items = FluxModule.of("Kustomization", listOf(flux("apps", ready = "False"), flux("infra"), flux("busy", ready = "Unknown"), flux("fresh", ready = null)), now)
    assertEquals(listOf(FluxModule.item("Kustomization", "flux-system", "apps", raw("ReconciliationFailed: kustomize build failed"), failing = true)), items.map { it.en() })
    assertEquals(Severity.FAIL, items.single().severity)
    assertEquals("Kustomization|flux-system|apps|flux", items.single().id.key)
  }

  @Test
  fun anObjectJustCreatedIsStillSettingUp() {
    assertEquals(emptyList<AttentionItem>(), FluxModule.of("HelmRelease", listOf(flux("new", ready = "False", created = "2026-12-04T14:03:00Z")), now))
  }

  @Test
  fun suspendedIsListedOnlyAfterADay() {
    val items =
      FluxModule.of(
        "HelmRelease",
        listOf(
          flux("today", suspendedAt = "2026-12-04T09:00:00Z"),
          flux("forgotten", ready = "False", suspendedAt = "2026-12-01T09:00:00Z"),
          flux("undated", suspended = true),
          flux("resumed", suspendedAt = "2026-12-01T09:00:00Z", suspended = false),
        ),
        now,
      )
    assertEquals(listOf(FluxModule.item("HelmRelease", "flux-system", "forgotten", raw("Suspended for 3 d"), failing = false)), items.map { it.en() })
    assertEquals(Severity.WARN, items.single().severity)
  }

  /** [name] waits for [on] since [since], as the kustomize-controller says it at each commit. */
  private fun waiting(name: String, on: String, since: String) =
    json("""{"metadata":{"namespace":"flux-system","name":"$name","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"dependsOn":[{"name":"$on"}]},"status":{"conditions":[{"type":"Ready","status":"False","reason":"DependencyNotReady","message":"dependency 'flux-system/$on' is not ready","lastTransitionTime":"$since"}]}}""")

  @Test
  fun whatWaitsForAnotherDidNotFail() {
    val short = "2026-12-04T14:00:00Z"
    val long = "2026-12-04T12:00:00Z"
    fun listed(vararg items: JsonObject) = FluxModule.of("Kustomization", items.toList(), now).map { it.id.name to it.failing }
    assertEquals(emptyList<Any>(), listed(flux("infra", ready = "Unknown"), waiting("apps", "infra", short)))
    assertEquals("for too long", listOf("apps" to false), listed(flux("infra", ready = "Unknown"), waiting("apps", "infra", long)))
    assertEquals("the one it waits for says why, through others too", listOf("infra" to true), listed(flux("infra", ready = "False"), waiting("apps", "infra", long), waiting("shop", "apps", long)))
  }

  @Test
  fun whatWaitsInALoopIsListed() {
    val short = "2026-12-04T14:00:00Z"
    val long = "2026-12-04T12:00:00Z"
    fun listed(vararg items: JsonObject) = FluxModule.of("Kustomization", items.toList(), now).map { it.id.name to it.failing }
    assertEquals(listOf("a" to false, "b" to false), listed(waiting("a", "b", long), waiting("b", "a", long)))
    assertEquals("within its grace", emptyList<Any>(), listed(waiting("a", "b", short), waiting("b", "a", short)))
    assertEquals("on itself", listOf("a" to false), listed(waiting("a", "a", long)))
    assertEquals("the loop says why for what waits for it", listOf("a" to false, "b" to false), listed(waiting("a", "b", long), waiting("b", "a", long), waiting("shop", "a", long)))
  }

  @Test
  fun failingComesBeforeSuspendedAndTheyAreDifferentTroubles() {
    val items = FluxModule.of("Kustomization", listOf(flux("b-paused", suspendedAt = "2026-12-01T09:00:00Z"), flux("a-broken", ready = "False")), now)
    assertEquals(listOf("a-broken", "b-paused"), items.map { it.id.name })
    assertEquals(listOf(Reason.FAILING, Reason.SUSPENDED), items.map { it.trouble })
    val loop = FluxModule.of("Kustomization", listOf(waiting("a", "b", "2026-12-04T12:00:00Z"), waiting("b", "a", "2026-12-04T12:00:00Z")), now)
    assertEquals("nobody suspended those that wait", listOf(Reason.PENDING, Reason.PENDING), loop.map { it.trouble })
    assertEquals(R.string.now_group_flux_waiting, FluxModule.groupTitle(Reason.PENDING))
  }

  private fun retrying(name: String, last: String) =
    json("""{"metadata":{"namespace":"flux-system","name":"$name","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{},"status":{"conditions":[{"type":"Ready","status":"Unknown","reason":"Progressing","message":"Reconciliation in progress"}],"history":[{"lastReconciledStatus":"$last"},{"lastReconciledStatus":"ReconciliationSucceeded"}]}}""")

  private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

  @Test
  fun aKustomizationThatTriesAgainAfterAFailureStaysListed() {
    val items = FluxModule.of("Kustomization", listOf(retrying("apps", "HealthCheckFailed"), retrying("infra", "ReconciliationSucceeded")), now)
    assertEquals(listOf(FluxModule.item("Kustomization", "flux-system", "apps", raw("Last attempt failed (HealthCheckFailed), trying again"), failing = true)), items.map { it.en() })
  }

  @Test
  fun aHelmReleaseThatTriesAgainAfterAFailureStaysListed() {
    fun release(name: String, failures: Int) = json("""{"metadata":{"namespace":"media","name":"$name","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{},"status":{"failures":$failures,"conditions":[{"type":"Ready","status":"Unknown"}],"history":[{"status":"deployed"}]}}""")
    val items = FluxModule.of("HelmRelease", listOf(release("web", 2), release("db", 0)), now)
    assertEquals(listOf(FluxModule.item("HelmRelease", "media", "web", raw("Last attempt failed, trying again"), failing = true)), items.map { it.en() })
  }

  @Test
  fun anOlderControllerThatTriesAgainKeepsTheItemOfTheLastRead() {
    val failed = FluxModule.of("Kustomization", listOf(flux("apps", ready = "False")), now)
    assertEquals(failed, FluxModule.of("Kustomization", listOf(flux("apps", ready = "Unknown")), now, before = failed))
    assertEquals(emptyList<AttentionItem>(), FluxModule.of("Kustomization", listOf(flux("apps")), now, before = failed))
    // A HelmRelease of the same name is another object.
    assertEquals(emptyList<AttentionItem>(), FluxModule.of("HelmRelease", listOf(flux("apps", ready = "Unknown")), now, before = failed))
  }

  @Test
  fun aSourceThatFailsIsListed() {
    val sources = listOf("GitRepository" to listOf(flux("homelab", ready = "False", reason = "GitOperationFailed", message = "authentication required")), "HelmRepository" to listOf(flux("charts")))
    val items = FluxModule.ofSources(sources, emptyList(), now)
    assertEquals(listOf(FluxModule.item("GitRepository", "flux-system", "homelab", raw("GitOperationFailed: authentication required"), failing = true)), items.map { it.en() })
    assertEquals("source.toolkit.fluxcd.io", FluxPages.fluxGroup(items.single().kind))
  }

  /** An object with [spec], whose Ready is False for [reason], or True without one. */
  private fun made(name: String, spec: String, reason: String? = null) =
    json("""{"metadata":{"namespace":"flux-system","name":"$name","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{$spec},"status":{"conditions":[{"type":"Ready","status":"${if (reason == null) "True" else "False"}","reason":"${reason ?: "Succeeded"}","message":"said","lastTransitionTime":"2026-12-04T14:00:00Z"}]}}""")

  private fun counted(read: FluxLists) = FluxModule.problems(read, now).map { Triple(it.kind, it.name, it.holds) }

  private val fromGit = """"sourceRef":{"kind":"GitRepository","name":"homelab"}"""

  @Test
  fun aKustomizationThatFailsCountsWhatWaitsForIt() {
    val read =
      FluxLists(
        listOf(
          made("infra", fromGit, "HealthCheckFailed"),
          made("apps", "$fromGit,\"dependsOn\":[{\"name\":\"infra\"}]", "DependencyNotReady"),
          made("shop", "$fromGit,\"dependsOn\":[{\"name\":\"apps\"}]", "DependencyNotReady"),
          made("tools", "$fromGit,\"dependsOn\":[{\"name\":\"infra\"}]"),
        ),
        emptyList(),
        listOf("GitRepository" to listOf(flux("homelab"))),
      )
    assertEquals(listOf(Triple("Kustomization", "infra", 2)), counted(read))
  }

  @Test
  fun aSourceThatFailsStandsForWhatStoppedAtIt() {
    val read =
      FluxLists(
        listOf(
          made("infra", fromGit),
          made("apps", fromGit, "ArtifactFailed"),
          made("shop", "$fromGit,\"dependsOn\":[{\"name\":\"apps\"}]", "DependencyNotReady"),
          made("paused", "$fromGit,\"suspend\":true"),
          made("broken", fromGit, "BuildFailed"),
        ),
        listOf(made("web", "\"chartRef\":{\"kind\":\"HelmChart\",\"name\":\"web\"}", "SourceNotReady"), made("db", "\"chart\":{\"spec\":{$fromGit}}")),
        listOf("GitRepository" to listOf(flux("homelab", ready = "False", reason = "GitOperationFailed")), "HelmChart" to listOf(made("web", fromGit, "SourceNotReady"))),
      )
    assertEquals(listOf(Triple("GitRepository", "homelab", 5), Triple("Kustomization", "broken", 0)), counted(read))
    assertEquals(setOf("apps", "web"), FluxModule.problems(read, now).first().standsFor.map { it.name }.toSet())
  }

  @Test
  fun aRegistryThatRefusesTheScanStandsForThePoliciesThatReadIt() {
    val from = """"imageRepositoryRef":{"name":"shop"}"""
    val images =
      listOf(
        "ImageRepository" to listOf(made("shop", "\"image\":\"registry.example/shop\"", "ReadOperationFailed"), made("web", "\"image\":\"registry.example/web\"")),
        "ImagePolicy" to listOf(made("shop", from), made("shop-next", from, "Failed"), made("web", "\"imageRepositoryRef\":{\"name\":\"web\"}", "InvalidPolicy")),
        "ImageUpdateAutomation" to listOf(made("all", fromGit, "GitOperationFailed")),
      )
    val read = FluxLists(emptyList(), emptyList(), listOf("GitRepository" to listOf(flux("homelab"))), images)
    assertEquals(listOf(Triple("ImageRepository", "shop", 2), Triple("ImagePolicy", "web", 0), Triple("ImageUpdateAutomation", "all", 0)), counted(read))
    val items = FluxModule.problems(read, now)
    assertEquals(setOf("shop-next"), items.first().standsFor.map { it.name }.toSet())
    assertEquals(setOf("image.toolkit.fluxcd.io"), items.map { it.group }.toSet())
  }

  @Test
  fun aPolicyLeftSuspendedKeepsItsItemBesideItsRepository() {
    val left = json("""{"metadata":{"namespace":"flux-system","name":"left","creationTimestamp":"2026-11-01T00:00:00Z","managedFields":[{"manager":"flux","time":"2026-12-01T09:00:00Z","fieldsV1":{"f:spec":{"f:suspend":{}}}}]},"spec":{"suspend":true,"imageRepositoryRef":{"name":"shop"}}}""")
    val read = FluxLists(emptyList(), emptyList(), emptyList(), listOf("ImageRepository" to listOf(made("shop", "\"image\":\"registry.example/shop\"", "ReadOperationFailed")), "ImagePolicy" to listOf(left)))
    assertEquals(listOf(Triple("ImageRepository", "shop", 0), Triple("ImagePolicy", "left", 0)), counted(read))
  }

  @Test
  fun anAutomationIsToldByTheGitRepositoryItCannotRead() {
    val git = listOf("GitRepository" to listOf(flux("homelab", ready = "False", reason = "GitOperationFailed")))
    val read = FluxLists(emptyList(), emptyList(), git, listOf("ImageUpdateAutomation" to listOf(made("all", fromGit, "GitOperationFailed"))))
    assertEquals(listOf(Triple("GitRepository", "homelab", 1)), counted(read))
  }

  @Test
  fun whatStoppedAtASourceThatIsNotListedKeepsItsItem() {
    val read = FluxLists(listOf(made("apps", fromGit, "ArtifactFailed")), emptyList(), listOf("GitRepository" to emptyList()))
    assertEquals(listOf(Triple("Kustomization", "apps", 0)), counted(read))
  }

  @Test
  fun anOciHelmRepositoryHasNoStateToTell() {
    val oci = json("""{"metadata":{"namespace":"flux-system","name":"oci","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"type":"oci"},"status":{"conditions":[{"type":"Ready","status":"False","reason":"x"}]}}""")
    assertEquals(emptyList<AttentionItem>(), FluxModule.ofSources(listOf("HelmRepository" to listOf(oci)), emptyList(), now))
  }

  @Test
  fun aHelmChartIsToldOnceWithItsReleaseOrItsSource() {
    fun chart(name: String, source: String) =
      json("""{"metadata":{"namespace":"flux-system","name":"$name","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"sourceRef":{"kind":"HelmRepository","name":"$source"}},"status":{"conditions":[{"type":"Ready","status":"False","reason":"ChartPullError"}]}}""")
    val charts = listOf(chart("media-web", "charts"), chart("media-db", "broken"), chart("media-api", "charts"))
    val deployed = listOf(FluxModule.item("HelmRelease", "media", "web", raw("HelmChart not ready"), failing = true))
    val items = FluxModule.ofSources(listOf("HelmRepository" to listOf(flux("broken", ready = "False"), flux("charts")), "HelmChart" to charts), deployed, now)
    assertEquals(listOf("HelmRepository" to "broken", "HelmChart" to "media-api"), items.map { it.kind to it.name })
  }
}
