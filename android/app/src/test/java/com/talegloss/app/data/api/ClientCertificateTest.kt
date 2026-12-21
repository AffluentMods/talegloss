package com.talegloss.app.data.api

import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.CertPathValidatorException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientCertificateTest {

    private fun dummyPrivateKey(): PrivateKey =
        KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair().private

    @Test
    fun configureLeavesBuilderUntouchedWhenAliasNullOrBlank() {
        val provider = object : ClientCertProvider {
            override fun load(alias: String): ClientCertMaterial =
                error("should not be called without an alias")
        }
        assertNull(ClientTls.configure(OkHttpClient.Builder(), null, provider))
        assertNull(ClientTls.configure(OkHttpClient.Builder(), "   ", provider))
    }

    @Test
    fun singleAliasKeyManagerLoadsLazilyAndCaches() {
        val key = dummyPrivateKey()
        val chain = emptyArray<X509Certificate>()
        var loadCalls = 0
        val provider = object : ClientCertProvider {
            override fun load(alias: String): ClientCertMaterial {
                loadCalls++
                assertEquals("home-client", alias)
                return ClientCertMaterial(key, chain)
            }
        }
        val km = SingleAliasKeyManager("home-client", provider)
        assertEquals(0, loadCalls)
        assertEquals("home-client", km.chooseClientAlias(null, null, null))
        assertSame(key, km.getPrivateKey("home-client"))
        assertSame(chain, km.getCertificateChain("home-client"))
        assertEquals(1, loadCalls)
        assertNull(km.getPrivateKey("other-alias"))
        assertNull(km.getCertificateChain("other-alias"))
        assertNull(km.lastLoadError)
        // Invalidating drops the cache so a replaced certificate under the same alias is reloaded.
        km.invalidate()
        assertSame(key, km.getPrivateKey("home-client"))
        assertEquals(2, loadCalls)
    }

    @Test
    fun singleAliasKeyManagerRecordsLoadErrorWhenCertMissing() {
        val provider = object : ClientCertProvider {
            override fun load(alias: String): ClientCertMaterial {
                throw ClientCertException("The selected client certificate is missing or was removed. Choose it again in settings.")
            }
        }
        val km = SingleAliasKeyManager("missing-alias", provider)
        assertNull(km.getPrivateKey("missing-alias"))
        assertNotNull(km.lastLoadError)
        assertTrue(km.lastLoadError!!.message!!.contains("missing or was removed"))
    }

    @Test
    fun classifySslErrorDistinguishesClientCertAndServerTrustFailures() {
        val certMissing = ClientCertException("The selected client certificate is missing or was removed. Choose it again in settings.")
        assertTrue(
            classifySslError(SSLHandshakeException("handshake failed"), hasClientCert = true, certLoadError = certMissing)
                .contains("missing or was removed"),
        )

        val serverUntrusted = SSLHandshakeException("Chain validation failed").apply {
            initCause(CertPathValidatorException("Trust anchor for certification path not found."))
        }
        assertTrue(
            classifySslError(serverUntrusted, hasClientCert = false)
                .contains("home CA certificate"),
        )

        val peerUnverified = SSLPeerUnverifiedException("Hostname not verified")
        assertTrue(
            classifySslError(peerUnverified, hasClientCert = true)
                .contains("doesn't match this address"),
        )

        val nonCertAlert = SSLHandshakeException("Received fatal alert: protocol_version")
        assertTrue(
            classifySslError(nonCertAlert, hasClientCert = false)
                .contains("home CA certificate"),
        )

        val serverAsksForCert = SSLHandshakeException("Read error: ssl=0x0: Failure in SSL library: TLSV13_ALERT_CERTIFICATE_REQUIRED")
        assertTrue(
            classifySslError(serverAsksForCert, hasClientCert = false)
                .contains("requires a client certificate"),
        )

        val certRevoked = SSLHandshakeException("Failure in SSL library: SSLV3_ALERT_CERTIFICATE_REVOKED")
        assertTrue(
            classifySslError(certRevoked, hasClientCert = true)
                .contains("rejected your client certificate"),
        )

        val generic = SSLException("Unexpected EOF")
        assertTrue(
            classifySslError(generic, hasClientCert = false)
                .contains("home CA certificate"),
        )
    }
}
