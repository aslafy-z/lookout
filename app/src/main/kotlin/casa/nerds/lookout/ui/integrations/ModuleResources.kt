package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.serialization.json.JsonObject

/**
 * The Resources tab of the objects of an integration that name what they are made of: the page of
 * an object asks [ModuleResources.of] and draws what it gives, whichever integration that is.
 */
interface ModuleResources {
  /** Whether [obj], a [kind] of [group], names what it is made of. */
  fun has(group: String, kind: String, obj: JsonObject): Boolean

  /** Whether the tab also lists what the object owns through ownerReferences, which the page then reads. */
  val withOwned: Boolean

  /** What [obj] of [key] is made of, with [owned] when [withOwned]; null while it is read, or when it names nothing. */
  @Composable fun resources(key: ObjectKey, uid: String, obj: JsonObject, owned: Managed?): Managed?

  /** The reads [resources] makes for the same object, which a pull on its page asks again. */
  @Composable fun reads(key: ObjectKey, uid: String, obj: JsonObject): List<Resource<*>>

  companion object {
    private val all = listOf(FluxResources, CrossplaneResources)

    /** What fills the Resources tab of [obj], a [kind] of [group]; null for an object that names nothing. */
    fun of(group: String, kind: String, obj: JsonObject): MadeOf? = all.firstOrNull { it.has(group, kind, obj) }?.let { MadeOf(obj, it) }
  }
}

/** An object as read that names what it is made of, and the [module] that reads it. */
data class MadeOf(val obj: JsonObject, val module: ModuleResources)
