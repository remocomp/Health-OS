package os.health.app.vault

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import os.health.app.data.HealthDb
import os.health.core.crypto.VaultCrypto
import java.io.File
import java.util.UUID

@Serializable
data class VaultMeta(
    val vaultId: String,
    val createdAt: Long,
    val language: String,          // "he" or "en", chosen per account
    val audioMode: String = "A",   // A: audio is transcribed in memory and discarded
    val recoveryVerified: Boolean = false,
    /** Stable Google account subject once Drive is linked. Never the email. */
    val ownerSubject: String? = null,
    val zone: String = "Europe/Lisbon",
)

/**
 * The on-device vault: metadata, the data keyset (wrapped twice), the SQLCipher database and the
 * encrypted blob store. All of it lives in no-backup app storage and is excluded from OS backups.
 */
class Vault private constructor(
    private val context: Context,
    val dir: File,
    meta: VaultMeta,
    private val keyset: KeysetHandle,
    private val dbFactory: (() -> HealthDb)? = null,
) {
    var meta: VaultMeta = meta
        private set
    val id get() = meta.vaultId
    val aead: Aead = VaultCrypto.aead(keyset)

    val db: HealthDb by lazy {
        dbFactory?.invoke() ?: HealthDb.open(context, dbName(meta.vaultId), VaultCrypto.databasePassphrase(keyset, meta.vaultId).copyOf())
    }

    private val blobDir get() = File(dir, "blobs").apply { mkdirs() }

    fun updateMeta(transform: (VaultMeta) -> VaultMeta) {
        meta = transform(meta)
        writeMeta(dir, meta)
    }

    /** Stores bytes encrypted under the vault key, bound to [objectId]. Returns a random blob id. */
    fun putBlob(objectId: String, bytes: ByteArray): String {
        val blobId = UUID.randomUUID().toString()
        val tmp = File(blobDir, "$blobId.tmp")
        tmp.writeBytes(VaultCrypto.seal(aead, id, objectId, bytes))
        check(tmp.renameTo(File(blobDir, blobId)))
        return blobId
    }

    fun getBlob(objectId: String, blobId: String): ByteArray =
        VaultCrypto.open(aead, id, objectId, File(blobDir, blobId).readBytes())

    fun deleteBlob(blobId: String) { File(blobDir, blobId).delete() }

    fun rawBlob(blobId: String): ByteArray = File(blobDir, blobId).readBytes()
    fun putRawBlob(blobId: String, sealed: ByteArray) { File(blobDir, blobId).writeBytes(sealed) }

    /** The recovery-code wrapped keyset; goes into backups. The code itself never does. */
    fun recoveryWrappedKeyset(): ByteArray = File(dir, RECOVERY_FILE).readBytes()

    fun checkRecoveryCode(code: String): Boolean = try {
        VaultCrypto.unwrapWithRecoveryCode(recoveryWrappedKeyset(), code, id)
        true
    } catch (e: Exception) { false }

    fun close() { if (dbOpened()) db.close() }
    private fun dbOpened() = try { db.isOpen } catch (e: Exception) { false }

    companion object {
        private const val META_FILE = "meta.json"
        private const val LOCAL_FILE = "keyset.local"
        private const val RECOVERY_FILE = "keyset.recovery"
        private const val KEYSTORE_URI = "android-keystore://healthos_vault_kek"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Test vault: real encryption for blobs, in-memory database, no Keystore. */
        fun forTest(context: Context, dir: File, language: String = "en"): Vault =
            Vault(context, dir.apply { mkdirs() }, VaultMeta("test-vault", 0, language), VaultCrypto.newDataKeyset()) { HealthDb.inMemory(context) }

        fun root(context: Context) = File(context.noBackupFilesDir, "vault")
        fun dbName(vaultId: String) = "hos-$vaultId.db"

        fun exists(context: Context) = File(root(context), META_FILE).exists() && File(root(context), LOCAL_FILE).exists()

        fun readMeta(context: Context): VaultMeta? =
            File(root(context), META_FILE).takeIf { it.exists() }?.let { json.decodeFromString(VaultMeta.serializer(), it.readText()) }

        private fun writeMeta(dir: File, meta: VaultMeta) {
            val tmp = File(dir, "$META_FILE.tmp")
            tmp.writeText(json.encodeToString(VaultMeta.serializer(), meta))
            check(tmp.renameTo(File(dir, META_FILE)))
        }

        private fun kek(): Aead = AndroidKeystoreKmsClient.getOrGenerateNewAeadKey(KEYSTORE_URI)

        /** Creates a new vault and returns it with the recovery code to show once. */
        fun create(context: Context, language: String): Pair<Vault, String> {
            val dir = root(context)
            require(!exists(context)) { "a vault already exists on this device" }
            dir.mkdirs()
            val meta = VaultMeta(UUID.randomUUID().toString(), System.currentTimeMillis(), language)
            val keyset = VaultCrypto.newDataKeyset()
            val code = VaultCrypto.newRecoveryCode()
            File(dir, LOCAL_FILE).writeBytes(VaultCrypto.wrapWith(keyset, kek(), meta.vaultId))
            File(dir, RECOVERY_FILE).writeBytes(VaultCrypto.wrapWithRecoveryCode(keyset, code, meta.vaultId))
            writeMeta(dir, meta)
            return Vault(context, dir, meta, keyset) to code
        }

        fun open(context: Context): Vault {
            val dir = root(context)
            val meta = readMeta(context) ?: error("no vault")
            val keyset = VaultCrypto.unwrapWith(File(dir, LOCAL_FILE).readBytes(), kek(), meta.vaultId)
            return Vault(context, dir, meta, keyset)
        }

        /**
         * Installs a vault from a restored archive: the keyset comes from the recovery code, then is
         * re-wrapped by this phone's Keystore. Called only after the archive was verified in staging.
         */
        fun installRestored(context: Context, meta: VaultMeta, recoveryWrapped: ByteArray, code: String): Vault {
            val dir = root(context)
            require(!exists(context)) { "a vault already exists on this device" }
            val keyset = VaultCrypto.unwrapWithRecoveryCode(recoveryWrapped, code, meta.vaultId)
            dir.mkdirs()
            File(dir, LOCAL_FILE).writeBytes(VaultCrypto.wrapWith(keyset, kek(), meta.vaultId))
            File(dir, RECOVERY_FILE).writeBytes(recoveryWrapped)
            writeMeta(dir, meta.copy(recoveryVerified = true))
            return Vault(context, dir, meta.copy(recoveryVerified = true), keyset)
        }
    }
}
