package com.talegloss.app.data.api

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.security.KeyChain
import android.security.KeyChainException
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.net.Socket
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertPathValidatorException
import java.security.cert.X509Certificate
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** Private key and certificate chain for mTLS client authentication. */
class ClientCertMaterial(
    val privateKey: PrivateKey,
    val certificateChain: Array<X509Certificate>,
)

/** Raised when a configured client certificate cannot be loaded from the credential store. */
class ClientCertException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

interface ClientCertProvider {
    @Throws(ClientCertException::class)
    fun load(alias: String): ClientCertMaterial
}

@Singleton
class AndroidKeyChainCertProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : ClientCertProvider {
    override fun load(alias: String): ClientCertMaterial {
        try {
            val key = KeyChain.getPrivateKey(context, alias)
            val chain = KeyChain.getCertificateChain(context, alias)
            if (key == null || chain.isNullOrEmpty()) {
                throw ClientCertException(
                    "The selected client certificate is missing or was removed. Choose it again in settings.",
                )
            }
            return ClientCertMaterial(key, chain)
        } catch (e: ClientCertException) {
            throw e
        } catch (e: KeyChainException) {
            throw ClientCertException(
                "Could not access the selected client certificate. Choose it again in settings.",
                e,
            )
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw ClientCertException("Interrupted while reading the client certificate.", e)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ClientCertModule {
    @Binds
    @Singleton
    abstract fun bindClientCertProvider(impl: AndroidKeyChainCertProvider): ClientCertProvider
}

/**
 * Presents a single user-selected client certificate alias during TLS handshakes.
 * Material is loaded lazily on the first handshake thread so building the HTTP client
 * never blocks the UI thread on Android KeyChain IPC.
 */
class SingleAliasKeyManager(
    private val alias: String,
    private val provider: ClientCertProvider,
) : X509ExtendedKeyManager() {
    @Volatile private var cached: ClientCertMaterial? = null
    @Volatile var lastLoadError: ClientCertException? = null
        private set

    /** Drops cached key material so a revoked or replaced certificate under the same alias is reloaded. */
    fun invalidate() {
        synchronized(this) {
            cached = null
        }
    }

    private fun material(): ClientCertMaterial? {
        cached?.let { return it }
        return synchronized(this) {
            cached?.let { return@synchronized it }
            try {
                provider.load(alias).also {
                    cached = it
                    lastLoadError = null
                }
            } catch (e: ClientCertException) {
                lastLoadError = e
                null
            }
        }
    }

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)

    override fun chooseClientAlias(
        keyType: Array<out String>?,
        issuers: Array<out Principal>?,
        socket: Socket?,
    ): String = alias

    override fun chooseEngineClientAlias(
        keyType: Array<out String>?,
        issuers: Array<out Principal>?,
        engine: SSLEngine?,
    ): String = alias

    override fun getCertificateChain(requestedAlias: String?): Array<X509Certificate>? =
        if (requestedAlias == alias) material()?.certificateChain else null

    override fun getPrivateKey(requestedAlias: String?): PrivateKey? =
        if (requestedAlias == alias) material()?.privateKey else null

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun chooseServerAlias(
        keyType: String?,
        issuers: Array<out Principal>?,
        socket: Socket?,
    ): String? = null
}

/**
 * Configures optional mTLS on an OkHttpClient.Builder while keeping the platform default
 * X509TrustManager (which honors Android's network_security_config.xml, including user CAs
 * for *.home.lan). When [alias] is null or blank, the builder is left untouched.
 */
object ClientTls {
    internal fun defaultTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    internal fun configure(
        builder: OkHttpClient.Builder,
        alias: String?,
        provider: ClientCertProvider?,
        trustManager: X509TrustManager = defaultTrustManager(),
    ): SingleAliasKeyManager? {
        val tls = create(alias, provider, trustManager) ?: return null
        builder.sslSocketFactory(tls.socketFactory, tls.trustManager)
        return tls.keyManager
    }

    internal data class ConfiguredTls(
        val socketFactory: javax.net.ssl.SSLSocketFactory,
        val trustManager: X509TrustManager,
        val keyManager: SingleAliasKeyManager,
    )

    internal fun create(
        alias: String?,
        provider: ClientCertProvider?,
        trustManager: X509TrustManager = defaultTrustManager(),
    ): ConfiguredTls? {
        if (alias.isNullOrBlank() || provider == null) return null
        val keyManager = SingleAliasKeyManager(alias, provider)
        val context = SSLContext.getInstance("TLS")
        context.init(arrayOf<KeyManager>(keyManager), arrayOf<TrustManager>(trustManager), null)
        return ConfiguredTls(context.socketFactory, trustManager, keyManager)
    }
}

/**
 * Translates a TLS failure into a plain message that distinguishes server trust errors,
 * hostname mismatches, missing/revoked client certificates, and servers requesting a client certificate.
 */
fun classifySslError(
    error: Throwable,
    hasClientCert: Boolean,
    certLoadError: Throwable? = null,
): String {
    if (certLoadError is ClientCertException) {
        return certLoadError.message
            ?: "The selected client certificate is missing or was removed. Choose it again in settings."
    }
    var cur: Throwable? = error
    val messages = StringBuilder()
    var sawServerTrustError = false
    var sawHostnameMismatch = false
    while (cur != null) {
        if (cur is ClientCertException) {
            return cur.message
                ?: "The selected client certificate is missing or was removed. Choose it again in settings."
        }
        if (cur is CertPathValidatorException) {
            sawServerTrustError = true
        }
        if (cur is SSLPeerUnverifiedException) {
            sawHostnameMismatch = true
        }
        cur.message?.let { messages.append(' ').append(it) }
        cur = cur.cause
    }
    val text = messages.toString().lowercase()
    if (sawServerTrustError || "trust anchor" in text || "certpathvalidator" in text) {
        return "The server's certificate isn't trusted. Install your home CA certificate on this phone. The app accepts one you installed only for addresses ending in home.lan."
    }
    if (sawHostnameMismatch) {
        return "The server's certificate doesn't match this address. Check the server URL."
    }
    val certAlert =
        "certificate_required" in text ||
            "certificate required" in text ||
            "bad_certificate" in text ||
            "bad certificate" in text ||
            "certificate_revoked" in text ||
            "certificate revoked" in text ||
            "certificate_expired" in text ||
            "certificate expired" in text ||
            "unknown_ca" in text ||
            "unknown ca" in text ||
            "handshake_failure" in text ||
            "handshake failure" in text
    if (certAlert) {
        return if (hasClientCert) {
            "The server rejected your client certificate. It may be missing, expired, or revoked. Choose another in settings."
        } else {
            "This server requires a client certificate. Choose a client certificate and try again."
        }
    }
    return "The server's certificate isn't trusted. Install your home CA certificate on this phone."
}

/** Opens the Android system picker for an installed client certificate. */
fun chooseClientCertificate(
    activity: Activity,
    currentAlias: String?,
    serverUrl: String?,
    onPicked: (String) -> Unit,
) {
    val parsed = serverUrl?.takeIf { it.isNotBlank() }?.let { normalizeServerUrl(it).toHttpUrlOrNull() }
    val host = parsed?.host
    val port = parsed?.port ?: -1
    val main = Handler(Looper.getMainLooper())
    KeyChain.choosePrivateKeyAlias(
        activity,
        { alias ->
            if (!alias.isNullOrBlank()) {
                main.post { onPicked(alias) }
            }
        },
        null,
        null,
        host,
        port,
        currentAlias,
    )
}

/** Walks a Compose [Context] wrapper chain to find its host [Activity]. */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
