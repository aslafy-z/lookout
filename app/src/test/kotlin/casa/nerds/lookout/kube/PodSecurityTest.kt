package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PodSecurityTest {
  private fun cause(said: String) = Replicas.cause("""Error creating: pods "web-6f9-abc" is forbidden: violates PodSecurity $said""")

  @Test
  fun aRefusalIsToldByItsLevelAndItsReasons() {
    val restricted =
      """"restricted:latest": allowPrivilegeEscalation != false (containers "web", "proxy" must set securityContext.allowPrivilegeEscalation=false), """ +
        """unrestricted capabilities (container "web" must set securityContext.capabilities.drop=["ALL"]), runAsNonRoot != true (pod or container "web" must set securityContext.runAsNonRoot=true), """ +
        """seccompProfile (pod or container "web" must set securityContext.seccompProfile.type to "RuntimeDefault" or "Localhost")"""
    assertEquals("PodSecurity restricted: allowPrivilegeEscalation != false, unrestricted capabilities, runAsNonRoot != true, seccompProfile", cause(restricted))
  }

  @Test
  fun whatSaysMoreThanItsReasonStays() {
    val baseline =
      """"baseline:v1.30": non-default capabilities (container "vpn" must not include "NET_ADMIN" in securityContext.capabilities.add), host namespaces (hostNetwork=true, hostPID=true), """ +
        """hostPath volumes (volumes "proc", "sys"), privileged (container "vpn" must not set securityContext.privileged=true)"""
    val said = """PodSecurity baseline v1.30: non-default capabilities (container "vpn" must not include "NET_ADMIN" in securityContext.capabilities.add), host namespaces (hostNetwork=true, hostPID=true), hostPath volumes (volumes "proc", "sys"), privileged"""
    assertEquals(said, cause(baseline))
    assertEquals("cut short, as an event may be", """PodSecurity baseline: host namespaces (hostNetwork=true), hostPath volumes (volumes "pr""", cause(""""baseline:latest": host namespaces (hostNetwork=true), hostPath volumes (volumes "pr"""))
    assertEquals("exceeded quota: q", Replicas.cause("""pods "web-6f9-abc" is forbidden: exceeded quota: q"""))
  }

  @Test
  fun whatIsForbiddenStaysBesideWhatIsMissing() {
    val both =
      """"restricted:latest": unrestricted capabilities (container "vpn" must set securityContext.capabilities.drop=["ALL"]; container "vpn" must not include "NET_ADMIN" in securityContext.capabilities.add), """ +
        """seccompProfile (container "vpn" must not set securityContext.seccompProfile.type to "Unconfined"), procMount (container "vpn" must not set securityContext.procMount to "Unmasked")"""
    val said =
      """PodSecurity restricted: unrestricted capabilities (container "vpn" must not include "NET_ADMIN" in securityContext.capabilities.add), """ +
        """seccompProfile (container "vpn" must not set securityContext.seccompProfile.type to "Unconfined"), procMount (container "vpn" must not set securityContext.procMount to "Unmasked")"""
    assertEquals(said, cause(both))
  }

  @Test
  fun aNamespaceTellsTheLevelsOfItsLabels() {
    fun of(vararg labels: Pair<String, String>) =
      PodSecurity.levels(Json.parseToJsonElement("""{"metadata": {"labels": {${labels.joinToString { (k, v) -> "\"pod-security.kubernetes.io/$k\": \"$v\"" }}}}}""").jsonObject)?.en()
    assertEquals("baseline · warns of restricted", of("enforce" to "baseline", "warn" to "restricted", "audit" to "restricted"))
    assertEquals("restricted v1.30", of("enforce" to "restricted", "enforce-version" to "v1.30", "warn" to "restricted", "warn-version" to "v1.30"))
    assertEquals("warns of baseline", of("warn" to "baseline", "warn-version" to "latest"))
    assertEquals("a level that asks for less warns of nothing", "restricted", of("enforce" to "restricted", "warn" to "baseline"))
    assertEquals("restricted v1.30 · warns of restricted", of("enforce" to "restricted", "enforce-version" to "v1.30", "warn" to "restricted"))
    assertEquals("the default of the API server holds", null, of())
  }
}
