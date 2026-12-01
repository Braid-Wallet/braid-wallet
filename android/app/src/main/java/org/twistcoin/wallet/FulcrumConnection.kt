package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal data class FulcrumEndpoint(val host: String, val port: Int = 50002) {
    init {
        require(host.length in 1..253 && host.matches(Regex("[A-Za-z0-9.-]+")) && !host.startsWith(".") && !host.contains(".."))
        require(port in 1..65535)
    }
}

/** TLS with system trust and hostname validation. No permissive certificate fallback. */
internal class FulcrumConnection private constructor(private val socket: Socket) : AutoCloseable {
    private val input = java.io.BufferedInputStream(socket.inputStream)
    private var nextId = 0L
    private val allowed=setOf("server.version","server.features","blockchain.headers.subscribe","blockchain.scripthash.listunspent","blockchain.scripthash.get_history","blockchain.scripthash.get_balance","blockchain.block.header","blockchain.estimatefee","blockchain.transaction.get","blockchain.transaction.broadcast")
    private fun request(id: Long, method: String, params: JSONArray) =
        (JSONObject().put("jsonrpc","2.0").put("id",id).put("method",method).put("params",params).toString()+"\n").toByteArray(Charsets.UTF_8)
    private fun readLine(started: Long, limitNanos: Long): JSONObject {
        val response = ByteArrayOutputStream()
        while (true) {
            require(System.nanoTime()-started <= limitNanos) { "Server response timed out" }
            val byte = input.read()
            require(byte >= 0) { "Server closed the connection" }
            if (byte == 10) break
            require(response.size() < 2_100_000) { "Server response too large" }
            response.write(byte)
        }
        return JSONObject(response.toString("UTF-8"))
    }
    @Synchronized fun call(method: String, params: JSONArray): Any {
        require(method in allowed)
        val id = ++nextId
        socket.outputStream.write(request(id,method,params)); socket.outputStream.flush()
        val started=System.nanoTime()
        return readResult({ readLine(started,15_000_000_000L) },id)
    }
    /**
     * Read-only lookups sent together: up to 40 requests go out before the answers are read, instead of waiting for
     * each answer in turn. An address with hundreds of small payments then takes seconds rather than minutes.
     * Answers are matched by id, so the server may reply in any order. Never used for broadcasting.
     */
    @Synchronized fun callMany(method: String, params: List<JSONArray>): List<Any> {
        require(method in allowed && method!="blockchain.transaction.broadcast")
        val results=ArrayList<Any>(params.size)
        params.chunked(40).forEach { chunk ->
            val ids=chunk.map { ++nextId }
            val out=ByteArrayOutputStream()
            chunk.forEachIndexed { i,p -> out.write(request(ids[i],method,p)) }
            socket.outputStream.write(out.toByteArray()); socket.outputStream.flush()
            val started=System.nanoTime(); val wanted=ids.toSet(); val answers=HashMap<Long,Any>()
            var notifications=0
            while(answers.size<ids.size) {
                val reply=readLine(started,60_000_000_000L)
                if(!reply.has("id")) {
                    require(++notifications<=16 && reply.getString("method")=="blockchain.headers.subscribe") { "Unexpected server notification" }
                    continue
                }
                val id=exactLong(reply,"id")
                require(id in wanted && id !in answers) { "Unmatched server reply" }
                answers[id]=parseReply(reply,id)
            }
            ids.forEach { results+=answers.getValue(it) }
        }
        return results
    }
    override fun close() = socket.close()
    companion object {
        fun connect(endpoint: FulcrumEndpoint): FulcrumConnection = connectWithFactory(endpoint, SSLSocketFactory.getDefault() as SSLSocketFactory)

        /** Your own server with its own (self-made) certificate: only the approved fingerprint is accepted. */
        fun connectPinned(endpoint: FulcrumEndpoint, pin: String, connectTimeout: Int = 15_000): FulcrumConnection =
            connectWithFactory(endpoint,PinnedTrust(pin).socketFactory(),checkHostname=false,connectTimeout=connectTimeout)

        /** Your own server without encryption (home network). The chain checks still apply. */
        fun connectPlain(endpoint: FulcrumEndpoint, connectTimeout: Int = 15_000): FulcrumConnection {
            val plain=Socket()
            try { plain.connect(InetSocketAddress(endpoint.host,endpoint.port),connectTimeout); plain.soTimeout=15_000; return FulcrumConnection(plain) }
            catch(error: Exception) { plain.close(); throw error }
        }

        /** Reads the server certificate's fingerprint without trusting it or sending anything else. */
        fun peekCertificate(endpoint: FulcrumEndpoint): String {
            var seen: String?=null
            runCatching { connectWithFactory(endpoint,PinnedTrust(null) { seen=it }.socketFactory(),checkHostname=false).close() }
                .onFailure { if(seen==null) throw it }
            return seen ?: error("No certificate")
        }

        /** Test seam for loopback TLS; production always enters through system-trusted connect. */
        internal fun connectWithFactory(endpoint: FulcrumEndpoint, factory: SSLSocketFactory, checkHostname: Boolean = true, connectTimeout: Int = 15_000): FulcrumConnection {
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(endpoint.host,endpoint.port),connectTimeout)
                val secure = factory.createSocket(plain,endpoint.host,endpoint.port,true) as SSLSocket
                try {
                    secure.soTimeout = 15_000
                    if(checkHostname) secure.sslParameters = secure.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    secure.enabledProtocols=secure.supportedProtocols.filter { it in setOf("TLSv1.2","TLSv1.3") }.toTypedArray()
                    secure.startHandshake()
                    return FulcrumConnection(secure)
                } catch (error: Exception) { secure.close(); throw error }
            } catch (error: Exception) { plain.close(); throw error }
        }
        fun parseReply(reply: JSONObject, id: Long): Any {
            require(exactLong(reply,"id") == id) { "Unmatched server reply" }
            if(reply.has("error") && !reply.isNull("error")) throw ServerRejected(runCatching {
                val error=reply.get("error"); (if(error is JSONObject) error.optString("message") else error.toString()) }.getOrDefault(""))
            require(reply.has("result") && !reply.isNull("result")) { "Missing server result" }
            return reply.get("result")
        }
        fun readResult(read: ()->JSONObject, id: Long): Any {
            repeat(16) {
                val reply=read()
                if(reply.has("id")) return parseReply(reply,id)
                require(reply.getString("method")=="blockchain.headers.subscribe") { "Unexpected server notification" }
                val params=reply.getJSONArray("params")
                require(params.length()==1)
                val header=params.getJSONObject(0)
                require(exactLong(header,"height")>=0 && header.getString("hex").matches(Regex("[0-9a-fA-F]{160}")))
            }
            error("Too many server notifications without a reply")
        }
    }
}

/**
 * A JSON-RPC error reply. The message stays generic (callers match on it); detail is the server's own text, kept short
 * and lower-case, used only to recognise a node's definite refusal of a broadcast. Never shown verbatim as an instruction.
 */
internal class ServerRejected(detail: String) : IllegalArgumentException("Server rejected the request") {
    val detail: String = detail.take(200).lowercase(java.util.Locale.ROOT)
}
