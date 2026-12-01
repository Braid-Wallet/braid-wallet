package org.twistcoin.wallet

import android.content.Context

/** Serialized public index reservations. The caller supplies secrets only during an authenticated operation. */
internal object WalletAddressManager {
    private fun store(context: Context, words: List<String>, descriptor: RecoveryDescriptor) =
        AddressIndexStore(context,WalletDerivation.address(words,descriptor.coinType,0,0).electrumHash)
    @Synchronized fun initialize(context: Context, words: List<String>, descriptor: RecoveryDescriptor, restored: Boolean) {
        val store=store(context,words,descriptor)
        val current=store.read()
        store.save(current.copy(receive=maxOf(current.receive,descriptor.receiveIssued,if(restored) 0 else 1),
            change=maxOf(current.change,descriptor.changeIssued),discoveryRequired=restored || current.discoveryRequired))
    }
    @Synchronized fun reserve(context: Context, words: List<String>, descriptor: RecoveryDescriptor, branch: Int): TwistAddress {
        return reserve(context,WalletDerivation.publicAccount(words,descriptor.coinType),branch).second
    }
    @Synchronized fun reserve(context: Context, account: PublicWalletAccount, branch: Int): Pair<Int,TwistAddress> {
        require(branch in 0..1)
        val store=AddressIndexStore(context,account.walletId)
        require(store.exists()) { "Address counters unavailable; complete recovery scanning" }
        val current=store.read()
        require(!current.discoveryRequired) { "Complete recovery scanning before issuing new addresses" }
        val index=if(branch == 0) current.receive else current.change
        require(index < 1_000_000)
        val address=account.address(branch,index)
        val next=if(branch == 0) current.copy(receive=index+1) else current.copy(change=index+1)
        store.save(next)
        return index to address
    }
    @Synchronized fun currentReceive(context: Context, account: PublicWalletAccount): TwistAddress {
        val store=AddressIndexStore(context,account.walletId)
        require(store.exists()) { "Address counters unavailable; complete recovery scanning" }
        val indices=store.read()
        require(!indices.discoveryRequired && indices.receive>0) { "Complete recovery scanning first" }
        return account.address(0,indices.receive-1)
    }
    @Synchronized fun completeDiscovery(context: Context, words: List<String>, descriptor: RecoveryDescriptor, discovery: AccountDiscovery) {
        completeDiscovery(context,WalletDerivation.address(words,descriptor.coinType,0,0).electrumHash,discovery)
    }
    @Synchronized fun completeDiscovery(context: Context, walletId: String, discovery: AccountDiscovery) {
        val store=AddressIndexStore(context,walletId); val current=store.read()
        store.save(AddressIndices(maxOf(current.receive,discovery.receive.nextIndex),maxOf(current.change,discovery.change.nextIndex),false))
    }
}

