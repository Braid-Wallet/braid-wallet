package org.twistcoin.wallet

import org.bitcoinj.core.Block
import org.bitcoinj.core.BlockChain
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.store.MemoryBlockStore
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom

internal data class DirectChainTip(val height: Int, val hash: String, val services: Long)

/** Read-only direct-node header synchronization. No wallet data or transactions are transmitted. */
internal object DirectPeerHeaders {
    private val magic = byteArrayOf(0x7f, 0x87.toByte(), 0xc0.toByte(), 0x69)
    fun synchronize(host: String, port: Int = 8433, maxHeaders: Int = 100_000,
                    progress: (Int) -> Unit = {}): DirectChainTip {
        require(host.matches(Regex("[A-Za-z0-9.-]{1,253}")) && port in 1..65535)
        require(maxHeaders in 1..1_000_000)
        val params = TwistMainNetParams()
        val store = MemoryBlockStore(params)
        val chain = BlockChain(org.bitcoinj.core.Context(params), store)
        val deadline = System.nanoTime() + 120_000_000_000L
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 10_000)
                socket.soTimeout = 10_000
                val input = DataInputStream(socket.getInputStream())
                fun send(command: String, payload: ByteArray = byteArrayOf()) {
                    params.defaultSerializer.serialize(command, payload, socket.getOutputStream())
                }
                val agent = "/TwistWallet:0.1/".toByteArray(Charsets.US_ASCII)
                val version = ByteBuffer.allocate(86 + agent.size).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(70016).putLong(0).putLong(System.currentTimeMillis() / 1000)
                repeat(2) { version.putLong(0).put(ByteArray(16)).put(0x20.toByte()).put(0xf1.toByte()) }
                version.putLong(SecureRandom().nextLong()).put(agent.size.toByte()).put(agent).putInt(0).put(0)
                send("version", version.array())
                var services = 0L
                var gotVersion = false
                var ready = false
                var messages = 0
                fun requestHeaders() {
                    val payload = ByteBuffer.allocate(69).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(70016).put(1).put(store.chainHead.header.hash.reversedBytes).put(ByteArray(32)).array()
                    send("getheaders", payload)
                }
                while (true) {
                    require(System.nanoTime() < deadline) { "Direct synchronization timed out" }
                    require(++messages <= 10_000) { "Too many peer messages" }
                    val (command, payload) = readPacket(input)
                    when (command) {
                        "version" -> {
                            require(!gotVersion && payload.size >= 80) { "Invalid peer handshake" }
                            val data = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
                            require(data.int >= 70001) { "Unsupported peer protocol" }
                            services = data.long
                            require(services and 1L != 0L) { "Peer does not serve the full chain" }
                            gotVersion = true
                            send("verack")
                        }
                        "verack" -> {
                            require(gotVersion && !ready && payload.isEmpty()) { "Invalid peer acknowledgement" }
                            ready = true
                            requestHeaders()
                        }
                        "ping" -> { require(payload.size == 8); send("pong", payload) }
                        "headers" -> {
                            require(ready)
                            val headers = parseHeaders(payload)
                            if (headers.isEmpty()) return DirectChainTip(store.chainHead.height, store.chainHead.header.hashAsString, services)
                            require(store.chainHead.height + headers.size <= maxHeaders) { "Direct chain exceeds synchronization limit" }
                            for (bytes in headers) {
                                val block = params.defaultSerializer.makeBlock(bytes, 0, bytes.size)
                                require(block.prevBlockHash == store.chainHead.header.hash) { "Non-contiguous peer chain" }
                                // bitcoinj checks SHA256d proof of work, timestamps and Twist's 144-block retarget.
                                require(chain.add(block)) { "Unconnected peer header" }
                            }
                            progress(store.chainHead.height)
                            requestHeaders()
                        }
                    }
                }
            }
        } finally { store.close() }
    }
    internal fun readPacket(input: DataInputStream): Pair<String, ByteArray> {
        val header = ByteArray(24).also(input::readFully)
        require(header.copyOfRange(0, 4).contentEquals(magic)) { "Peer belongs to another network" }
        val name = header.copyOfRange(4, 16)
        val end = name.indexOf(0).let { if (it < 0) 12 else it }
        require(name.take(end).all { it.toInt() in 97..122 || it.toInt() in 48..57 } && name.drop(end).all { it == 0.toByte() })
        val length = ByteBuffer.wrap(header, 16, 4).order(ByteOrder.LITTLE_ENDIAN).int
        require(length in 0..4_000_000) { "Oversized peer packet" }
        val payload = ByteArray(length).also(input::readFully)
        require(Sha256Hash.hashTwice(payload).copyOf(4).contentEquals(header.copyOfRange(20, 24))) { "Peer checksum mismatch" }
        return String(name, 0, end, Charsets.US_ASCII) to payload
    }
    internal fun parseHeaders(payload: ByteArray): List<ByteArray> {
        require(payload.isNotEmpty())
        val first = payload[0].toInt() and 255
        val offset: Int
        val count: Int
        if (first < 253) { offset = 1; count = first }
        else {
            require(first == 253 && payload.size >= 3) { "Invalid header count" }
            offset = 3
            count = (payload[1].toInt() and 255) or ((payload[2].toInt() and 255) shl 8)
            require(count >= 253) { "Non-canonical header count" }
        }
        require(count <= 2000 && payload.size == offset + 81 * count) { "Invalid headers payload" }
        return (0 until count).map { i ->
            val start = offset + i * 81
            require(payload[start + 80] == 0.toByte()) { "Header contains transactions" }
            payload.copyOfRange(start, start + 80)
        }
    }
}
