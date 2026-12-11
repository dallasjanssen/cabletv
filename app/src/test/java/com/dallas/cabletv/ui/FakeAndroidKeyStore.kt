package com.dallas.cabletv.ui

import android.security.keystore.KeyGenParameterSpec
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore

/**
 * Robolectric has no "AndroidKeyStore", which SettingsStore needs (EncryptedSharedPreferences). This
 * registers a minimal in-memory AES-only provider under that name so the real store can be created
 * in JVM tests. Test-only, not secure. Call [install] before creating a SettingsStore.
 */
object FakeAndroidKeyStore {
    private val keys = ConcurrentHashMap<String, Key>()

    @Synchronized
    fun install() {
        if (Security.getProvider(NAME) != null) return
        Security.addProvider(object : Provider(NAME, 1.0, "In-memory test keystore") {
            init {
                put("KeyStore.$NAME", Store::class.java.name)
                put("KeyGenerator.AES", Gen::class.java.name)
            }
        })
    }

    private const val NAME = "AndroidKeyStore"

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCreationDate(alias: String): Date? = if (keys.containsKey(alias)) Date() else null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) {
            keys[alias] = key
        }
        override fun engineSetKeyEntry(alias: String, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String) { keys.remove(alias) }
        override fun engineAliases() = Collections.enumeration(keys.keys.toList())
        override fun engineContainsAlias(alias: String) = keys.containsKey(alias)
        override fun engineSize() = keys.size
        override fun engineIsKeyEntry(alias: String) = keys.containsKey(alias)
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineLoad(param: KeyStore.LoadStoreParameter?) = Unit
    }

    class Gen : KeyGeneratorSpi() {
        private var alias: String? = null
        private var bits = 256

        override fun engineInit(random: SecureRandom?) = throw UnsupportedOperationException()
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
            val spec = params as KeyGenParameterSpec
            alias = spec.keystoreAlias
            bits = if (spec.keySize > 0) spec.keySize else 256
        }
        override fun engineInit(keysize: Int, random: SecureRandom?) = throw UnsupportedOperationException()
        override fun engineGenerateKey(): SecretKey {
            val bytes = ByteArray(bits / 8).also { SecureRandom().nextBytes(it) }
            val key = SecretKeySpec(bytes, "AES")
            keys[alias!!] = key
            return key
        }
    }
}
