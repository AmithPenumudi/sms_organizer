package app.smsorganizer.core.database

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The key-encryption key in the Android Keystore (`04-data-storage.md` §4):
 * AES-256-GCM, no user authentication -- receivers must work while the phone is
 * locked -- and StrongBox where the phone has one.
 *
 * Creates the key if the alias is empty. That is also what makes a lost key
 * recoverable: a fresh key cannot open the old file, which [KeyManager] reads
 * as "recreate".
 *
 * Device-only: the Keystore does not exist on a JVM (docs/07 §7.2, row 2.1-a).
 */
internal class KeystoreSecretKey(
    private val alias: String = KEY_ALIAS,
) {
    @Synchronized
    fun get(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return generate(strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec =
            KeyGenParameterSpec
                .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(KEY_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .apply {
                    if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        setIsStrongBoxBacked(true)
                    }
                }.build()
        return try {
            KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
                .apply { init(spec) }
                .generateKey()
        } catch (
            @Suppress("SwallowedException") unavailable: ProviderException,
        ) {
            // `StrongBoxUnavailableException` is a `ProviderException`, and is
            // expected on most phones, which have no StrongBox. It is named by
            // its parent because the subclass is API 28 and this app's floor is
            // 26: a catch of a class the runtime lacks fails verification. Asked
            // for once; a second failure, or one that never asked for StrongBox,
            // is a real one and is thrown.
            if (!strongBox) throw unavailable
            generate(strongBox = false)
        }
    }

    companion object {
        const val KEY_ALIAS = "smsorganizer_db_kek"
        private const val PROVIDER = "AndroidKeyStore"
        private const val KEY_BITS = 256
    }
}
