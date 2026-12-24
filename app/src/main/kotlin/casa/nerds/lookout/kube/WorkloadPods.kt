package casa.nerds.lookout.kube

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import kotlinx.coroutines.CancellationException

/** The pods a selector picks, or why they are not known: [refused], most often because the credentials may not list them. */
data class WorkloadPods(val pods: List<KubePod>?, val refused: ReadFailure?) {
  companion object {
    /**
     * The pods [list] reads, or its refusal: credentials that may read a workload but not the pods
     * of its namespace still get its page. Any other failure fails the read of the page.
     */
    suspend fun read(list: suspend () -> List<KubePod>): WorkloadPods =
      try {
        WorkloadPods(list(), null)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val failure = ReadFailure.of(e)
        if (failure.kind == FailureKind.FORBIDDEN) WorkloadPods(null, failure) else throw e
      }

    /**
     * The pods [list] reads, or their refusal, for a page whose pods are a part of it (a
     * namespace, a claim, a VPA, a monitoring operator's object). Credentials the cluster
     * refused, or none that reached it (a 401, a 403 for `system:anonymous`, a client
     * certificate refused), fail the read of the page, as on a workload's; any other failure
     * reads as none.
     */
    suspend fun readOrNone(list: suspend () -> List<KubePod>): WorkloadPods =
      try {
        read(list)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (ReadFailure.of(e).kind in CREDENTIALS) throw e
        WorkloadPods(emptyList(), null)
      }

    /**
     * The pods [list] reads, or why they were not read, for a page that says enough without them
     * (a Service, whose slices tell what answers). Credentials the cluster refused fail the read
     * of the page, as in [readOrNone].
     */
    suspend fun readOrFailure(list: suspend () -> List<KubePod>): WorkloadPods =
      try {
        WorkloadPods(list(), null)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val failure = ReadFailure.of(e)
        if (failure.kind in CREDENTIALS) throw e
        WorkloadPods(null, failure)
      }

    /** The kinds of a read whose credentials the cluster refused or never got, a client certificate refused at the handshake too. */
    private val CREDENTIALS = setOf(FailureKind.CREDENTIALS, FailureKind.SIGN_IN, FailureKind.CERTIFICATE_ENDED, FailureKind.CLIENT_REFUSED, FailureKind.IMPERSONATION, FailureKind.ACT_AS_INVALID)
  }
}
