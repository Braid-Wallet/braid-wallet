package org.twistcoin.wallet
import org.junit.Test
import org.junit.Assert.*
class SendAmountTest {
    @Test fun parsesExactWispsAndRejectsRoundingExponentAndOverflow() {
        assertEquals(1,parseSendAmount("0.00000001"))
        assertEquals(123456789,parseSendAmount("1.23456789"))
        assertEquals(MAX_WISPS,parseSendAmount("21000000"))
        listOf("0","-1","1e3","0.000000001","21000001","NaN").forEach { value -> assertThrows(Exception::class.java) { parseSendAmount(value) } }
    }
}
