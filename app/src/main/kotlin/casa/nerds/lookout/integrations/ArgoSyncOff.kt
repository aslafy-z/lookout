package casa.nerds.lookout.integrations

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonObject

/** Who turned auto-sync off, the manager [by], and the time [at] of the last change it made: that one, or a later one. Both empty when nobody did. */
data class ArgoOff(val by: String = "", val at: String = "")

/**
 * Reads the managed fields of an Application down to who turned its auto-sync off, from
 * Lookout or from the Argo CD UI, and writes that back in their shape; empty when nobody did. One
 * that Git keeps off is off on purpose. An application has long managed fields: only the two that
 * tell are read, not the whole tree.
 */
internal object ArgoSyncOff : KSerializer<ArgoOff> {
  @Serializable private class Entry(val manager: String = "", val time: String = "", val fieldsV1: Fields = Fields())

  @Serializable private class Fields(@SerialName("f:metadata") val metadata: Metadata = Metadata(), @SerialName("f:spec") val spec: Spec = Spec())

  @Serializable private class Metadata(@SerialName("f:annotations") val annotations: Annotations = Annotations())

  @Serializable private class Annotations(@SerialName("f:${ArgoWrites.AUTO_SYNC_KEPT}") val kept: JsonObject? = null)

  @Serializable private class Spec(@SerialName("f:syncPolicy") val syncPolicy: SyncPolicy = SyncPolicy())

  @Serializable private class SyncPolicy(@SerialName("f:automated") val automated: Automated = Automated())

  @Serializable private class Automated(@SerialName("f:enabled") val enabled: JsonObject? = null)

  const val LOOKOUT = "lookout"

  /** Who writes what a person asked: Lookout, and the server behind the UI and the CLI of Argo CD. */
  private val PEOPLE = setOf(LOOKOUT, "argocd-server")

  private val entries = ListSerializer(Entry.serializer())

  override val descriptor: SerialDescriptor = entries.descriptor

  override fun deserialize(decoder: Decoder): ArgoOff =
    entries.deserialize(decoder).filter { it.manager in PEOPLE && (it.fieldsV1.metadata.annotations.kept != null || it.fieldsV1.spec.syncPolicy.automated.enabled != null) }.minByOrNull { it.time }?.let { ArgoOff(it.manager, it.time) } ?: ArgoOff()

  override fun serialize(encoder: Encoder, value: ArgoOff) =
    entries.serialize(encoder, if (value.by.isEmpty()) emptyList() else listOf(Entry(value.by, value.at, Fields(spec = Spec(SyncPolicy(Automated(JsonObject(emptyMap()))))))))
}
