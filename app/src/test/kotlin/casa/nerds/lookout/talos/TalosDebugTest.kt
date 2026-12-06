package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import dev.talos.api.common.Common
import dev.talos.api.machine.Debug
import dev.talos.api.machine.Image
import dev.talos.api.machine.Image.ImageServicePullLayerProgress.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosDebugTest {

  private val run = TalosDebugRun("10.5.0.3", "busybox:stable", DebugProfile.PRIVILEGED, listOf("sh", "-l"))

  private fun layer(id: String, status: Status, offset: Long, total: Long): Image.ImageServicePullResponse =
    Image.ImageServicePullResponse.newBuilder()
      .setPullProgress(Image.ImageServicePullProgress.newBuilder().setLayerId(id).setProgress(Image.ImageServicePullLayerProgress.newBuilder().setStatus(status).setOffset(offset).setTotal(total)))
      .build()

  @Test
  fun theSpecNamesTalosOwnContainerdTheImageTheArgumentsTheProfileAndATerminal() {
    val request = TalosDebug.spec(run, "docker.io/library/busybox:stable")
    assertEquals(Debug.DebugContainerRunRequest.RequestCase.SPEC, request.requestCase)
    val spec = request.spec
    assertEquals(Common.ContainerDriver.CONTAINERD, spec.containerd.driver)
    assertEquals(Common.ContainerdNamespace.NS_SYSTEM, spec.containerd.namespace)
    assertEquals("docker.io/library/busybox:stable", spec.imageName)
    assertEquals(listOf("sh", "-l"), spec.argsList)
    assertEquals(mapOf("TERM" to "xterm-256color"), spec.envMap)
    assertEquals(Debug.DebugContainerRunRequestSpec.Profile.PROFILE_PRIVILEGED, spec.profile)
    assertTrue(spec.tty)
  }

  @Test
  fun theHostProfileIsSentAsSuchAndStartsOnANixImageWithNoArgument() {
    val host = TalosDebugRun(null, DebugProfile.HOST_NS.image, DebugProfile.HOST_NS, DebugProfile.HOST_NS.args)
    val spec = TalosDebug.spec(host, host.image).spec
    assertEquals(Debug.DebugContainerRunRequestSpec.Profile.PROFILE_HOST_NS, spec.profile)
    assertEquals(0, spec.argsCount)
    assertEquals("docker.io/nixos/nix:latest", spec.imageName)
    assertEquals("busybox:stable", DebugProfile.PRIVILEGED.image)
    assertEquals(listOf("sh"), DebugProfile.PRIVILEGED.args)
  }

  @Test
  fun thePullGoesToTheSameContainerdAsTheRun() {
    val pull = TalosDebug.pull("busybox:stable")
    assertEquals("busybox:stable", pull.imageRef)
    assertEquals(TalosDebug.spec(run, "x").spec.containerd, pull.containerd)
  }

  @Test
  fun whatIsTypedAndTheSizeOfTheScreenAreMessagesOfTheirOwn() {
    val typed = TalosDebug.stdin(byteArrayOf(0x03))
    assertEquals(Debug.DebugContainerRunRequest.RequestCase.STDIN_DATA, typed.requestCase)
    assertEquals(listOf<Byte>(0x03), typed.stdinData.toByteArray().toList())
    val size = TalosDebug.resize(columns = 56, rows = 27)
    assertEquals(Debug.DebugContainerRunRequest.RequestCase.TERM_RESIZE, size.requestCase)
    assertEquals(56, size.termResize.width)
    assertEquals(27, size.termResize.height)
  }

  @Test
  fun typedArgumentsAreSplitOnSpaces() {
    assertEquals(listOf("sh", "-c", "id"), TalosDebug.args("  sh  -c id "))
    assertEquals(emptyList<String>(), TalosDebug.args("   "))
  }

  @Test
  fun whatIsShownBeforeTheUnlockNamesBothCallsAndEveryField() {
    assertEquals(
      """
      node: 10.5.0.3
      machine.ImageService/Pull
        containerd: CONTAINERD / NS_SYSTEM
        image_ref: busybox:stable
      machine.DebugService/ContainerRun
        containerd: CONTAINERD / NS_SYSTEM
        image_name: as the pull names it
        args: ["sh", "-l"]
        env: TERM=xterm-256color
        profile: PROFILE_PRIVILEGED
        tty: true
      """
        .trimIndent(),
      TalosDebug.shown(run).en(),
    )
    assertFalse(TalosDebug.shown(run.copy(node = null)).en().contains("node:"))
    assertTrue(TalosDebug.shown(run.copy(args = emptyList())).en().contains("args: []"))
  }

  @Test
  fun aRefusalNamesTheRoleAndAMissingImageSaysSo() {
    assertEquals("The Talos API refused: a debug shell needs a talosconfig with the os:admin role", TalosDebug.failure(GrpcException(7, "rpc error: code = PermissionDenied desc = not authorized")).en())
    assertEquals("The machine did not find the image: image busybox:stable not found: not found", TalosDebug.failure(GrpcException(5, "rpc error: code = NotFound desc = image busybox:stable not found: not found")).en())
    assertEquals("This version of Talos does not have this call", TalosDebug.failure(GrpcException(12, "unknown service machine.DebugService")).en())
    assertEquals("The machine answered: failed to create task: no runtime", TalosDebug.failure(GrpcException(2, "failed to create task: no runtime")).en())
    val long = "failed to pull image: " + "x".repeat(300) + ": lookup registry-1.docker.io: server misbehaving"
    val shown = TalosDebug.failure(GrpcException(2, long)).en()
    assertTrue(shown.startsWith("The machine answered: failed to pull image: "))
    assertTrue(shown.endsWith("lookup registry-1.docker.io: server misbehaving"))
    assertTrue(shown.length < 280)
    assertEquals("Add a talosconfig for this cluster in Settings, Talos", TalosDebug.failure(IllegalStateException("Add a talosconfig for this cluster in Settings, Talos")).en())
  }

  @Test
  fun aPullFoldsItsLayersIntoWhatIsReadyAndHowManyBytesCame() {
    var state = PullState()
    assertEquals(0, state.layers.size)
    assertNull(state.name)
    state = state.fold(layer("a", Status.DOWNLOADING, 10, 100))
    state = state.fold(layer("b", Status.ALREADY_EXISTS, 0, 0))
    assertEquals(1, state.ready)
    assertEquals(10, state.bytes)
    assertEquals(100, state.total)
    state = state.fold(layer("a", Status.DOWNLOADING, 60, 100))
    assertEquals(60, state.bytes)
    state = state.fold(layer("a", Status.EXTRACTING, 0, 100))
    assertEquals(100, state.bytes)
    assertEquals(1, state.ready)
    state = state.fold(layer("a", Status.EXTRACT_COMPLETE, 0, 100))
    assertEquals(2, state.ready)
    assertEquals(2, state.layers.size)
    state = state.fold(Image.ImageServicePullResponse.newBuilder().setName("docker.io/library/busybox:stable").build())
    assertEquals("docker.io/library/busybox:stable", state.name)
    assertEquals(2, state.layers.size)
  }
}
