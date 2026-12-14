package os.health.core.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Hkdf
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Vault key handling with Tink (audited, authenticated encryption, unique random nonces).
 *
 *  - One random AES-256-GCM data keyset per vault.
 *  - Locally it is wrapped by an Android Keystore key (done in the app module).
 *  - Independently it is wrapped by a key derived from the user's recovery code, so a backup
 *    can be restored on a new phone. The recovery code is never stored with the backup.
 *  - Every ciphertext binds format version, vault id and object id as associated data, so an
 *    object can't be swapped for another one or moved between vaults.
 */
object VaultCrypto {
    const val FORMAT = "HOS1"
    private const val RECOVERY_INFO = "HealthOS recovery key v1"

    init { AeadConfig.register() }

    fun newDataKeyset(): KeysetHandle = KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM)

    fun aead(keyset: KeysetHandle): Aead = keyset.getPrimitive(RegistryConfiguration.get(), Aead::class.java)

    fun ad(vaultId: String, objectId: String): ByteArray = "$FORMAT|$vaultId|$objectId".toByteArray()

    fun seal(aead: Aead, vaultId: String, objectId: String, plain: ByteArray): ByteArray =
        aead.encrypt(plain, ad(vaultId, objectId))

    fun open(aead: Aead, vaultId: String, objectId: String, sealed: ByteArray): ByteArray =
        aead.decrypt(sealed, ad(vaultId, objectId))

    // ---------- recovery code ----------

    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ" // Crockford base32, no I L O U

    /** 160 random bits shown as 8 groups of 4 characters. High entropy, so HKDF is enough. */
    fun newRecoveryCode(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(20).also(random::nextBytes)
        val sb = StringBuilder()
        var buffer = 0; var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { bits -= 5; sb.append(ALPHABET[(buffer shr bits) and 31]) }
        }
        return sb.chunked(4).joinToString("-")
    }

    /** Accepts the code with or without dashes, any case, and common misreads (O→0, I/L→1). */
    fun normalizeRecoveryCode(input: String): String? {
        val s = input.uppercase().filter { !it.isWhitespace() && it != '-' }
            .replace('O', '0').replace('I', '1').replace('L', '1')
        if (s.length != 32 || s.any { it !in ALPHABET }) return null
        return s
    }

    private fun recoveryAead(code: String, vaultId: String): Aead {
        val norm = normalizeRecoveryCode(code) ?: throw IllegalArgumentException("invalid recovery code")
        val key = Hkdf.computeHkdf("HMACSHA256", norm.toByteArray(), vaultId.toByteArray(), RECOVERY_INFO.toByteArray(), 32)
        return AesGcmJce(key)
    }

    fun wrapWithRecoveryCode(keyset: KeysetHandle, code: String, vaultId: String): ByteArray =
        TinkProtoKeysetFormat.serializeEncryptedKeyset(keyset, recoveryAead(code, vaultId), ad(vaultId, "keyset"))

    fun unwrapWithRecoveryCode(wrapped: ByteArray, code: String, vaultId: String): KeysetHandle =
        TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped, recoveryAead(code, vaultId), ad(vaultId, "keyset"))

    fun wrapWith(keyset: KeysetHandle, kek: Aead, vaultId: String): ByteArray =
        TinkProtoKeysetFormat.serializeEncryptedKeyset(keyset, kek, ad(vaultId, "keyset"))

    fun unwrapWith(wrapped: ByteArray, kek: Aead, vaultId: String): KeysetHandle =
        TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped, kek, ad(vaultId, "keyset"))

    /** Deterministic 32 byte secret derived from the data keyset, used as the SQLCipher passphrase. */
    fun databasePassphrase(keyset: KeysetHandle, vaultId: String): ByteArray {
        val raw = TinkProtoKeysetFormat.serializeKeyset(keyset, InsecureSecretKeyAccess.get())
        return Hkdf.computeHkdf("HMACSHA256", raw, vaultId.toByteArray(), "HealthOS db v1".toByteArray(), 32)
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
