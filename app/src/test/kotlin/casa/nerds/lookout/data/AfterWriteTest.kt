package casa.nerds.lookout.data

import casa.nerds.lookout.data.AfterWrite.Shared
import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.integrations.CloudNativePgWrites
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.ReaderRestart
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.WriteAction
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AfterWriteTest {
  @Test
  fun whatIsDoneToANodeMakesTheNodeListStale() {
    assertEquals(setOf(Shared.NODES), AfterWrite.of(WriteAction.Cordon("worker-1", cordon = true)))
    assertEquals(setOf(Shared.NODES, Shared.PODS), AfterWrite.of(WriteAction.Delete("/api/v1/nodes/worker-1", "Node", null, "", "worker-1", "uid")))
  }

  @Test
  fun whatTakesAPodAwayMakesThePodListStale() {
    assertEquals(setOf(Shared.PODS), AfterWrite.of(WriteAction.Evict("media", "web-1", "uid")))
    assertEquals(setOf(Shared.PODS), AfterWrite.of(WriteAction.Delete("/api/v1/namespaces/media/pods/web-1", "Pod", "", "media", "web-1", "uid")))
    assertEquals(setOf(Shared.PODS), AfterWrite.of(WriteAction.DeleteNodeShell("kube-system", "lookout-shell-1")))
  }

  @Test
  fun whatMakesPodsAgainMakesThePodsAndTheWorkloadsStale() {
    val both = setOf(Shared.PODS, Shared.WORKLOADS)
    assertEquals(both, AfterWrite.of(WriteAction.Restart("Deployment", "media", "web")))
    assertEquals(both, AfterWrite.of(ReaderRestart("media", "login", listOf(WorkloadRef("Deployment", "media", "web")))))
    assertEquals(both, AfterWrite.of(WriteAction.Scale("Deployment", "media", "web", 0, 2)))
    assertEquals(both, AfterWrite.of(WriteAction.Delete("/apis/apps/v1/namespaces/media/deployments/web", "Deployment", "apps", "media", "web", "uid")))
    assertEquals(both, AfterWrite.of(yaml("/apis/apps/v1/namespaces/media/statefulsets/db")))
    assertEquals(setOf(Shared.PODS, Shared.JOBS), AfterWrite.of(WriteAction.RunCronJob("media", "backup", "backup-manual-1")))
  }

  @Test
  fun aCronJobTakesItsRunsAlong() {
    assertEquals(setOf(Shared.CRON_JOBS, Shared.JOBS), AfterWrite.of(WriteAction.Delete("/apis/batch/v1/namespaces/media/cronjobs/backup", "CronJob", "batch", "media", "backup", "uid")))
    assertEquals(setOf(Shared.CRON_JOBS), AfterWrite.of(WriteAction.CronSuspend("media", "backup", suspend = true)))
  }

  @Test
  fun aChangeOfAnIntegrationThatMovesPodsMakesThePodListStale() {
    assertEquals(setOf(Shared.PODS), AfterWrite.of(CloudNativePgWrites.Restart("/apis/postgresql.cnpg.io/v1/namespaces/media/clusters/db", "media", "db")))
    assertEquals(emptySet<Shared>(), AfterWrite.of(ArgoWrites.Refresh("argocd", "media", hard = false)))
  }

  @Test
  fun aChangeOfAnIntegrationMakesItsReadStale() {
    assertEquals(IntegrationKind.ARGO_CD, AfterWrite.module(ArgoWrites.Refresh("argocd", "media", hard = false)))
    assertEquals(IntegrationKind.ARGO_CD, AfterWrite.module(yaml("/apis/argoproj.io/v1alpha1/namespaces/argocd/applications/media")))
    assertEquals("they share their group", IntegrationKind.ARGO_ROLLOUTS, AfterWrite.module(yaml("/apis/argoproj.io/v1alpha1/namespaces/media/rollouts/web")))
    assertEquals(IntegrationKind.CERT_MANAGER, AfterWrite.module(WriteAction.Delete("/apis/cert-manager.io/v1/namespaces/media/certificates/web", "Certificate", "cert-manager.io", "media", "web", "uid")))
    assertEquals(null, AfterWrite.module(yaml("/apis/apps/v1/namespaces/media/deployments/web")))
    assertEquals(null, AfterWrite.module(yaml("/api/v1/namespaces/media/configmaps/web")))
  }

  @Test
  fun aChangeOfWhatNowWatchesMakesItsListStale() {
    val delete = { path: String, kind: String -> WriteAction.Delete(path, kind, path.split('/')[2], "", "web", "uid") }
    assertEquals(ClusterWatch.AUTOSCALERS, AfterWrite.watch(WriteAction.AutoscalerRange("media", "web", 1, 3, 2, 5)))
    assertEquals(ClusterWatch.AUTOSCALERS, AfterWrite.watch(yaml("/apis/autoscaling/v2/namespaces/media/horizontalpodautoscalers/web")))
    assertEquals(ClusterWatch.RUNS, AfterWrite.watch(WriteAction.CronSuspend("media", "backup", suspend = true)))
    assertEquals(ClusterWatch.RUNS, AfterWrite.watch(yaml("/apis/batch/v1/namespaces/media/cronjobs/backup")))
    assertEquals(ClusterWatch.APIS, AfterWrite.watch(delete("/apis/apiregistration.k8s.io/v1/apiservices/v1.example.com", "APIService")))
    assertEquals(ClusterWatch.REQUESTS, AfterWrite.watch(delete("/apis/certificates.k8s.io/v1/certificatesigningrequests/csr-1", "CertificateSigningRequest")))
    assertEquals(ClusterWatch.NAMESPACES, AfterWrite.watch(yaml("/api/v1/namespaces/media")))
    assertEquals(null, AfterWrite.watch(yaml("/api/v1/namespaces/media/configmaps/web")))
    assertEquals(null, AfterWrite.watch(WriteAction.Restart("Deployment", "media", "web")))
  }

  @Test
  fun aChangedClaimOrWebhookIsReadAgain() {
    assertEquals(setOf(Shared.CLAIMS), AfterWrite.of(yaml("/api/v1/namespaces/media/persistentvolumeclaims/data")))
    for (kind in listOf("validatingwebhookconfigurations", "mutatingwebhookconfigurations")) {
      assertEquals(setOf(Shared.ADMISSION), AfterWrite.of(yaml("/apis/admissionregistration.k8s.io/v1/$kind/policy")))
    }
  }

  @Test
  fun anythingElseLeavesTheSharedListsAlone() {
    assertEquals(emptySet<Shared>(), AfterWrite.of(yaml("/api/v1/namespaces/media/configmaps/web")))
    assertEquals(emptySet<Shared>(), AfterWrite.of(yaml("/api/v1/namespaces/media/pods/web-1")))
    // A Pod of another group is not the core Pod.
    assertEquals(emptySet<Shared>(), AfterWrite.of(WriteAction.Delete("/apis/example.com/v1/namespaces/media/pods/web", "Pod", "example.com", "media", "web", "uid")))
  }

  private fun yaml(path: String) = WriteAction.EditYaml(path, "media", "web", JsonObject(emptyMap()), JsonObject(emptyMap()))
}
