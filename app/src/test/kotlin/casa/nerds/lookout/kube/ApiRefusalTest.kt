package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiRefusalTest {
  private val who = "User \"system:serviceaccount:shop:web\""

  @Test
  fun aRefusalOfTheApiServerIsToldInAFewWords() {
    assertEquals(
      "Its account web may not list pods in shop",
      ApiRefusal.words("E1225 10:02:11.000000 1 reflector.go:147] failed to list *v1.Pod: pods is forbidden: $who cannot list resource \"pods\" in API group \"\" in the namespace \"shop\"")?.en(),
    )
    assertEquals("Its account web may not watch deployments.apps cluster-wide", ApiRefusal.words("$who cannot watch resource \"deployments\" in API group \"apps\" at the cluster scope")?.en())
    assertEquals("Its account web may not get /metrics", ApiRefusal.words("forbidden: $who cannot get path \"/metrics\"")?.en())
  }

  @Test
  fun theQuotesOfALogInJsonAreEscaped() {
    val line = """{"level":"fatal","error":"leases.coordination.k8s.io \"lock\" is forbidden: User \"system:serviceaccount:shop:web\" cannot get resource \"leases\" in API group \"coordination.k8s.io\" in the namespace \"shop\""}"""
    assertEquals("Its account web may not get leases.coordination.k8s.io in shop", ApiRefusal.words(line)?.en())
    assertEquals("what stops the pod is told the same", "Its account web may not get leases.coordination.k8s.io in shop", PodTrouble.logged(line).en())
  }

  @Test
  fun anyOtherLineIsLeftAsItIs() {
    assertNull(ApiRefusal.words("403 Forbidden"))
    assertNull("someone else than an account of the cluster", ApiRefusal.words("User \"ada\" cannot list resource \"pods\" in API group \"\" in the namespace \"shop\""))
    assertEquals("403 Forbidden", PodTrouble.logged("403 Forbidden").en())
  }
}
