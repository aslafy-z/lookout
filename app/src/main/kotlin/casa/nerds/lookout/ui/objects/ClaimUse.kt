package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.tone
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.ClaimFill
import casa.nerds.lookout.kube.VolumeUse
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.util.Locale
import kotlinx.serialization.json.JsonObject

/** The read of the claims' fill of the cluster in use, shared with Now; null without a cluster. */
@Composable
internal fun rememberVolumeUse(): Resource<VolumeUse>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  return app.data(cluster).volumeUse
}

/**
 * What gives a claim more room: [open] its size form, null while the cluster takes no change, or
 * the page of what asks for its size ([on], as "Cluster pg-main"). [blocked] says why no size
 * would do, and [on] is then what refuses it. While it is [growing], the form takes back a size
 * its storage cannot give.
 */
internal class Grow(val on: String?, val blocked: Txt?, val growing: Boolean = false, val open: (() -> Unit)?)

/** What the claim [obj] uses of its volume, in one line; nothing while that is not known, or for a volume that shares the disk of its node. */
@Composable
internal fun ClaimUsed(obj: JsonObject) {
  val use = rememberVolumeUse()?.collectOnPage()?.value?.value
  val fill = use?.of(obj.text("metadata", "namespace").orEmpty(), obj.text("metadata", "name").orEmpty())?.takeIf { !it.shared } ?: return
  Text(
    stringResource(R.string.machine_used_of, bytes(fill.usedBytes.toDouble()), bytes(fill.capacityBytes.toDouble())),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

/**
 * How full the volume of the claim [claim] of [namespace] is, as the kubelet measures it: a bar
 * and what is used of what, the inodes where the filesystem counts them, and which node and pod
 * it was measured through. While it is not measured it says why in one gray line: the
 * credentials may not read the kubelets, or a kubelet did not answer, or the volume type has no
 * stats; a read that failed whole says why in the words of [casa.nerds.lookout.data.ReadFailure].
 * Nothing shows for a claim no pod [mounted], or before the first answer. One that fills or
 * grows shows [grow] under its bar.
 */
@Composable
internal fun ClaimUse(namespace: String, claim: String, mounted: Boolean, read: Resource<VolumeUse>, grow: Grow?, seeAccess: (() -> Unit)? = null) {
  val loaded: Loaded<VolumeUse> = read.collectOnPage().value
  val use = loaded.value
  val fill = use?.of(namespace, claim)
  val line =
    when {
      fill != null -> null
      !mounted -> return
      use == null && loaded.error != null -> return ClaimUseFailed(loaded.error, seeAccess) { read.refresh(Priority.USER) }
      use == null -> return
      use.refused -> stringResource(R.string.claim_use_refused)
      use.unread.isNotEmpty() -> stringResource(R.string.claim_use_unread, use.unread.joinToString())
      else -> stringResource(R.string.claim_use_none)
    }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    SectionTitle(stringResource(R.string.claim_use))
    if (fill == null) {
      Text(line.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      Fill(fill)
      grow?.takeIf { !fill.shared && (it.growing || fill.percent >= Attention.VOLUME_WARN || (fill.inodePercent ?: 0.0) >= Attention.VOLUME_FULL) }?.let { More(it) }
    }
  }
}

@Composable
private fun ClaimUseFailed(failure: ReadFailure, seeAccess: (() -> Unit)?, onRetry: () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    SectionTitle(stringResource(R.string.claim_use))
    ReadFailed(stringResource(R.string.claim_use_failed, failure.line()), tone = failure.kind.tone(), seeAccess = seeAccess, onRetry = onRetry)
  }
}

@Composable
private fun Fill(fill: ClaimFill) {
  Selectable {
    Column {
      Text(whole(fill.percent), fontFamily = Mono, style = MaterialTheme.typography.bodyLarge)
      Text(stringResource(R.string.machine_used_of, bytes(fill.usedBytes.toDouble()), bytes(fill.capacityBytes.toDouble())), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
  val inodes = fill.inodePercent
  // The bar says what the glyph under it says: red where Now lists the claim as red.
  val full = !fill.shared && (fill.percent >= Attention.VOLUME_FULL || (inodes ?: 0.0) >= Attention.VOLUME_FULL)
  ProgressBar({ (fill.percent / 100).toFloat() }, warnFrom = USAGE_WARN, failing = full)
  if (inodes != null) {
    Selectable { Text(stringResource(R.string.claim_use_inodes, whole(inodes), count(fill.inodesUsed!!), count(fill.inodes!!)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
  if (full) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      HealthGlyph(Health.FAIL, size = 10.dp)
      Text(stringResource(R.string.claim_use_full), style = MaterialTheme.typography.bodySmall)
    }
  }
  if (fill.shared) Text(stringResource(R.string.claim_use_shared), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  Text(measuredBy(fill).text(), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
}

/** Where [fill] was measured. */
internal fun measuredBy(fill: ClaimFill): Txt = if (fill.store != null) txt(R.string.claim_use_source_store, fill.store) else txt(R.string.claim_use_source, fill.node, fill.pod)

@Composable
private fun More(grow: Grow) {
  grow.blocked?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  if (grow.blocked != null && grow.on == null) return
  OutlinedButton(onClick = { grow.open?.invoke() }, enabled = grow.open != null, modifier = Modifier.heightIn(min = 48.dp)) {
    Text(
      when {
        grow.on != null -> stringResource(if (grow.blocked != null) R.string.owner_open else R.string.claim_use_grow_on, grow.on)
        else -> stringResource(if (grow.growing) R.string.claim_use_grow_other else R.string.claim_use_grow)
      }
    )
  }
}

/** A share in whole percent, cut down as Now cuts it, so both say the same number. */
private fun whole(percent: Double): String = "${percent.toInt()} %"

private fun count(n: Long): String = String.format(Locale.ROOT, "%,d", n)
