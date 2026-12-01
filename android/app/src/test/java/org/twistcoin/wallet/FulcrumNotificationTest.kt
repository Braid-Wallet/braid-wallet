package org.twistcoin.wallet
import org.json.*
import org.junit.Test
import org.junit.Assert.*
class FulcrumNotificationTest {
    private fun notification()=JSONObject().put("method","blockchain.headers.subscribe").put("params",JSONArray().put(JSONObject().put("height",200).put("hex","00".repeat(80))))
    @Test fun handlesNotificationBeforeMatchingReply() {
        val messages=mutableListOf(notification(),JSONObject().put("id",4).put("result","ok"))
        assertEquals("ok",FulcrumConnection.readResult({ messages.removeAt(0) },4))
        assertTrue(messages.isEmpty())
    }
    @Test fun rejectsFloodUnknownNotificationAndWrongReplyId() {
        assertThrows(IllegalStateException::class.java) { FulcrumConnection.readResult(::notification,1) }
        assertThrows(IllegalArgumentException::class.java) { FulcrumConnection.readResult({ JSONObject().put("method","other") },1) }
        assertThrows(IllegalArgumentException::class.java) { FulcrumConnection.readResult({ JSONObject().put("id",2).put("result","ok") },1) }
    }
}
