package os.health.core.crypto

import java.security.GeneralSecurityException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class VaultCryptoTest {
    @Test fun roundTripAndBinding() {
        val ks = VaultCrypto.newDataKeyset(); val aead = VaultCrypto.aead(ks)
        val c1 = VaultCrypto.seal(aead, "v1", "o1", "hello".toByteArray())
        val c2 = VaultCrypto.seal(aead, "v1", "o1", "hello".toByteArray())
        assertNotEquals(c1.toList(), c2.toList()) // unique nonce per encryption
        assertContentEquals("hello".toByteArray(), VaultCrypto.open(aead, "v1", "o1", c1))
        assertFailsWith<GeneralSecurityException> { VaultCrypto.open(aead, "v1", "o2", c1) }
        assertFailsWith<GeneralSecurityException> { VaultCrypto.open(aead, "v2", "o1", c1) }
    }

    @Test fun recoveryCodeRestoresKeyset() {
        val ks = VaultCrypto.newDataKeyset()
        val code = VaultCrypto.newRecoveryCode()
        assertEquals(39, code.length)
        val wrapped = VaultCrypto.wrapWithRecoveryCode(ks, code, "v1")
        val sealed = VaultCrypto.seal(VaultCrypto.aead(ks), "v1", "db", byteArrayOf(1, 2, 3))
        val back = VaultCrypto.unwrapWithRecoveryCode(wrapped, code.lowercase().replace("-", " "), "v1")
        assertContentEquals(byteArrayOf(1, 2, 3), VaultCrypto.open(VaultCrypto.aead(back), "v1", "db", sealed))
        assertContentEquals(VaultCrypto.databasePassphrase(ks, "v1"), VaultCrypto.databasePassphrase(back, "v1"))
    }

    @Test fun wrongCodeOrVaultFails() {
        val ks = VaultCrypto.newDataKeyset()
        val code = VaultCrypto.newRecoveryCode()
        val wrapped = VaultCrypto.wrapWithRecoveryCode(ks, code, "v1")
        assertFailsWith<GeneralSecurityException> { VaultCrypto.unwrapWithRecoveryCode(wrapped, VaultCrypto.newRecoveryCode(), "v1") }
        assertFailsWith<GeneralSecurityException> { VaultCrypto.unwrapWithRecoveryCode(wrapped, code, "v2") }
        assertNull(VaultCrypto.normalizeRecoveryCode("too short"))
    }
}
