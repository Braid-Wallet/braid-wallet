package org.twistcoin.wallet
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],shadows=[AtomicFileRenameShadow::class])
class WalletAddressManagerTest {
    @Test fun damagedPublicCountersDoNotBlockRecoveryBackupSettings() {
        val id=WalletDerivation.address(words,8433,0,0).electrumHash
        val retained=RecoveryDescriptor(8433,51,27)
        assertEquals(retained to false,readRecoveryBackupSettings(context,id,retained))
        WalletAddressManager.initialize(context,words,retained,true)
        assertEquals(retained to true,readRecoveryBackupSettings(context,id,retained))
        File(context.noBackupFilesDir,"indices-$id.json").writeText("{ damaged")
        assertEquals(retained to false,readRecoveryBackupSettings(context,id,retained))
    }
    @Test fun restoredRangeIsPreservedAndPublicClipboardContainsNoRecoveryWords() {
        context=ApplicationProvider.getApplicationContext()
        val restored=RecoveryDescriptor.decode(RecoveryDescriptor(8433,51,27).encode())
        WalletAddressManager.initialize(context,words,restored,true)
        val id=WalletDerivation.address(words,8433,0,0).electrumHash
        assertEquals(AddressIndices(51,27,true),AddressIndexStore(context,id).read())
        assertThrows(IllegalArgumentException::class.java) { WalletAddressManager.reserve(context,words,restored,0) }
        copyRecoverySettings(context,restored)
        val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val copied=clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertEquals(restored,RecoveryDescriptor.decode(copied))
        assertFalse(copied.contains(words.joinToString(" ")))
        WalletAddressManager.completeDiscovery(context,words,restored,AccountDiscovery(BranchDiscovery(45,46,66),BranchDiscovery(-1,0,28)))
        assertEquals(AddressIndices(51,27,false),AddressIndexStore(context,id).read())
        assertEquals(WalletDerivation.address(words,8433,0,51).text,WalletAddressManager.reserve(context,words,restored,0).text)
    }
    @Test fun currentReceiveReusesLatestWithoutAdvancingAndRefusesUnscannedRestore() {
        val account=WalletDerivation.publicAccount(words,8433)
        WalletAddressManager.initialize(context,words,descriptor,false)
        assertEquals(account.address(0,0).text,WalletAddressManager.currentReceive(context,account).text)
        val fresh=WalletAddressManager.reserve(context,account,0).second
        assertEquals(fresh.text,WalletAddressManager.currentReceive(context,account).text)
        assertEquals(2,AddressIndexStore(context,account.walletId).read().receive)
        WalletAddressManager.initialize(context,words,descriptor,true)
        assertThrows(IllegalArgumentException::class.java) { WalletAddressManager.currentReceive(context,account) }
    }
    private val words=WalletEntropy.recoveryWords(ByteArray(32))
    private val descriptor=RecoveryDescriptor(8433)
    private lateinit var context: Context
    @Before fun reset() {
        context=ApplicationProvider.getApplicationContext()
        val id=WalletDerivation.address(words,8433,0,0).electrumHash
        listOf("indices-$id.json","indices-$id.json.bak","indices-$id.json.new").forEach { File(context.noBackupFilesDir,it).delete() }
    }
    @Test fun reservesDistinctReceiveAndChangeIndicesBeforeReturning() {
        WalletAddressManager.initialize(context,words,descriptor,false)
        assertEquals(WalletDerivation.address(words,8433,0,1).text,WalletAddressManager.reserve(context,words,descriptor,0).text)
        assertEquals(WalletDerivation.address(words,8433,0,2).text,WalletAddressManager.reserve(context,words,descriptor,0).text)
        assertEquals(WalletDerivation.address(words,8433,1,0).text,WalletAddressManager.reserve(context,words,descriptor,1).text)
        val store=AddressIndexStore(context,WalletDerivation.address(words,8433,0,0).electrumHash)
        assertEquals(AddressIndices(3,1,false),store.read())
    }
    @Test fun absentOrRestoredCountersRequireDiscovery() {
        assertThrows(IllegalArgumentException::class.java) { WalletAddressManager.reserve(context,words,descriptor,0) }
        WalletAddressManager.initialize(context,words,descriptor,true)
        assertThrows(IllegalArgumentException::class.java) { WalletAddressManager.reserve(context,words,descriptor,0) }
        WalletAddressManager.completeDiscovery(context,words,descriptor,AccountDiscovery(BranchDiscovery(4,5,25),BranchDiscovery(1,2,22)))
        assertEquals(WalletDerivation.address(words,8433,0,5).text,WalletAddressManager.reserve(context,words,descriptor,0).text)
    }
}

