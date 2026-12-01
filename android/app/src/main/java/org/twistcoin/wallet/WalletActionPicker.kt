package org.twistcoin.wallet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * "Send TWIST" / "Receive TWIST": choose the wallet in the same bottom panel used to choose a coin. Only wallets this phone
 * controls are listed (the recovery-word wallet and imported keys); watched mining addresses are never spend sources.
 */
@Composable internal fun WalletActionPicker(action: String, onSelect: (ImportedKeyEntry?)->Unit, onClose: ()->Unit) {
    val context=LocalContext.current
    val result=remember { runCatching { ImportedKeyVault(context).entries() } }
    val exists=remember { WalletVault(context).exists() }
    CoinPickerSheet("$action TWIST",onDismiss=onClose,question=if(action=="Send") "Choose the wallet to send from" else "Choose the wallet to receive into",options=buildList {
        add(CoinPick({ TwistLogo(40.dp) },if(exists) "TwistCoin wallet" else "Create a wallet",
            if(exists) LatestBalances.recoveryWallet()?.let { "${formatTwistShort(it)} TWIST" } ?: "Recovery-word wallet" else "Set up with 24 recovery words",null) { onSelect(null) })
        result.getOrNull()?.forEachIndexed { index,entry ->
            val label=context.getSharedPreferences("owned-wallet-labels",android.content.Context.MODE_PRIVATE).getString(entry.address,null) ?: "Imported wallet ${index+1}"
            add(CoinPick({ KeyBadge() },label,LatestBalances.imported(entry.address)?.let { "${formatTwistShort(it)} TWIST" } ?: "Imported key",
                shortAddress(entry.address)) { onSelect(entry) })
        }
    })
    if(result.isFailure) LaunchedEffect(Unit) { android.widget.Toast.makeText(context,"Imported wallets could not be read. Open Import private key to check them.",android.widget.Toast.LENGTH_LONG).show() }
}

/** Round key icon used for imported private keys in the wallet and coin panels. */
@Composable internal fun KeyBadge() {
    Surface(shape=androidx.compose.foundation.shape.CircleShape,color=MaterialTheme.colorScheme.surfaceVariant,modifier=Modifier.size(40.dp)) {
        androidx.compose.foundation.layout.Box(contentAlignment=androidx.compose.ui.Alignment.Center) { TwistIconView(TwistIcon.KEY,MaterialTheme.colorScheme.onSurface,20.dp) }
    }
}
