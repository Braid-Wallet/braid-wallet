package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

/** Real loopback TLS sockets and disposable certificates; no public service or wallet keys. */
class FulcrumTlsIntegrationTest {
    private lateinit var previousDefault: SSLContext
    @Before fun isolateJvmTlsProvider() {
        previousDefault=SSLContext.getDefault()
        // Robolectric installs Conscrypt globally; pin this JVM socket fixture to JDK JSSE.
        SSLContext.setDefault(SSLContext.getInstance("TLS","SunJSSE").apply { init(null,null,null) })
    }
    @After fun restoreJvmTlsProvider() { SSLContext.setDefault(previousDefault) }
    companion object {
        private val password = "disposable-test-only".toCharArray()
        private val store: KeyStore by lazy {
            val directory = Files.createTempDirectory("twist-tls-fixture").toFile()
            try {
                val file = File(directory,"server.p12")
                val executable = File(System.getProperty("java.home"),"bin/keytool.exe")
                val process = ProcessBuilder(executable.absolutePath,"-genkeypair","-alias","loopback",
                    "-keyalg","RSA","-keysize","2048","-validity","2","-dname","CN=localhost",
                    "-ext","SAN=dns:localhost","-storetype","PKCS12","-keystore",file.absolutePath,
                    "-storepass",String(password),"-keypass",String(password),"-noprompt")
                    .redirectErrorStream(true).start()
                require(process.waitFor(30,TimeUnit.SECONDS)) { "Test certificate generation timed out" }
                require(process.exitValue()==0) { "Test certificate generation failed" }
                KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it,password) } }
            } finally { directory.deleteRecursively() }
        }
        private fun serverContext(): SSLContext {
            val keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            keys.init(store,password)
            return SSLContext.getInstance("TLS","SunJSSE").apply { init(keys.keyManagers,null,null) }
        }
        private fun trustedClient(): SSLSocketFactory {
            val trust=KeyStore.getInstance("PKCS12").apply { load(null,null); setCertificateEntry("loopback",store.getCertificate("loopback")) }
            val managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            managers.init(trust)
            return SSLContext.getInstance("TLS","SunJSSE").apply { init(null,managers.trustManagers,null) }.socketFactory
        }
    }

    private fun withServer(reply: Boolean, operation: (Int)->Unit) = withServer(reply,null,operation)
    private fun withServer(reply: Boolean, handler: ((SSLSocket)->Unit)?, operation: (Int)->Unit) {
        val server=serverContext().serverSocketFactory.createServerSocket(0,1,InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        server.soTimeout=10_000
        val executor=Executors.newSingleThreadExecutor()
        val worker=executor.submit {
            try {
                (server.accept() as SSLSocket).use { socket ->
                    socket.soTimeout=10_000
                    socket.startHandshake()
                    if(handler!=null) handler(socket)
                    else if(reply) {
                        val request=JSONObject(socket.inputStream.bufferedReader().readLine())
                        require(request.getString("method")=="server.features")
                        val notification=JSONObject().put("method","blockchain.headers.subscribe").put("params",
                            JSONArray().put(JSONObject().put("height",1).put("hex","00".repeat(80))))
                        val response=JSONObject().put("id",request.getLong("id")).put("result",JSONObject().put("hash_function","sha256"))
                        val bytes=(notification.toString()+"\n"+response.toString()+"\n").toByteArray()
                        // Split records to exercise buffered framing over real TLS.
                        socket.outputStream.write(bytes,0,7); socket.outputStream.flush()
                        socket.outputStream.write(bytes,7,bytes.size-7); socket.outputStream.flush()
                        // Let the client consume its result and close before closing the server.
                        require(socket.inputStream.read()==-1)
                    }
                }
            } catch(error: java.io.IOException) { if(reply) throw error }
        }
        try {
            try { operation(server.localPort) }
            catch(error: Throwable) {
                try { worker.get(15,TimeUnit.SECONDS) } catch(serverError: Throwable) { error.addSuppressed(serverError) }
                throw error
            }
            worker.get(15,TimeUnit.SECONDS)
        }
        finally { server.close(); executor.shutdownNow() }
    }

    @Test fun trustedHostnameAndNotificationProduceRealTlsReply() = withServer(true) { port ->
        FulcrumConnection.connectWithFactory(FulcrumEndpoint("localhost",port),trustedClient()).use {
            assertEquals("sha256",(it.call("server.features",JSONArray()) as JSONObject).getString("hash_function"))
        }
    }
    @Test fun batchedLookupsMatchOutOfOrderRepliesById() = withServer(true,{ socket ->
        val reader=socket.inputStream.bufferedReader()
        val notification=JSONObject().put("method","blockchain.headers.subscribe").put("params",
            JSONArray().put(JSONObject().put("height",1).put("hex","00".repeat(80)))).toString()+"\n"
        // 45 lookups arrive as a batch of 40 then 5; each batch is answered in reverse order, with a notification mixed in.
        listOf(40,5).forEach { size ->
            val batch=List(size) { JSONObject(reader.readLine()) }
            require(batch.all { it.getString("method")=="blockchain.transaction.get" })
            val answers=batch.reversed().joinToString("") { r ->
                JSONObject().put("id",r.getLong("id")).put("result","tx-"+r.getJSONArray("params").getString(0)).toString()+"\n" }
            socket.outputStream.write((notification+answers).toByteArray()); socket.outputStream.flush()
        }
        require(socket.inputStream.read()==-1)
    }) { port ->
        FulcrumConnection.connectWithFactory(FulcrumEndpoint("localhost",port),trustedClient()).use { connection ->
            val ids=List(45) { "%064x".format(it) }
            assertEquals(ids.map { "tx-$it" },connection.callMany("blockchain.transaction.get",ids.map { JSONArray().put(it).put(false) }))
            assertThrows(IllegalArgumentException::class.java) { connection.callMany("blockchain.transaction.broadcast",listOf(JSONArray().put("00"))) }
        }
    }
    private fun fixtureFingerprint()=ChainServers.fingerprint(store.getCertificate("loopback") as java.security.cert.X509Certificate)
    @Test fun ownServerCertificateIsReadThenAcceptedOnlyWhenApproved() {
        // First contact: only the fingerprint is read (by IP address, as for a home server), and the connection is refused.
        withServer(false) { port -> assertEquals(fixtureFingerprint(),FulcrumConnection.peekCertificate(FulcrumEndpoint("127.0.0.1",port))) }
        // Approved fingerprint: the connection works.
        withServer(true) { port ->
            FulcrumConnection.connectPinned(FulcrumEndpoint("127.0.0.1",port),fixtureFingerprint()).use {
                assertEquals("sha256",(it.call("server.features",JSONArray()) as JSONObject).getString("hash_function"))
            }
        }
        // Any other certificate is refused.
        withServer(false) { port ->
            assertThrows(SSLHandshakeException::class.java) { FulcrumConnection.connectPinned(FulcrumEndpoint("127.0.0.1",port),"0".repeat(64)).close() }
        }
    }
    @Test fun certificateForDifferentHostnameIsRejected() = withServer(false) { port ->
        assertThrows(SSLHandshakeException::class.java) {
            FulcrumConnection.connectWithFactory(FulcrumEndpoint("127.0.0.1",port),trustedClient()).close()
        }
    }
    @Test fun productionSystemTrustRejectsUntrustedCertificate() = withServer(false) { port ->
        assertThrows(SSLHandshakeException::class.java) {
            FulcrumConnection.connect(FulcrumEndpoint("localhost",port)).close()
        }
    }
}
