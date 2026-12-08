package casa.nerds.lookout.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals small blobs at rest and opens them again. */
interface SecretBox {
  fun seal(plain: ByteArray): ByteArray

  fun open(box: ByteArray): ByteArray
}

/**
 * Encrypts small blobs (kubeconfigs, talosconfigs) with an AES key that never leaves the
 * Android Keystore. Output layout: 4-byte IV length, IV, ciphertext with GCM tag.
 */
class KeystoreBox(private val alias: String = "lookout-credentials") : SecretBox {

  override fun seal(plain: ByteArray): ByteArray {
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    val iv = cipher.iv
    val sealed = cipher.doFinal(plain)
    return ByteBuffer.allocate(4 + iv.size + sealed.size).putInt(iv.size).put(iv).put(sealed).array()
  }

  override fun open(box: ByteArray): ByteArray {
    val buffer = ByteBuffer.wrap(box)
    val iv = ByteArray(buffer.int).also { buffer.get(it) }
    val sealed = ByteArray(buffer.remaining()).also { buffer.get(it) }
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
    return cipher.doFinal(sealed)
  }

  private fun key(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
      .apply {
        init(
          KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        )
      }
      .generateKey()
  }

  private companion object {
    const val KEYSTORE = "AndroidKeyStore"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
  }
}
