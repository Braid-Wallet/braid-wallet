package org.twistcoin.wallet

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.*

internal object PaymentNotifications {
    private const val CHANNEL="twist-payments"
    private const val JOB=843310
    fun enabled(context: Context)=context.getSharedPreferences("wallet-options",Context.MODE_PRIVATE).getBoolean("payment-notifications",false)
    fun configure(context: Context,enabled: Boolean) {
        context.getSharedPreferences("wallet-options",Context.MODE_PRIVATE).edit().putBoolean("payment-notifications",enabled).apply()
        val scheduler=context.getSystemService(JobScheduler::class.java)
        if(enabled) scheduler.schedule(JobInfo.Builder(JOB,ComponentName(context,PaymentNotificationJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60*1000L).setPersisted(true).build())
        else scheduler.cancel(JOB)
    }
    fun post(context: Context,id: String,title: String) {
        if(!enabled(context) || (Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)) return
        try {
        val manager=context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Payments",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(id.hashCode(),Notification.Builder(context,CHANNEL).setSmallIcon(org.twistcoin.wallet.R.drawable.notification_icon)
            .setContentTitle(title).setContentText("Open Braid Wallet to view the transaction.").setContentIntent(open).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build())
        } catch(error:Exception) { /* Alerts must never change an already submitted payment outcome. */ }
    }
    @Synchronized fun observe(context: Context,snapshot: WalletSnapshot) {
        if(!enabled(context)) return
        val prefs=context.getSharedPreferences("payment-seen",Context.MODE_PRIVATE)
        val previous=prefs.getStringSet(snapshot.address.text,null)
        val ids=snapshot.history.map { it.txid }.toSet()
        if(previous!=null) {
            val sent=BroadcastJournal(context).read().keys
            ids.filter { it !in previous && it !in sent }.forEach { post(context,it,"New payment activity") }
        }
        prefs.edit().putStringSet(snapshot.address.text,((previous ?: emptySet())+ids).takeLastSet(1000)).apply()
    }
    /**
     * Bitcoin / Bitcoin Cash wallet: announces transactions not seen before ("Bitcoin received"), except payments this
     * phone sent itself (those are announced when sent). The first scan only records what is already there.
     */
    @Synchronized fun observeChain(context: Context,snapshot: ChainSnapshot) {
        if(!enabled(context)) return
        val prefs=context.getSharedPreferences("payment-seen",Context.MODE_PRIVATE)
        val key="chain:"+snapshot.chain.name
        val previous=prefs.getStringSet(key,null)
        val ids=snapshot.history.map { it.txid }.toSet()
        if(previous!=null) snapshot.history.filter { it.txid !in previous && !ChainPending.sentHere(context,snapshot.chain,it.txid) }.forEach { item ->
            post(context,item.txid,when { item.netWisps==null -> "New ${snapshot.chain.title} activity"
                item.netWisps>0 -> "${snapshot.chain.title} received: ${formatTwistShort(item.netWisps)} ${snapshot.chain.symbol}"
                else -> "${snapshot.chain.title} sent" })
        }
        prefs.edit().putStringSet(key,((previous ?: emptySet())+ids).takeLastSet(1000)).apply()
    }
    private fun Set<String>.takeLastSet(limit: Int)=toList().takeLast(limit).toSet()
}
class PaymentNotificationJob : JobService() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var work: Job?=null
    override fun onStartJob(params: JobParameters): Boolean {
        ChainServerSettings.init(this)
        work=scope.launch {
            try {
                if(PaymentNotifications.enabled(this@PaymentNotificationJob)) {
                    val prefs=getSharedPreferences("watch-only",Context.MODE_PRIVATE)
                    val addresses=(WatchList.decode(prefs.getString("watch-list",null)).map { it.address }+
                        ImportedKeyVault(this@PaymentNotificationJob).entries().map { it.address }+listOfNotNull(prefs.getString("address",null))).distinct().take(20)
                    for(address in addresses) {
                        try {
                            val parsed=WatchAddress.parse(address)
                            val loaded=if(WatchAddress.chainOf(parsed.text)==null) ExplorerRepository().load(parsed) else ChainWatch.load(parsed)
                            PaymentNotifications.observe(this@PaymentNotificationJob,loaded)
                        }
                        catch(cancelled: CancellationException) { throw cancelled } catch(error:Exception) { /* Retry on the next scheduled check; never expose raw errors. */ }
                    }
                    // This wallet's Bitcoin / Bitcoin Cash: rescan unless the app did so in the last minute.
                    if(ChainAccountStore(this@PaymentNotificationJob).ready()) for(chain in Chain.values()) {
                        try {
                            if(ChainCache.fresh(this@PaymentNotificationJob,chain,ChainCache.read(this@PaymentNotificationJob,chain)?.at,System.currentTimeMillis())) continue
                            PaymentNotifications.observeChain(this@PaymentNotificationJob,ChainScanner.load(this@PaymentNotificationJob,chain))
                        }
                        catch(cancelled: CancellationException) { throw cancelled } catch(error:Exception) { }
                    }
                }
            } catch(cancelled: CancellationException) { throw cancelled }
            catch(error:Exception) { /* Damaged public metadata must not crash the wallet; retry at the next scheduled run. */ }
            finally { jobFinished(params,false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}




