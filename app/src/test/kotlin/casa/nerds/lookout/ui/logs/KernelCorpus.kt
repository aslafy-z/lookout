package casa.nerds.lookout.ui.logs

import java.time.Instant

/**
 * A kernel log as Talos sends it (`kern:    info: [2026-12-10T08:00:01.123456Z]: text`), made up
 * from messages a node writes at boot and while it runs pods: hardware, file systems, the
 * network of pods, audit, and Talos's own lines, a few of them errors.
 */
object KernelCorpus {
  private val MESSAGES =
    listOf(
      "kern:    info:" to "Linux version 6.12.6-talos (@buildkitsandbox) (gcc (GCC) 14.2.0, GNU ld (GNU Binutils) 2.43.1) #1 SMP Tue Dec  9 08:00:00 UTC 2026",
      "kern:    info:" to "Command line: talos.platform=metal console=ttyS0 init_on_alloc=1 slab_nomerge pti=on consoleblank=0 nvme_core.io_timeout=4294967295",
      "kern:    info:" to "BIOS-e820: [mem 0x%016x-0x%016x] usable",
      "kern:    info:" to "NX (Execute Disable) protection: active",
      "kern:    info:" to "ACPI: RSDP 0x00000000000F52A0 000014 (v00 BOCHS )",
      "kern:    info:" to "percpu: Embedded 64 pages/cpu s225280 r8192 d28672 u262144",
      "kern:    info:" to "Memory: 3990012K/4193784K available (18432K kernel code, 2963K rwdata, 7212K rodata, 3604K init, 3368K bss)",
      "kern:    info:" to "rcu: Hierarchical RCU implementation.",
      "kern:    info:" to "clocksource: tsc-early: mask: 0xffffffffffffffff max_cycles: 0x2b3e459bf4c, max_idle_ns: 440795289890 ns",
      "kern:    info:" to "pci 0000:00:%02x.0: [1af4:1000] type 00 class 0x020000 conventional PCI endpoint",
      "kern:  notice:" to "random: crng init done",
      "kern:    info:" to "virtio_blk virtio2: [vda] 20971520 512-byte logical blocks (10.7 GB/10.0 GiB)",
      "kern:    info:" to "XFS (vda%d): Mounting V5 Filesystem 8c2d1a3e-4f5b-4c6d-9e7f-0a1b2c3d4e5f",
      "kern:    info:" to "XFS (vda%d): Ending clean mount",
      "kern:  notice:" to "xfs filesystem being mounted at /var supports timestamps until 2038-01-19 (0x7fffffff)",
      "kern:    info:" to "overlayfs: idmapped layers are currently not supported",
      "kern:    info:" to "Bridge firewalling registered",
      "kern:    info:" to "IPVS: Registered protocols (TCP, UDP, SCTP, AH, ESP)",
      "kern:    info:" to "cni0: port %d(veth%08x) entered blocking state",
      "kern:    info:" to "cni0: port %d(veth%08x) entered forwarding state",
      "kern:    info:" to "veth%08x: entered allmulticast mode",
      "kern:    info:" to "veth%08x: entered promiscuous mode",
      "kern:    info:" to "eth0: renamed from tmp%05x",
      "kern:    info:" to "IPv6: ADDRCONF(NETDEV_CHANGE): veth%08x: link becomes ready",
      "kern:  notice:" to "audit: type=1400 audit(1765353600.%03d:%d): apparmor=\"STATUS\" operation=\"profile_load\" profile=\"unconfined\" name=\"cri-containerd.apparmor.d\" pid=%d comm=\"apparmor_parser\"",
      "kern:    info:" to "nf_conntrack: default automatic helper assignment has been turned off for security reasons and CT-based firewall rule not found. Use the iptables CT target to attach helpers instead.",
      "kern: warning:" to "kauditd_printk_skb: %d callbacks suppressed",
      "user: warning:" to "[talos] service[kubelet](Running): Health check successful",
      "user: warning:" to "[talos] service[etcd](Running): Started task etcd (PID %d) for container etcd",
      "user: warning:" to "[talos] task startAllServices (1/1): service \"apid\" to be \"up\"",
      "user: warning:" to "[talos] controller runtime finished",
      "user: warning:" to "[talos] node watch error {\"component\": \"controller-runtime\", \"controller\": \"k8s.NodeStatusController\", \"error\": \"failed to list *v1.Node: Get \\\"https://localhost:6443/api/v1/nodes?limit=500\\\": dial tcp [::1]:6443: connect: connection refused\"}",
      "user: warning:" to "[talos] service[kubelet](Waiting): Error running Containerd(kubelet), going to restart forever: task \"kubelet\" failed: exit code 255",
      "kern:     err:" to "blk_update_request: I/O error, dev vda, sector %d op 0x1:(WRITE) flags 0x800 phys_seg 1 prio class 0",
      "kern:    info:" to "Kernel/User page tables isolation: enabled",
      "kern:    info:" to "smpboot: CPU%d: AMD EPYC Processor (family: 0x17, model: 0x31, stepping: 0x0)",
    )

  /** [count] lines, one every 37 ms from 2026-12-10 08:00 UTC. */
  fun lines(count: Int = 2_035): List<String> {
    val start = Instant.parse("2026-12-10T08:00:00Z")
    return List(count) { i ->
      val (head, text) = MESSAGES[(i * 7 + i / 5) % MESSAGES.size]
      val args = Array<Any>(text.split('%').size - 1) { n -> i * 31 + n * 4099 }
      "$head [${start.plusMillis(i * 37L)}]: ${text.format(*args)}"
    }
  }
}
