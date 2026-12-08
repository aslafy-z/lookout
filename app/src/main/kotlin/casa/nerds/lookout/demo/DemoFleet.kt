package casa.nerds.lookout.demo

import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Made-up nodes that turn the demo cluster into a large one, for the screenshots and the
 * measures of the Machines tab at scale (`dev/screenshots/shots.py`, `docs/development.md`).
 * They are workers of five pools, named by the label Karpenter writes, spread over the demo's
 * three zones, and the same at every run: a few are not ready, cordoned or under pressure, by
 * their place in their pool. Nothing of them is read from a machine.
 */
object DemoFleet {

  /** A pool: its name, its share of the nodes in sixtieths, its instance type and the cores and GiB of it. */
  private class Pool(val name: String, val share: Int, val type: String, val cores: Int, val gib: Int)

  private val POOLS =
    listOf(
      Pool("general", 25, "std-8", 8, 32),
      Pool("batch", 18, "cpu-16", 16, 32),
      Pool("storage", 11, "disk-8", 8, 64),
      Pool("gpu", 4, "gpu-12", 12, 96),
      Pool("ingress", 2, "std-4", 4, 8),
    )
  private const val SHARES = 60

  private val ZONES = listOf("rack-a", "rack-b", "rack-c")

  /** The letters Kubernetes draws the end of a generated name from. */
  private const val LETTERS = "bcdfghjklmnpqrstvwxz2456789"

  /**
   * [count] nodes as the API server lists them, their times as of [at]. In `batch` the third
   * and the fourth are not ready, in `general` the second is cordoned, and in `storage` the
   * first is under disk pressure, as far as the pools hold that many.
   */
  fun nodes(count: Int, at: Instant): List<JsonObject> {
    val sizes = POOLS.map { count * it.share / SHARES }.toMutableList()
    // What the shares round away goes to the first pool.
    sizes[0] += count - sizes.sum()
    var serial = 0
    return POOLS.flatMapIndexed { p, pool ->
      (0 until sizes[p]).map { i ->
        serial++
        node(
          pool,
          name = pool.name + "-" + suffix(serial),
          zone = ZONES[i % ZONES.size],
          address = "10.7.${8 + serial / 250}.${1 + serial % 250}",
          at = at,
          ready = !(pool.name == "batch" && i in 2..3),
          cordoned = pool.name == "general" && i == 1,
          diskPressure = pool.name == "storage" && i == 0,
        )
      }
    }
  }

  /** Five letters that are the same at every run for the same [serial]. */
  private fun suffix(serial: Int): String {
    var seed = serial * 2_654_435_761L
    return buildString {
      repeat(5) {
        seed = seed * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L
        append(LETTERS[((seed ushr 33) % LETTERS.length).toInt()])
      }
    }
  }

  private fun node(pool: Pool, name: String, zone: String, address: String, at: Instant, ready: Boolean, cordoned: Boolean, diskPressure: Boolean): JsonObject = buildJsonObject {
    put("apiVersion", "v1")
    put("kind", "Node")
    putJsonObject("metadata") {
      put("name", name)
      put("uid", "demo-fleet-$name")
      put("resourceVersion", "1")
      put("creationTimestamp", at.minusSeconds(DAY * 9).toString())
      putJsonObject("labels") {
        put("kubernetes.io/arch", "amd64")
        put("kubernetes.io/hostname", name)
        put("kubernetes.io/os", "linux")
        put("karpenter.sh/nodepool", pool.name)
        put("node.kubernetes.io/instance-type", pool.type)
        put("topology.kubernetes.io/zone", zone)
      }
    }
    putJsonObject("spec") {
      if (cordoned) {
        put("unschedulable", true)
        putJsonArray("taints") {
          add(buildJsonObject {
            put("key", "node.kubernetes.io/unschedulable")
            put("effect", "NoSchedule")
            put("timeAdded", at.minusSeconds(HOUR * 2).toString())
          })
        }
      }
    }
    putJsonObject("status") {
      put("addresses", buildJsonArray {
        add(buildJsonObject { put("type", "InternalIP"); put("address", address) })
        add(buildJsonObject { put("type", "Hostname"); put("address", name) })
      })
      val resources = buildJsonObject {
        put("cpu", pool.cores.toString())
        put("memory", "${pool.gib}Gi")
        put("pods", "110")
      }
      put("allocatable", resources)
      put("capacity", resources)
      putJsonArray("conditions") {
        add(condition("MemoryPressure", false, at.minusSeconds(DAY * 9), "KubeletHasSufficientMemory", "kubelet has sufficient memory available"))
        add(
          if (diskPressure) condition("DiskPressure", true, at.minusSeconds(HOUR * 3), "KubeletHasDiskPressure", "kubelet has disk pressure")
          else condition("DiskPressure", false, at.minusSeconds(DAY * 9), "KubeletHasNoDiskPressure", "kubelet has no disk pressure")
        )
        add(condition("PIDPressure", false, at.minusSeconds(DAY * 9), "KubeletHasSufficientPID", "kubelet has sufficient PID available"))
        add(
          if (ready) condition("Ready", true, at.minusSeconds(DAY * 9), "KubeletReady", "kubelet is posting ready status")
          else condition("Ready", null, at.minusSeconds(HOUR * 5), "NodeStatusUnknown", "Kubelet stopped posting node status.")
        )
      }
      putJsonObject("nodeInfo") {
        put("architecture", "amd64")
        put("operatingSystem", "linux")
        put("osImage", "Demo Linux 12")
        put("kernelVersion", "6.18.0-demo")
        put("containerRuntimeVersion", "containerd://2.3.7")
        put("kubeletVersion", "v1.37.1")
      }
    }
  }

  /** A condition as the kubelet writes it; a [status] of null is Unknown, as the node controller writes for a kubelet that went silent. */
  private fun condition(type: String, status: Boolean?, since: Instant, reason: String, message: String): JsonObject = buildJsonObject {
    put("type", type)
    put("status", when (status) { true -> "True"; false -> "False"; null -> "Unknown" })
    put("lastTransitionTime", since.toString())
    put("lastHeartbeatTime", since.toString())
    put("reason", reason)
    put("message", message)
  }

  private const val HOUR = 3600L
  private const val DAY = 24 * HOUR
}
