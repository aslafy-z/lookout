package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The messages below are what a Talos 1.14 machine and grpc-go answer. */
class TalosCallTest {

  @Test
  fun aRefusalNamesTheRole() {
    assertEquals("The Talos API refused: the role of this talosconfig may not read this", grpcFailure(7, "not authorized").en())
  }

  @Test
  fun aCallTheServerDoesNotHaveIsAboutTheVersion() {
    val old = "This version of Talos does not have this call"
    assertEquals(old, grpcFailure(12, "unknown method Netstat for service machine.MachineService").en())
    assertEquals(old, grpcFailure(12, "unknown service cosi.resource.State").en())
    assertEquals(old, grpcFailure(12, "method Watch not implemented").en())
    assertEquals(old, grpcFailure(12, "status 12").en())
    assertEquals(old, grpcFailure(12, "").en())
  }

  @Test
  fun aReasonTheMachineGaveForUnimplementedIsShown() {
    assertEquals("Talos API: member list is only available on control plane nodes", grpcFailure(12, "member list is only available on control plane nodes").en())
  }

  @Test
  fun anyOtherFailureKeepsTheServersLastWords() {
    assertEquals("Talos API: lstat /nope: no such file or directory", grpcFailure(2, "rpc error: code = Unknown desc = lstat /nope: no such file or directory").en())
    assertEquals("Talos API: unreachable", grpcFailure(14, "").en())
  }

  @Test
  fun talosCallTurnsAGrpcFailureIntoThoseWords() = runTest {
    val failure = runCatching { talosCall<Unit> { throw GrpcException(12, "member list is only available on control plane nodes") } }.exceptionOrNull()
    assertEquals("Talos API: member list is only available on control plane nodes", failure?.en())
  }
}
