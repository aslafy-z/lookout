package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import kotlinx.serialization.json.JsonObject

/** The change Lookout makes to a StorageClass. */
object StorageClassWrites {
  /** The provisioners that grow no volume, whatever their class says. */
  private val FIXED = setOf("kubernetes.io/no-provisioner", "rancher.io/local-path")

  /** The change offered for the class [obj]: null for one that lets its volumes grow already, or whose provisioner grows none. */
  fun letGrow(obj: JsonObject): LetGrow? = obj.text("metadata", "name")?.takeIf { obj.text("allowVolumeExpansion") != "true" && obj.text("provisioner") !in FIXED }?.let(::LetGrow)

  /** Lets the claims of the class [name] ask for more room, those that exist too. */
  data class LetGrow(override val name: String) : ModuleWrite {
    override val namespace
      get() = ""

    override val module: IntegrationKind?
      get() = null

    override val label
      get() = R.string.write_class_grow

    override val title
      get() = R.string.write_class_grow_title

    override val done
      get() = R.string.write_class_grow_done

    override val effect
      get() = R.string.write_class_grow_effect

    override val heldInGit
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch("/apis/storage.k8s.io/v1/storageclasses/$name", """{"allowVolumeExpansion":true}""")
  }
}
