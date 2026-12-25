package casa.nerds.lookout.page

import casa.nerds.lookout.text.Txt

/**
 * What went wrong, out of a message that starts with the steps its controller went through. The kubelet,
 * cert-manager, Crossplane and Helm write those first and the cause last, past the lines a card or a row shows.
 * Only wrapping they are known to write is left out, and never all of a message.
 */
object Causes {
  /** The cause [message] ends on, without a long value the API server refused and repeats before it says why; [message] itself when nothing known wraps it. */
  fun of(message: String): String {
    val lead = LEAD.matchAt(message, 0)?.value.orEmpty()
    val said = message.removePrefix(lead).trim()
    val cause = unwrap(said, WRAPPERS)
    return (if (cause == said) message else lead + cause.replace(TAIL, "")).replace(VALUE) { if (it.groupValues[1].length < LONG) it.value else "Invalid value: {…}: " }
  }

  /** [text] with each part the cluster wrote cut to its cause; Lookout's own words stay. */
  fun of(text: Txt): Txt =
    when (text) {
      is Txt.Raw -> Txt.Raw(of(text.value))
      is Txt.Join -> Txt.Join(text.parts.map(::of), text.separator)
      is Txt.Res, is Txt.Plural -> text
    }

  /** [message] without the [wrappers] it starts with, one after the other, as long as something follows them. */
  fun unwrap(message: String, wrappers: List<Regex>): String {
    var m = message
    while (true) {
      val end = wrappers.firstNotNullOfOrNull { it.matchAt(m, 0) }?.range?.last ?: return m
      val rest = m.substring(end + 1)
      if (rest.isBlank()) return m
      m = rest
    }
  }

  /** What stays before the cause: what joins a message to Lookout's words ("Expires in 2 d: ..."), and the reason of an event that says what was being done. */
  private val LEAD = Regex("""(: )?((FailedCreatePodSandBox|FailedMount|FailedAttachVolume|FailedMapVolume|ProvisioningFailed): )?""")

  /** What comes before the cause, each ending where the next one starts. */
  private val WRAPPERS =
    listOf(
        // The kubelet and what it calls: the sandbox of a pod, its network, a volume, the driver of either.
        """Failed to create pod sandbox:\s*""",
        """failed to setup network for sandbox "[^"]*":\s*""",
        """failed to create pod network sandbox \S+:\s*""",
        """error adding pod \S+ to CNI network "[^"]*":\s*""",
        """(Attach|Mount|Map)Volume\.\w+ failed for volume "[^"]*"\s*:\s*""",
        """[Ff]ailed to provision volume with StorageClass "[^"]*":\s*""",
        """Volume provisioning failed with infeasible error\. Retries will be delayed\.\s*""",
        """rpc error: code = \w+ desc =\s*""",
        // cert-manager: the request, the order it waits for, the state of that order.
        """The certificate request has failed to complete and will be retried:\s*""",
        """Failed to wait for order resource "[^"]*" to become ready:\s*""",
        """order is in "[^"]*" state:\s*""",
        // Crossplane: its reason, the step of its reconciler, the diagnostics of the provider, the call it made.
        """ReconcileError:\s*""",
        """(async )?(connect|observe|create|update|delete|apply|refresh|plan|destroy) failed:\s*""",
        """failed to (observe|create|update|delete) the resource:\s*""",
        // The diagnostics come as {severity text path}: a warning (1) before the first error (0) is not the cause.
        """\[(\{[1-9][\s\S]*?(?=\{0 ))?\{\d+\s+""",
        """error sending [A-Z]+ request to \S+:\s+""",
        // The autoscaler controller: the reason of its condition, what it was computing, the call it made.
        """(FailedGet\w*|FailedUpdateScale|FailedComputeMetricsReplicas):\s*""",
        """the HPA (controller )?was unable to (compute the replica count|get the target's current scale|update the target scale):\s*""",
        """failed to get [^:]*\b(utilization|usage|metric|metric value)\b[^:]*:\s*""",
        // Helm: the release, and the object it was at, which the API server names again. Flux writes the same before the words of Helm.
        """Helm (install|upgrade) failed for release \S+( with chart \S+)?:\s*""",
        """(Release|Upgrade|Rollback) "[^"]*" failed:\s*""",
        """server-side apply failed for object \S+ \S+ Kind=\S+:\s*""",
        """cannot patch "[^"]*" with kind \S+:\s*""",
      )
      .map(::Regex)

  /** An object the API server refused, as JSON or as Go prints it. */
  private val VALUE = Regex("""Invalid value: ([\w.]*\{[\s\S]*?\}): """)

  /** The length from which such a value hides what is said after it: more than half a line of a phone. */
  private const val LONG = 40

  /** What closes the diagnostics of a Crossplane provider: no path, and the end of their list. */
  private val TAIL = Regex("""\s*\[\]\}\]$""")
}
