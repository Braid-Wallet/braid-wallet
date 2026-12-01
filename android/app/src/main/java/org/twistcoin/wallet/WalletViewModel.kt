package org.twistcoin.wallet

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

data class WalletState(val snapshot: WalletSnapshot? = null, val busy: Boolean = false, val error: String? = null, val saved: Boolean = false)
data class TransactionState(val txid: String? = null, val details: TransactionDetails? = null, val error: String? = null, val loading: Boolean = false)
class WalletViewModel @JvmOverloads constructor(application: Application, private val repository: ExplorerRepository = ExplorerRepository()) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("watch-only", android.content.Context.MODE_PRIVATE)
    val initialAddress = preferences.getString("address", null)?.takeIf { runCatching { WatchAddress.parse(it) }.isSuccess } ?: TwistAddress.EXAMPLE_ADDRESS
    private val addressList = MutableStateFlow(WatchList.decode(preferences.getString("watch-list",null)))
    val savedAddresses = addressList.asStateFlow()
    fun saveAddress(input: String, name: String): String? = try {
        val updated = WatchList.upsert(addressList.value,input,name)
        preferences.edit().putString("watch-list",WatchList.encode(updated)).apply()
        addressList.value = updated
        null
    } catch (e: Exception) { e.message ?: "Could not save this public address." }
    fun removeAddress(address: String) {
        val updated = addressList.value.filterNot { it.address == address }
        preferences.edit().putString("watch-list",WatchList.encode(updated)).apply()
        addressList.value = updated
    }
    /** TwistCoin addresses load from the TwistCoin explorer; Bitcoin / Bitcoin Cash from their Electrum servers. */
    private suspend fun loadAny(address: TwistAddress, offset: Int = 0): WalletSnapshot =
        if (WatchAddress.chainOf(address.text) == null) repository.load(address,offset)
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ChainWatch.load(address,offset) }
    private var detailJob: Job? = null
    private val detail = MutableStateFlow(TransactionState())
    val transaction = detail.asStateFlow()
    fun openTransaction(txid: String, address: TwistAddress) {
        detailJob?.cancel()
        if (WatchAddress.chainOf(address.text) != null) { detail.value = TransactionState(txid); return }
        detail.value = TransactionState(txid = txid,loading = true)
        detailJob = viewModelScope.launch {
            try { detail.value = TransactionState(txid,repository.loadTransaction(txid,address)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { detail.value = TransactionState(txid,error = connectionMessage(e)) }
        }
    }
    fun closeTransaction() { detailJob?.cancel(); detail.value = TransactionState() }
    private var snapshots = SnapshotStore.restore(preferences.getString("snapshots",null), preferences.getString("snapshot",null), initialAddress)
    private val knownSnapshots = MutableStateFlow(snapshots)
    /** Last known public balance of every watched address, for the Watch list. */
    val known = knownSnapshots.asStateFlow()
    private var listJob: Job? = null
    /** Refreshes each saved address in turn for the Watch list; one failure leaves that address's last known data. */
    fun refreshAll() {
        if (listJob?.isActive == true) return
        val targets = addressList.value.map { it.address }
        listJob = viewModelScope.launch {
            for (text in targets) {
                val address = runCatching { WatchAddress.parse(text) }.getOrNull() ?: continue
                try {
                    val loaded = loadAny(address)
                    snapshots = SnapshotStore.record(snapshots,loaded)
                    knownSnapshots.value = snapshots
                    preferences.edit().putString("snapshots", SnapshotStore.encode(snapshots)).apply()
                } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
        }
    }
    private var refreshJob: Job? = null
    private var refreshKey: String? = null
    private val mutable = MutableStateFlow(WalletState(snapshot = snapshots[initialAddress], saved = true))
    val state = mutable.asStateFlow()
    init { refresh(initialAddress) }
    fun refresh(input: String, offset: Int = 0) {
        val parsed = runCatching { WatchAddress.parse(input) }.getOrNull()
        // A different address or page replaces a slow lookup still running; the same one is left to finish.
        if (mutable.value.busy) { if (parsed == null || refreshKey == "${parsed.text}:$offset") return; refreshJob?.cancel() }
        val address = parsed ?: run {
            mutable.value = mutable.value.copy(error = "Not a valid TwistCoin, Bitcoin or Bitcoin Cash address. Check the full address.")
            return
        }
        refreshKey = "${address.text}:$offset"
        val current = mutable.value.snapshot?.takeIf { it.address.text == address.text }
        preferences.edit().putString("address",address.text).apply()
        val previous = current ?: snapshots[address.text]
        val wasSaved = previous != null && (current == null || mutable.value.saved)
        mutable.value = WalletState(previous,true,saved = wasSaved)
        refreshJob = viewModelScope.launch {
            try {
                val loaded = loadAny(address,offset)
                snapshots = SnapshotStore.record(snapshots,loaded)
                knownSnapshots.value = snapshots
                preferences.edit().putString("address", address.text).putString("snapshots", SnapshotStore.encode(snapshots)).remove("snapshot").apply()
                mutable.value = WalletState(loaded)
                if (WatchAddress.chainOf(address.text) == null) runCatching { PaymentNotifications.observe(getApplication(),loaded) }
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.value = WalletState(previous,false,connectionMessage(e),saved = wasSaved) }
        }
    }
}




