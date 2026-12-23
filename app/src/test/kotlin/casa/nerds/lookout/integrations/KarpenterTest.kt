package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryEn
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeRemoval
import casa.nerds.lookout.kube.NodeRemovals
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.kube.trouble
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.now.whereOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Karpenter's pages and Now items, read from objects a kind cluster served with the upstream
 * CRDs of Karpenter v1.15.2 and of its AWS provider v1.15.4, their status written by hand
 * (`dev/fixtures/autoscalers.yaml`): no cloud provider ran.
 */
class KarpenterTest {

  private val now = Instant.parse("2026-12-08T05:12:00Z")

  private fun items(name: String): List<JsonObject> = (Json.parseToJsonElement(javaClass.getResource("/autoscalers/$name")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private fun named(list: List<JsonObject>, name: String) = list.first { (it["metadata"] as JsonObject)["name"].toString().trim('"') == name }

  private val pools = items("nodepools.json")
  private val claims = items("nodeclaims.json")

  @Test
  fun aNodePoolAtItsLimitsSaysSoAndListsItsClaims() {
    val page = Karpenter.nodePool(named(pools, "default"), claims, now).en()
    assertEquals("At its limits", page.headline)
    // The limit bars say which limits are full: the headline carries no line that repeats them.
    assertNull(page.problem)
    assertEquals(listOf(Stat("4", "nodes"), Stat("4", "NodeClaims")), page.stats)
    val rows = page.rows.toMap()
    assertEquals("c, m, r", rows["Instance categories"])
    assertEquals("> 5", rows["Instance generations"])
    assertEquals("spot, on-demand", rows["Capacity"])
    assertEquals("eu-west-1a, eu-west-1b", rows["Zones"])
    assertEquals("amd64, arm64", rows["Architectures"])
    assertEquals("10", rows["Weight"])
    assertEquals("When empty or underused · after 1m", rows["Consolidation"])
    assertEquals("after 720h (30 d)", rows["Nodes expire"])
    assertEquals(listOf("Instance categories", "Instance generations", "Capacity", "Zones", "Architectures"), page.rows.take(5).map { it.first })
    assertEquals(
      listOf("10% of its nodes at a time", "none of its nodes · for Underutilized, Empty · from 0 9 * * mon-fri (UTC) for 8h · not active now"),
      page.rows.filter { it.first == "Budget" }.map { it.second },
    )
    assertEquals(listOf("nodeclass" to Ref("EC2NodeClass", null, "default", "karpenter.k8s.aws")), page.links)
    assertEquals(listOf("default-7x2kq", "default-b3n6r", "default-k9w4m", "default-p5t8z"), page.entries.map { it.title })
    assertEquals(EntryEn("default-7x2kq", "m6i.2xlarge · spot · eu-west-1a · on na-autoscalers-control-plane", true, Ref("NodeClaim", null, "default-7x2kq", "karpenter.sh")), page.entries[0])
    assertEquals("Being replaced: Drifted · c6i.4xlarge · on-demand · eu-west-1b · on ip-10-0-2-17.eu-west-1.compute.internal", page.entries[2].detail)
    assertEquals(false, page.entries[3].ok)
    val limits = Karpenter.nodePool(named(pools, "default"), claims, now).limits
    assertEquals(listOf("cpu", "memory"), limits.map { it.resource })
    assertTrue(limits.all { it.full })
    assertEquals(PageHealth.WARN, Karpenter.nodePool(named(pools, "default"), claims, now).health)
  }

  @Test
  fun aBudgetWindowHoldsOnlyWithinItsHours() {
    val pool = named(pools, "default")
    val disruption = (pool["spec"] as JsonObject)["disruption"]
    val tuesdayMorning = Karpenter.budgets(disruption, Instant.parse("2026-12-08T10:30:00Z")).map { it.second.en() }
    assertTrue(tuesdayMorning[1].endsWith("· active now"))
    val saturday = Karpenter.budgets(disruption, Instant.parse("2026-12-12T10:30:00Z")).map { it.second.en() }
    assertTrue(saturday[1].endsWith("· not active now"))
  }

  @Test
  fun goDurationsRead() {
    assertEquals(java.time.Duration.ofHours(720), Karpenter.goDuration("720h"))
    assertEquals(java.time.Duration.ofMinutes(90), Karpenter.goDuration("1h30m"))
    assertEquals(java.time.Duration.ofMinutes(90), Karpenter.goDuration("1h30m0s"))
    assertNull(Karpenter.goDuration("Never"))
    assertNull(Karpenter.goDuration("10d"))
  }

  /** Karpenter keeps such a pool Ready and goes on launching: a word on its page, no pool that launches nothing. */
  @Test
  fun aNodePoolWhoseNodesFailToRegisterStillLaunches() {
    val pool =
      Json.parseToJsonElement(
          """{"metadata":{"name":"spot"},"spec":{},"status":{"conditions":[{"type":"ValidationSucceeded","status":"True"},{"type":"NodeClassReady","status":"True"},""" +
            """{"type":"NodeRegistrationHealthy","status":"False","reason":"RegistrationFailed","message":"Failed to register node"},{"type":"Ready","status":"True"}]}}"""
        )
        .jsonObject
    assertNull(Karpenter.poolBlocked(pool))
    val page = Karpenter.nodePool(pool, emptyList(), now)
    assertEquals("Ready", page.headline?.en())
    assertEquals("Its nodes fail to register: RegistrationFailed: Failed to register node", page.problem?.en())
    assertEquals(PageHealth.WARN, page.health)
    assertEquals(emptyList<AttentionItem>(), KarpenterModule.ofPools(listOf(pool)))
    assertEquals("1/1", KarpenterModule.tile(KarpenterLists(listOf(pool), emptyList())).value?.en())
  }

  @Test
  fun aNodePoolWhoseNodeClassIsNotReadyLaunchesNothing() {
    val page = Karpenter.nodePool(named(pools, "gpu"), emptyList(), now).en()
    assertEquals("Not ready", page.headline)
    assertEquals("Its NodeClass is not ready: NodeClassNotReady: EC2NodeClass gpu is not ready", page.problem)
    assertEquals("never", page.rows.toMap()["Nodes expire"])
    assertEquals("nvidia.com/gpu=true:NoSchedule", page.rows.toMap()["Taint"])
    assertEquals("When empty · after 10m", page.rows.toMap()["Consolidation"])
  }

  @Test
  fun nodeClaimsSayWhereTheyStand() {
    val ready = Karpenter.nodeClaim(named(claims, "default-7x2kq"), now).en()
    assertEquals("Ready", ready.headline)
    assertNull(ready.problem)
    assertEquals(listOf(Stat("m6i.2xlarge", "instance"), Stat("spot", "capacity"), Stat("eu-west-1a", "zone"), Stat("1 min", "age")), ready.stats)
    val rows = ready.rows.toMap()
    assertEquals("in 29 d (after 720h)", rows["Expires"])
    assertEquals("Its pods fit elsewhere, it may be removed · since 41 min ago", rows["Consolidatable"])
    assertEquals("No longer matches its NodePool or NodeClass, to be replaced · since 1 h ago · NodeClassDrift", Karpenter.nodeClaim(named(claims, "default-k9w4m"), now).en().rows.toMap()["Drifted"])
    assertEquals("8 cores · 32.0 GiB · 58 pods", rows["Capacity"])
    assertEquals("aws:///eu-west-1a/i-0123456789abcdef0", rows["Provider ID"])
    assertEquals(
      listOf(
        "nodepool" to Ref("NodePool", null, "default", "karpenter.sh"),
        "node" to Ref("Node", null, "na-autoscalers-control-plane"),
        "nodeclass" to Ref("EC2NodeClass", null, "default", "karpenter.k8s.aws"),
      ),
      ready.links,
    )

    val drifted = Karpenter.nodeClaim(named(claims, "default-k9w4m"), now)
    assertEquals("Being replaced: Drifted", drifted.en().headline)
    assertEquals(PageHealth.WARN, drifted.health)
    assertEquals("Drifted", drifted.en().rows.toMap()["Disruption"])

    val failed = Karpenter.nodeClaim(named(claims, "default-p5t8z"), now).en()
    assertEquals("Launch failed", failed.headline)
    assertEquals("The instance did not launch: InsufficientCapacityError: creating instance, insufficient capacity, all requested instance types were unavailable during launch", failed.problem)

    val lost = Karpenter.nodeClaim(named(claims, "default-b3n6r"), now).en()
    assertEquals("Not registered", lost.headline)
    assertEquals("Its node has not joined after 15 min: NodeNotFound: Node not registered with cluster", lost.problem)
  }

  @Test
  fun aClaimWithinItsGraceIsOnItsWay() {
    val early = Instant.parse("2026-12-08T05:03:00Z")
    assertEquals("Launching", Karpenter.nodeClaim(named(claims, "default-p5t8z"), early).en().headline)
    assertEquals("Registering", Karpenter.nodeClaim(named(claims, "default-b3n6r"), early).en().headline)
    assertEquals(emptyList<AttentionItem>(), KarpenterModule.ofClaims(claims.filter { it.toString().contains("default-p5t8z") }, early))
  }

  @Test
  fun nowListsStuckClaimsAndPoolsThatLaunchNothing() {
    val stuck = KarpenterModule.ofClaims(claims, now)
    assertEquals(listOf("default-b3n6r" to "Registered", "default-p5t8z" to "Launched"), stuck.map { it.name to it.trouble })
    assertEquals(listOf("NodeNotFound: Node not registered with cluster", "InsufficientCapacityError: creating instance, insufficient capacity, all requested instance types were unavailable during launch"), stuck.map { it.message.en() })
    assertEquals(listOf("Node not joined" to "2026-12-08T04:56:25Z", "Launch failing" to "2026-12-08T05:02:25Z"), stuck.map { it.event!!.said.en() to it.event.at })
    assertEquals("NodeClaim||default-b3n6r|node-claim", stuck[0].id.key)
    assertEquals("Karpenter NodeClaim · default", whereOf(stuck[0])?.en())
    val blocked = KarpenterModule.ofPools(pools)
    assertEquals(
      listOf("At its limits (cpu 96/100, memory 384Gi/400Gi)", "Launches no node: Its NodeClass is not ready: NodeClassNotReady: EC2NodeClass gpu is not ready"),
      blocked.map { it.message.en() },
    )
    assertEquals("NodePool||default|node-pool", blocked[0].id.key)
    assertEquals("Karpenter NodePool", whereOf(blocked[0])?.en())
  }

  @Test
  fun poolsThatLaunchNothingShowOnlyWhilePodsWait() {
    val pools = KarpenterModule.ofPools(pools)
    assertEquals(emptyList<AttentionItem>(), Attention.listed(emptyList(), pools))
    val waiting = AttentionItem.Unschedulable(WorkloadRef("Deployment", "autoscaling", "render"), "0/1 nodes are available", listOf(KubePod(), KubePod()))
    val listed = Attention.listed(listOf(waiting), pools)
    assertEquals(listOf(2, 2), listed.filterIsInstance<AttentionItem.OfModule>().map { it.waits })
  }

  @Test
  fun aNodeFindsItsClaim() {
    val node = Json.parseToJsonElement("""{"metadata":{"name":"ip-10-0-2-17.eu-west-1.compute.internal"},"spec":{"providerID":"aws:///eu-west-1b/i-0fedcba9876543210"}}""").jsonObject
    assertEquals("default-k9w4m", (Karpenter.claimOf(node, claims)!!["metadata"] as JsonObject)["name"].toString().trim('"'))
    val byProvider = Json.parseToJsonElement("""{"metadata":{"name":"renamed"},"spec":{"providerID":"aws:///eu-west-1a/i-0abcdef1234567890"}}""").jsonObject
    assertEquals("default-b3n6r", (Karpenter.claimOf(byProvider, claims)!!["metadata"] as JsonObject)["name"].toString().trim('"'))
    assertNull(Karpenter.claimOf(Json.parseToJsonElement("""{"metadata":{"name":"other"}}""").jsonObject, claims))
  }

  @Test
  fun requirementsReadInWords() {
    val rows =
      Karpenter.requirements(
        (Json.parseToJsonElement(
            """[{"key":"example.com/team","operator":"Exists"},{"key":"kubernetes.io/os","operator":"NotIn","values":["windows"]},
            {"key":"karpenter.k8s.aws/instance-cpu","operator":"Lte","values":["16"],"minValues":2},{"key":"karpenter.sh/capacity-type","operator":"DoesNotExist"}]"""
          ) as JsonArray)
      ).en()
    assertEquals(listOf("CPUs" to "≤ 16 · at least 2", "Capacity" to "none", "OS" to "not windows", "example.com/team" to "any"), rows)
  }

  @Test
  fun anEc2NodeClassTellsWhatItLaunchesWith() {
    val classes = items("ec2nodeclasses.json")
    val ready = Karpenter.nodeClass(Karpenter.AWS, named(classes, "default")).en()
    assertEquals("Ready", ready.headline)
    assertEquals("subnet-0aa11bb22cc33dd44 (eu-west-1a)\nsubnet-0ee55ff66aa77bb88 (eu-west-1b)", ready.rows.toMap()["Subnets"])
    assertEquals("KarpenterNodeRole-lab", ready.rows.toMap()["Role"])
    assertEquals(listOf("ami-0a1b2c3d4e5f60718", "ami-0b2c3d4e5f6071829"), ready.entries.map { it.title })
    val broken = Karpenter.nodeClass(Karpenter.AWS, named(classes, "gpu")).en()
    assertEquals("Not ready", broken.headline)
    assertEquals("SubnetsReady: SubnetsNotFound: SubnetSelector did not match any Subnets", broken.problem)
  }

  @Test
  fun aNodeBeingTakenAwayIsToldOnTheTroubleOfItsPods() {
    val pod =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"web-1","namespace":"shop","ownerReferences":[{"kind":"ReplicaSet","name":"web-5d4f8"}]},"spec":{"nodeName":"ip-1","containers":[{"name":"web"}]},
        "status":{"phase":"Running","containerStatuses":[{"name":"web","ready":false,"restartCount":7,"state":{"waiting":{"reason":"CrashLoopBackOff"}}}]}}""",
      )
    val node = KubeClient.json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"ip-1"},"spec":{"taints":[{"key":"karpenter.sh/disrupted","effect":"NoSchedule"}]}}""")
    val failing = Attention.items(listOf(pod), listOf(node), now).filterIsInstance<AttentionItem.FailingWorkload>().single()
    assertEquals(NodeRemoval("ip-1", "Karpenter"), failing.removal)
    val plain = KubeClient.json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"ip-1"}}""")
    assertNull(Attention.items(listOf(pod), listOf(plain), now).filterIsInstance<AttentionItem.FailingWorkload>().single().removal)
    val scaledDown = KubeClient.json.decodeFromString(KubeNode.serializer(), """{"metadata":{"name":"ip-1"},"spec":{"taints":[{"key":"ToBeDeletedByClusterAutoscaler","value":"1765170000","effect":"NoSchedule"}]}}""")
    assertEquals("Cluster Autoscaler", NodeRemovals.by(scaledDown))
    assertFalse(NodeRemovals.of(listOf(plain)).isNotEmpty())
  }

  @Test
  fun theTileCountsThePoolsThatCanLaunch() {
    val read = KarpenterLists(pools, claims)
    assertEquals("0/2", KarpenterModule.tile(read).value?.en())
    assertEquals(mapOf("default" to "At its limits", "gpu" to "Not ready"), KarpenterModule.states(read).mapValues { it.value.en() })
    assertEquals(KarpenterModule.ofPools(pools) + KarpenterModule.ofClaims(claims, now), KarpenterModule.problems(read, now))
    val free = Json.parseToJsonElement("""{"metadata":{"name":"free"},"spec":{},"status":{"conditions":[{"type":"Ready","status":"True"}]}}""").jsonObject
    assertEquals("1/1", KarpenterModule.tile(KarpenterLists(listOf(free), emptyList())).value?.en())
    assertNull("in use and not read yet", KarpenterModule.tile(null).value)
  }

  @Test
  fun theTileOpensTheOnePoolItsItemsFlag() {
    val waiting = AttentionItem.Unschedulable(WorkloadRef("Deployment", "autoscaling", "render"), null, listOf(KubePod()))
    val tile = KarpenterModule.tile(KarpenterLists(pools, claims))
    fun opens(items: List<AttentionItem>) = KarpenterModule.opens(tile, items.filterIsInstance<AttentionItem.OfModule>()).name
    assertEquals("default", opens(listOf(waiting) + KarpenterModule.ofClaims(claims, now)))
    assertEquals("two pools: all of them in Search", "", opens(Attention.listed(listOf(waiting), KarpenterModule.ofPools(pools))))
    // A pool at its limits with nothing waiting is not on Now, so it flags nothing.
    assertEquals("", opens(Attention.listed(emptyList(), KarpenterModule.ofPools(pools))))
  }
}
