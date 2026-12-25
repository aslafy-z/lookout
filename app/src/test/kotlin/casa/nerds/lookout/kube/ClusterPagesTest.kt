package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClusterPagesTest {
  private fun page(group: String, kind: String, json: String): KindPageEn = ClusterPages.of(group, kind, Json.parseToJsonElement(json).jsonObject)!!.en()

  @Test
  fun aQuotaTellsWhatItAppliesTo() {
    val quota =
      """{"metadata":{"name":"high","namespace":"media"},"spec":{"hard":{"pods":"4"},"scopes":["NotTerminating"],
        "scopeSelector":{"matchExpressions":[{"scopeName":"PriorityClass","operator":"In","values":["high","urgent"]},{"scopeName":"BestEffort","operator":"Exists"}]}}}"""
    assertEquals(listOf("Applies to" to "NotTerminating · PriorityClass In high, urgent · BestEffort"), page("", "ResourceQuota", quota).rows)
    assertEquals("one of every pod has nothing to add to its bars", emptyList<Pair<String, String>>(), page("", "ResourceQuota", """{"spec":{"hard":{"pods":"4"}}}""").rows)
  }

  @Test
  fun aDefinitionTellsTheVersionsAnUpgradeCannotDrop() {
    fun definition(stored: String) =
      page(
        "apiextensions.k8s.io",
        "CustomResourceDefinition",
        """{"spec":{"group":"example.com","scope":"Namespaced","names":{"kind":"Widget","plural":"widgets","shortNames":["wd","wdg"]},
          "versions":[{"name":"v1beta1","served":true,"storage":false},{"name":"v1","served":true,"storage":true}]},"status":{"storedVersions":[$stored]}}""",
      )
    val page = definition(""""v1beta1","v1"""")
    assertEquals(listOf("Defines" to "Widget", "Short names" to "wd, wdg", "Scope" to "In namespaces"), page.rows)
    val (title, versions) = page.lists.single()
    assertEquals("Stored versions", title)
    assertEquals(listOf("v1beta1" to "Maybe objects not written since: an upgrade that drops it is refused", "v1" to "Each object written now"), versions.map { it.title to it.detail })
    assertEquals("nothing holds an upgrade back", emptyList<String>(), definition(""""v1"""").lists.map { it.first })
  }

  @Test
  fun aLimitRangeTellsItsBoundsByKind() {
    val range = """{"spec":{"limits":[{"type":"Container","default":{"memory":"512Mi"},"defaultRequest":{"cpu":"100m","memory":"128Mi"},"max":{"memory":"8Gi"}},{"type":"PersistentVolumeClaim","min":{"storage":"1Gi"}}]}}"""
    assertEquals(
      listOf("Container limits" to "default memory 512Mi · default request cpu 100m, memory 128Mi · max memory 8Gi", "PersistentVolumeClaim limits" to "min storage 1Gi"),
      page("", "LimitRange", range).rows,
    )
  }

  @Test
  fun aStorageClassTellsWhatBecomesOfItsVolumes() {
    val written =
      """{"metadata":{"name":"fast","annotations":{"storageclass.kubernetes.io/is-default-class":"true"}},"provisioner":"rbd.csi.example.com",
        "reclaimPolicy":"Retain","volumeBindingMode":"WaitForFirstConsumer","allowVolumeExpansion":true}"""
    assertEquals(
      listOf("Provisioner" to "rbd.csi.example.com", "Reclaim policy" to "Retain: the files of a volume stay when its claim is deleted",
        "Volume binding" to "WaitForFirstConsumer: a claim gets its volume once a pod uses it, where that pod can run", "Volumes can grow" to "yes", "Default class" to "yes"),
      page("storage.k8s.io", "StorageClass", written).rows,
    )
    assertEquals(
      "what the API server takes a field left out for",
      listOf("Provisioner" to "nfs.example.com", "Reclaim policy" to "Delete: the files of a volume go with its claim",
        "Volume binding" to "Immediate: a claim gets its volume at once, before a pod uses it", "Volumes can grow" to "no", "Default class" to "no"),
      page("storage.k8s.io", "StorageClass", """{"metadata":{"name":"slow"},"provisioner":"nfs.example.com"}""").rows,
    )
  }

  @Test
  fun anIngressClassTellsWhoServesItAndWhetherItIsTheDefault() {
    val written =
      """{"metadata":{"name":"public","annotations":{"ingressclass.kubernetes.io/is-default-class":"true"}},
        "spec":{"controller":"example.com/ingress","parameters":{"apiGroup":"example.com","kind":"IngressParameters","name":"public-settings"}}}"""
    assertEquals(
      listOf("Controller" to "example.com/ingress", "Parameters" to "IngressParameters public-settings", "Default class" to "yes"),
      page("networking.k8s.io", "IngressClass", written).rows,
    )
    assertEquals(
      listOf("Controller" to "example.com/inner", "Default class" to "no"),
      page("networking.k8s.io", "IngressClass", """{"metadata":{"name":"inner"},"spec":{"controller":"example.com/inner"}}""").rows,
    )
  }

  @Test
  fun aPriorityClassTellsWhatItsNumberDoes() {
    val written = """{"metadata":{"name":"batch"},"value":-10,"globalDefault":true,"preemptionPolicy":"Never","description":"Runs when there is room."}"""
    assertEquals(
      listOf("Priority" to "-10", "Evicts pods of a lower priority" to "no", "Default class" to "yes", "Description" to "Runs when there is room."),
      page("scheduling.k8s.io", "PriorityClass", written).rows,
    )
    assertEquals(
      "what the API server takes a field left out for",
      listOf("Priority" to "1000000", "Evicts pods of a lower priority" to "yes", "Default class" to "no"),
      page("scheduling.k8s.io", "PriorityClass", """{"metadata":{"name":"front"},"value":1000000}""").rows,
    )
  }

  @Test
  fun aRoleListsItsRules() {
    val role =
      """{"metadata":{"name":"ops"},"rules":[
        {"apiGroups":[""],"resources":["pods","pods/log"],"verbs":["get","list"]},
        {"apiGroups":["","apps"],"resources":["configmaps"],"resourceNames":["settings"],"verbs":["update"]},
        {"apiGroups":["*"],"resources":["*"],"verbs":["*"]},
        {"nonResourceURLs":["/healthz","/metrics"],"verbs":["get"]},
        {"apiGroups":["batch"],"resources":["*"],"verbs":["get"]}]}"""
    // A long role is cut after a few rules: the ones that give the most lead, the rest keep their order.
    val expected =
      listOf(
        EntryEn("*", "every verb", facts = listOf("API groups" to "*")),
        EntryEn("*", "get", facts = listOf("API groups" to "batch")),
        EntryEn("pods, pods/log", "get, list"),
        EntryEn("configmaps", "update", facts = listOf("API groups" to "core, apps", "Only named" to "settings")),
        EntryEn("/healthz, /metrics", "get"),
      )
    for (kind in listOf("ClusterRole", "Role")) {
      val page = page("rbac.authorization.k8s.io", kind, role)
      assertEquals("Rules", page.listTitle)
      assertEquals(kind, expected, page.entries)
      assertEquals(emptyList<Pair<String, String>>(), page.rows)
    }
  }

  @Test
  fun aRoleMadeOfOthersSaysOfWhich() {
    val role =
      """{"metadata":{"name":"admin"},"aggregationRule":{"clusterRoleSelectors":[{"matchLabels":{"rbac.example.com/to-admin":"true"}},{"matchLabels":{"team":"ops"}}]},"rules":null}"""
    val page = page("rbac.authorization.k8s.io", "ClusterRole", role)
    assertEquals(listOf("Rules of roles with" to "rbac.example.com/to-admin=true · team=ops"), page.rows)
    assertEquals(emptyList<EntryEn>(), page.entries)
    assertEquals("No rule: it allows nothing", page.empty)
  }

  @Test
  fun aRoleMadeOfEveryOtherSaysSo() {
    fun madeOf(selectors: String) = page("rbac.authorization.k8s.io", "ClusterRole", """{"metadata":{"name":"admin"},"aggregationRule":{"clusterRoleSelectors":[$selectors]}}""").rows
    // The API server reads an empty selector as every ClusterRole.
    assertEquals(listOf("Rules of roles with" to "any label or none"), madeOf("{}"))
    assertEquals("an operator not known here is told as written", listOf("Rules of roles with" to "tier Near (ops)"), madeOf("""{"matchExpressions":[{"key":"tier","operator":"Near","values":["ops"]}]}"""))
    assertEquals(emptyList<Pair<String, String>>(), madeOf(""))
  }

  @Test
  fun aBindingOpensItsRoleAndWhoHoldsIt() {
    val role = Ref("ClusterRole", null, "edit", "rbac.authorization.k8s.io")
    val binding =
      """{"metadata":{"name":"ops","namespace":"media"},"roleRef":{"apiGroup":"rbac.authorization.k8s.io","kind":"ClusterRole","name":"edit"},"subjects":[
        {"kind":"Group","apiGroup":"rbac.authorization.k8s.io","name":"team:ops"},{"kind":"User","apiGroup":"rbac.authorization.k8s.io","name":"kim"},
        {"kind":"ServiceAccount","name":"deployer","namespace":"ci"}]}"""
    for (kind in listOf("ClusterRoleBinding", "RoleBinding")) {
      val page = page("rbac.authorization.k8s.io", kind, binding)
      assertEquals(listOf("clusterrole" to role), page.links)
      assertEquals("Given to", page.listTitle)
      assertEquals(listOf(EntryEn("team:ops", "Group"), EntryEn("kim", "User"), EntryEn("deployer", "ServiceAccount · ci", target = Ref("ServiceAccount", "ci", "deployer"))), page.entries)
    }
    val own = page("rbac.authorization.k8s.io", "RoleBinding", """{"metadata":{"name":"ops","namespace":"media"},"roleRef":{"kind":"Role","name":"reader"}}""")
    assertEquals("a Role is of the binding's namespace", listOf("role" to Ref("Role", "media", "reader", "rbac.authorization.k8s.io")), own.links)
    assertEquals("Given to nobody", own.empty)
  }

  @Test
  fun aKindOfTheSameNameInAnotherGroupHasNoPageHere() {
    val none = Json.parseToJsonElement("{}").jsonObject
    assertNull(ClusterPages.of("example.com", "Role", none))
    assertNull(ClusterPages.of("example.com", "ResourceQuota", none))
    assertNull(ClusterPages.of("example.com", "StorageClass", none))
    assertNull(ClusterPages.of("rbac.authorization.k8s.io", "Other", none))
  }
}
