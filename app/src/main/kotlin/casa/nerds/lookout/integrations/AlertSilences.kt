package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.data.WriteGate
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CoroutineScope

/** The silences of the Alertmanager in use, and the requests that make one or end it. */
class AlertSilences(
  scope: CoroutineScope,
  queue: FetchQueue,
  private val gate: WriteGate,
  private val connect: suspend () -> KubeClient,
  private val found: suspend (KubeClient) -> ClusterFound,
) {
  /** Every silence the Alertmanager in use keeps, expired ones included until it forgets them. */
  val all: Resource<List<AmSilence>> =
    Resource(scope, queue) {
      val kube = connect()
      Integrations.silences(kube, alertmanager(kube))
    }

  private suspend fun alertmanager(kube: KubeClient): Integration = found(kube).active(IntegrationKind.ALERTMANAGER) ?: refuse(txt(R.string.error_no_alertmanager))

  /**
   * The request [write] is to the Alertmanager in use, sent when [send] with [proof]:
   * Alertmanager has no dry run, so the other case only builds it to be shown. Passes [gate] as
   * every write does: refused, shown or sent, on a read-only cluster.
   */
  suspend fun write(write: AlertWrite, send: Boolean, proof: Proof?): Sent =
    gate.write(dryRun = !send, proof = proof) {
      val kube = connect()
      val request = Silences.request(alertmanager(kube), write, if (write is AlertWrite.Silence && write.by == null) kube.access.user() else null)
      if (send) kube.writes.toService(request) else request
    }
}
