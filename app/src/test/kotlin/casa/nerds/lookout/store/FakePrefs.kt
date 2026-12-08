package casa.nerds.lookout.store

import android.content.SharedPreferences

/** Settings held in a map, for the stores a JVM test builds: an edit lands on apply or commit, as on a phone. */
class FakePrefs : SharedPreferences {
  val values = HashMap<String, Any?>()

  override fun getAll(): Map<String, *> = HashMap(values)

  override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

  @Suppress("UNCHECKED_CAST")
  override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = (values[key] as? Set<String>)?.toSet() ?: defValues

  override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

  override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

  override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

  override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

  override fun contains(key: String): Boolean = key in values

  override fun edit(): SharedPreferences.Editor = Editor()

  override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

  override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

  private inner class Editor : SharedPreferences.Editor {
    private val puts = HashMap<String, Any?>()
    private val removes = HashSet<String>()
    private var clear = false

    override fun putString(key: String, value: String?) = apply { puts[key] = value }

    override fun putStringSet(key: String, values: Set<String>?) = apply { puts[key] = values?.toSet() }

    override fun putInt(key: String, value: Int) = apply { puts[key] = value }

    override fun putLong(key: String, value: Long) = apply { puts[key] = value }

    override fun putFloat(key: String, value: Float) = apply { puts[key] = value }

    override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }

    override fun remove(key: String) = apply { removes += key }

    override fun clear() = apply { clear = true }

    override fun commit(): Boolean {
      apply()
      return true
    }

    override fun apply() {
      if (clear) values.clear()
      removes.forEach { values.remove(it) }
      puts.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
    }
  }
}

/** Seals by reversing the bytes behind a marker: enough to tell a sealed file from a plain one, and to refuse a file it did not seal. */
class FakeBox : SecretBox {
  override fun seal(plain: ByteArray): ByteArray = MARK + plain.reversedArray()

  override fun open(box: ByteArray): ByteArray {
    require(box.size >= MARK.size && box.copyOfRange(0, MARK.size).contentEquals(MARK)) { "not sealed by this box" }
    return box.copyOfRange(MARK.size, box.size).reversedArray()
  }

  private companion object {
    val MARK = "sealed:".toByteArray()
  }
}
