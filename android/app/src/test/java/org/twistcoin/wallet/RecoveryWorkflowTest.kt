package org.twistcoin.wallet

import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class RecoveryWorkflowTest {
    @Test fun recoverySettingsPreserveIssuedRangesWithoutChangingDerivationPath() {
        val descriptor=RecoveryDescriptor(8433).withIssuedRange(AddressIndices(51,27))
        assertEquals(descriptor,RecoveryDescriptor.decode(descriptor.encode()))
        assertEquals(2,JSONObject(descriptor.encode()).getInt("version"))
        assertEquals(RecoveryDescriptor(8433).accountPath,descriptor.accountPath)
        assertEquals(descriptor,descriptor.withIssuedRange(AddressIndices(1,0)))
        assertEquals(RecoveryDescriptor(8433),RecoveryDescriptor.decode(RecoveryDescriptor(8433).encode()))
    }
    @Test fun refusesInvalidOrAmbiguousRecoveryRanges() {
        val json=JSONObject(RecoveryDescriptor(8433,51,27).encode())
        listOf(-1,1_000_001,1.5).forEach { value ->
            assertThrows(Exception::class.java) { RecoveryDescriptor.decode(JSONObject(json.toString()).put("receiveIssued",value).toString()) }
        }
        assertThrows(Exception::class.java) { RecoveryDescriptor.decode(JSONObject(json.toString()).put("version",1).toString()) }
        assertThrows(Exception::class.java) { RecoveryDescriptor.decode(JSONObject(json.toString()).apply { remove("changeIssued") }.toString()) }
    }
    @Test fun descriptorRestoresExplicitPathAndRejectsNetworkOrFormatChanges() {
        val descriptor = RecoveryDescriptor(123456)
        assertEquals(descriptor,RecoveryDescriptor.decode(descriptor.encode()))
        val changes = listOf("genesis" to "wrong", "accountPath" to "m/84'/0'/0'", "version" to 2,
            "passphrase" to "optional", "coinType" to 1.5)
        changes.forEach { (name,value) ->
            assertThrows(Exception::class.java) { RecoveryDescriptor.decode(JSONObject(descriptor.encode()).put(name,value).toString()) }
        }
        assertThrows(Exception::class.java) { RecoveryDescriptor(-1) }
    }
    @Test fun challengeChecksAllRequestedWordsAndCannotBeReusedAfterClosing() {
        val entropy = ByteArray(32) { it.toByte() }
        val words = WalletEntropy.recoveryWords(entropy)
        val challenge = RecoveryConfirmation(words)
        assertEquals(3,challenge.positions.distinct().size)
        assertTrue(challenge.positions.all { it in 1..24 })
        val answers = challenge.positions.map { words[it-1] }
        assertTrue(challenge.verify(answers))
        assertTrue(challenge.verify(answers.map { "  " + it.uppercase(java.util.Locale.ROOT) + "  " }))
        assertTrue(challenge.matches(0, answers[0]))
        assertFalse(challenge.matches(0, "incorrect"))
        assertFalse(challenge.verify(answers.dropLast(1)))
        assertFalse(challenge.verify(answers.toMutableList().apply { this[0] = "incorrect" }))
        assertFalse(challenge.toString().contains(words.joinToString(" ")))
        challenge.close()
        assertThrows(IllegalStateException::class.java) { challenge.verify(answers) }
        entropy.fill(0)
    }
    @Test fun everySelectedWordMustMatchAndUnrequestedWordsAreNotClaimedVerified() {
        val words=WalletEntropy.recoveryWords(ByteArray(32) { it.toByte() })
        RecoveryConfirmation(words).use { challenge ->
            val answers=challenge.positions.map { words[it-1] }
            assertTrue(challenge.verify(answers))
            answers.indices.forEach { index ->
                assertFalse(challenge.verify(answers.toMutableList().apply { this[index]="incorrect" }))
            }
            assertFalse(challenge.verify(words))
        }
    }
}
