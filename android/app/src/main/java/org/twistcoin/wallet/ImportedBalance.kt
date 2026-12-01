package org.twistcoin.wallet

import android.content.Context

internal fun loadImportedBalance(context: Context,address: TwistAddress): AccountOverview =
    WalletNetwork.useImported(context,address) { connection ->
        BroadcastReconciliation(BroadcastJournal(context),connection::call).check()
        val snapshot=FulcrumSpendRepository(connection::call).load(address)
        AccountOverview.summarize(snapshot.tip,snapshot.outputs,BroadcastJournal(context).reservedInputs(),emptyList())
    }

