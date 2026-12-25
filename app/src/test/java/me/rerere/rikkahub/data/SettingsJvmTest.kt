package me.rerere.rikkahub.data

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import javax.crypto.KeyGenerator
import org.junit.BeforeClass

// Host tests exercise real AES-GCM serialization with an ephemeral key. No Android provider
// is available on the JVM. Device provisioning and recovery still need instrumentation.
abstract class SettingsJvmTest {
    companion object {
        @JvmStatic @BeforeClass fun installTestProvider() {
            if (Security.getProviders("KeyStore.AndroidKeyStore").isNullOrEmpty()) {
                Security.addProvider(object : Provider("ChatLLM-JVM-test", 1.0, "Unit tests only") {
                    init { put("KeyStore.AndroidKeyStore", SettingsTestKeys::class.java.name) }
                })
            }
        }
    }
}

class SettingsTestKeys : KeyStoreSpi() {
    private companion object { val key = KeyGenerator.getInstance("AES").generateKey() }
    override fun engineGetKey(alias: String?, password: CharArray?) = key
    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    override fun engineSize() = 1
    override fun engineGetCreationDate(alias: String?) = Date(0)
    override fun engineAliases() = Collections.enumeration(listOf("chatllm.mcp.settings.v1"))
    override fun engineContainsAlias(alias: String?) = alias == "chatllm.mcp.settings.v1"
    override fun engineIsKeyEntry(alias: String?) = engineContainsAlias(alias)
    override fun engineIsCertificateEntry(alias: String?) = false
    override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
    override fun engineGetCertificate(alias: String?): Certificate? = null
    override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    override fun engineStore(stream: OutputStream?, password: CharArray?) = error("Read only")
    override fun engineDeleteEntry(alias: String?) = error("Read only")
    override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = error("Read only")
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = error("Read only")
    override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = error("Read only")
}
