package org.twistcoin.wallet

import android.content.Context
import org.json.JSONArray
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** How the app talks to a server you run yourself. */
internal enum class ServerSecurity { TRUSTED, PINNED, PLAIN }

/**
 * Your own Bitcoin / Bitcoin Cash server (Electrum protocol: Fulcrum, electrs, ElectrumX).
 * TRUSTED: TLS with a normal certificate. PINNED: TLS with the server's own certificate, accepted only if its fingerprint
 * matches the one you approved. PLAIN: no encryption, for a server on your home network.
 * The app still proves the server is on the right chain (genesis and checkpoint blocks) before using it.
 */
internal data class ChainServer(val endpoint: FulcrumEndpoint, val security: ServerSecurity, val pin: String? = null, val fallback: Boolean = false) {
    init { require(security!=ServerSecurity.PINNED || pin?.matches(Regex("[0-9a-f]{64}"))==true) { "Approve the server's certificate first" } }
}

internal object ChainServerSettings {
    @Volatile private var app: Context?=null
    /** Called at app start (and by the background job) so network code can find your saved servers. */
    fun init(context: Context) { app=context.applicationContext }
    private fun prefs(context: Context)=context.getSharedPreferences("chain-servers",Context.MODE_PRIVATE)
    /** Your saved server for this coin, or null to use the public servers. */
    fun current(chain: Chain): ChainServer? = app?.let { read(it,chain) }
    fun read(context: Context, chain: Chain): ChainServer? = runCatching {
        val p=prefs(context); val host=p.getString("${chain.name}:host",null) ?: return null
        ChainServer(FulcrumEndpoint(host,p.getInt("${chain.name}:port",50002)),ServerSecurity.valueOf(p.getString("${chain.name}:security","TRUSTED")!!),
            p.getString("${chain.name}:pin",null),p.getBoolean("${chain.name}:fallback",false))
    }.getOrNull()
    fun save(context: Context, chain: Chain, server: ChainServer) {
        check(prefs(context).edit().putString("${chain.name}:host",server.endpoint.host).putInt("${chain.name}:port",server.endpoint.port)
            .putString("${chain.name}:security",server.security.name).putString("${chain.name}:pin",server.pin).putBoolean("${chain.name}:fallback",server.fallback).commit()) { "Could not save server settings" }
    }
    fun clear(context: Context, chain: Chain) {
        check(prefs(context).edit().remove("${chain.name}:host").remove("${chain.name}:port").remove("${chain.name}:security")
            .remove("${chain.name}:pin").remove("${chain.name}:fallback").commit()) { "Could not save server settings" }
    }
}

internal object ChainServers {
    /**
     * Your own server is usually on your home network: if it is off or you are away from home, the connection fails
     * quickly (5 seconds) instead of the usual 15.
     */
    fun connect(server: ChainServer): FulcrumConnection = when(server.security) {
        ServerSecurity.TRUSTED -> FulcrumConnection.connectWithFactory(server.endpoint,javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory,connectTimeout=OWN_TIMEOUT)
        ServerSecurity.PINNED -> FulcrumConnection.connectPinned(server.endpoint,server.pin!!,OWN_TIMEOUT)
        ServerSecurity.PLAIN -> FulcrumConnection.connectPlain(server.endpoint,OWN_TIMEOUT)
    }
    private const val OWN_TIMEOUT=5_000
    /** When your server just failed and public servers are allowed as backup, skip it for 3 minutes rather than waiting each time. */
    private const val SKIP_MS=180_000L
    private val failedAt=java.util.concurrent.ConcurrentHashMap<String,Long>()
    private fun key(server: ChainServer)="${server.endpoint.host}:${server.endpoint.port}"
    fun recentlyFailed(server: ChainServer, now: Long=System.currentTimeMillis()): Boolean =
        server.fallback && (failedAt[key(server)]?.let { now-it in 0 until SKIP_MS } ?: false)
    fun markFailed(server: ChainServer) { failedAt[key(server)]=System.currentTimeMillis() }
    fun markWorking(server: ChainServer) { failedAt.remove(key(server)) }
    fun fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }
    /** Shown to the user in groups so it is easy to compare with the server's own display. */
    fun readable(fingerprint: String): String = fingerprint.uppercase().chunked(4).joinToString(" ")

    /** Result of "Test connection". */
    sealed class Test {
        class Ok(val height: Long) : Test()
        class NewCertificate(val fingerprint: String) : Test()
        class Failed(val reason: String) : Test()
    }
    /**
     * Connects once and proves the server is on the coin's chain. For a self-made certificate with no fingerprint yet,
     * it only reads the certificate's fingerprint (nothing else is sent) so the user can approve it.
     */
    fun test(chain: Chain, server: ChainServer?, endpoint: FulcrumEndpoint, security: ServerSecurity): Test {
        if(security==ServerSecurity.PINNED && server?.pin==null) {
            val seen=runCatching { FulcrumConnection.peekCertificate(endpoint) }
            return seen.fold({ Test.NewCertificate(it) },{ Test.Failed(reason(it)) })
        }
        return runCatching {
            connect(server ?: ChainServer(endpoint,security)).use { connection ->
                val call=ServerCall(connection)
                ChainNetwork.verifyChain(chain,call)
                exactLong(call("blockchain.headers.subscribe",JSONArray()) as org.json.JSONObject,"height")
            }
        }.fold({ Test.Ok(it) },{ Test.Failed(reason(it)) })
    }
    private fun reason(error: Throwable): String {
        val text=generateSequence(error) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase()
        return when {
            "different network" in text || "not on the" in text -> "That server is not on the right chain for this coin."
            "fingerprint" in text -> "The server's certificate has changed. If you renewed it, approve the new one; otherwise don't use this server."
            "timed out" in text || "timeout" in text -> "No answer from the server. Check the address, port and that it is running."
            "refused" in text -> "The server refused the connection. Check the port number."
            "unknownhost" in text || "unable to resolve" in text || "no address" in text -> "That server name could not be found."
            "certificate" in text || "handshake" in text || "trust anchor" in text || "ssl" in text ->
                "The secure connection failed. If your server uses its own certificate, choose \"Its own certificate\"; if it has no encryption, choose \"No encryption\"."
            else -> "Could not connect to the server."
        }
    }
}

/** Accepts only the one certificate whose SHA-256 fingerprint was approved (or, with no pin, records it and refuses). */
internal class PinnedTrust(private val pin: String?, private val seen: (String)->Unit = {}) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("Not used")
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf=chain?.firstOrNull() ?: throw CertificateException("No certificate")
        val fingerprint=ChainServers.fingerprint(leaf)
        seen(fingerprint)
        if(pin==null || fingerprint!=pin) throw CertificateException("Certificate fingerprint does not match")
    }
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    fun socketFactory(): javax.net.ssl.SSLSocketFactory = SSLContext.getInstance("TLS").apply { init(null,arrayOf(this@PinnedTrust),null) }.socketFactory
}
