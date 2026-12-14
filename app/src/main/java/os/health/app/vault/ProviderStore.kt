package os.health.app.vault

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * External AI provider registry. Ships empty and disabled. A user-entered key is encrypted with a
 * dedicated Android Keystore key, kept in no-backup storage, and excluded from backups and exports.
 * Nothing calls a provider in this version.
 */
@Serializable
data class ProviderConfig(
    val name: String,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val approvedDataCategories: List<String> = emptyList(),
    val enabled: Boolean = false,
)

class ProviderStore(private val context: Context) {
    private val file get() = File(context.noBackupFilesDir, "providers.bin")
    private val aead: Aead by lazy { AndroidKeystoreKmsClient.getOrGenerateNewAeadKey("android-keystore://healthos_provider_kek") }
    private val ad = "HOS1|providers".toByteArray()
    private val ser = ListSerializer(ProviderConfig.serializer())

    fun list(): List<ProviderConfig> = try {
        if (!file.exists()) emptyList() else Json.decodeFromString(ser, aead.decrypt(file.readBytes(), ad).decodeToString())
    } catch (e: Exception) { emptyList() }

    fun save(all: List<ProviderConfig>) { file.writeBytes(aead.encrypt(Json.encodeToString(ser, all).toByteArray(), ad)) }

    fun add(p: ProviderConfig) = save(list().filterNot { it.name == p.name } + p)
    fun remove(name: String) = save(list().filterNot { it.name == name })
}
