package org.twistcoin.wallet

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Brand colours shared by the redesigned screens. */
internal object TwistColors {
    val Accent=Color(0xffc4461f)
    val Ink=Color(0xff12161c)
    val InkRaised=Color(0xff262c35)
    val InkMuted=Color(0xffb9c0cb)
    val Watch=Color(0xff2f5d8a)
    val WatchGround=Color(0xfff3f6fa)
}

@Composable internal fun TwistTheme(content: @Composable ()->Unit) {
    val preferences=LocalContext.current.getSharedPreferences("appearance",Context.MODE_PRIVATE)
    var mode by remember { mutableStateOf(preferences.getString("theme","Light")!!) }
    DisposableEffect(preferences) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,_-> mode=preferences.getString("theme","Light")!! }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val dark=mode=="Dark" || (mode=="System" && isSystemInDarkTheme())
    val scheme=if(dark) darkColorScheme(primary=Color(0xfff0836a),secondary=Color(0xff6fcf9b),onPrimary=Color(0xff17212e),background=Color(0xff121b27),surface=Color(0xff192332),onSurface=Color(0xffeef2f6),onSurfaceVariant=Color(0xffa6b2c2),surfaceVariant=Color(0xff253244),primaryContainer=Color(0xff253244),onPrimaryContainer=Color(0xffeef2f6),secondaryContainer=Color(0xff253244),onSecondaryContainer=Color(0xffeef2f6),tertiaryContainer=Color(0xff253244),onTertiaryContainer=Color(0xffeef2f6),errorContainer=Color(0xff283446),onErrorContainer=Color(0xffffb4ab),surfaceContainer=Color(0xff192332),surfaceContainerLow=Color(0xff192332),surfaceContainerHigh=Color(0xff253244),surfaceContainerHighest=Color(0xff253244))
        else lightColorScheme(primary=TwistColors.Accent,onPrimary=Color.White,background=Color.White,surface=Color.White,surfaceVariant=Color(0xfff4f5f7),secondary=Color(0xff1f7a4d),onSurface=TwistColors.Ink,onSurfaceVariant=Color(0xff5b6472),outline=Color(0xffd5d9e0),outlineVariant=Color(0xffe3e6eb),primaryContainer=Color(0xfffbe6df),onPrimaryContainer=TwistColors.Ink,secondaryContainer=Color(0xffe3f2ea),onSecondaryContainer=TwistColors.Ink,tertiaryContainer=Color(0xfff4f5f7),onTertiaryContainer=TwistColors.Ink,errorContainer=Color(0xfff4f6f8),onErrorContainer=Color(0xffa32626),surfaceContainer=Color(0xfff7f8fa),surfaceContainerLow=Color(0xfff7f8fa),surfaceContainerHigh=Color(0xfff4f5f7),surfaceContainerHighest=Color(0xffeef0f3),surfaceContainerLowest=Color.White)
    // Dark clock, signal and battery icons on the light theme (white on dark), so they stay visible over the app.
    val view=androidx.compose.ui.platform.LocalView.current
    if(!view.isInEditMode) SideEffect {
        (view.context as? android.app.Activity)?.window?.let { window ->
            androidx.core.view.WindowCompat.getInsetsController(window,view).apply { isAppearanceLightStatusBars=!dark; isAppearanceLightNavigationBars=!dark }
        }
    }
    MaterialTheme(colorScheme=scheme,shapes=Shapes(small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(20.dp),large=RoundedCornerShape(28.dp)),content=content)
}

@Composable internal fun SettingsScreen(onAddresses: ()->Unit,onBackup: ()->Unit,onImport: ()->Unit,onSweep: ()->Unit={}) {
    val context=LocalContext.current
    val prefs=remember { context.getSharedPreferences("appearance",Context.MODE_PRIVATE) }
    val options=remember { context.getSharedPreferences("wallet-options",Context.MODE_PRIVATE) }
    var appLock by remember { mutableStateOf(options.getBoolean("app-lock",false)) }
    var notifications by remember { mutableStateOf(PaymentNotifications.enabled(context)) }
    var optionError by remember { mutableStateOf<String?>(null) }
    var captureAllowed by remember { mutableStateOf(ScreenCapture.allowed) }
    val notificationPermission=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        notifications=granted; PaymentNotifications.configure(context,granted)
        if(!granted) optionError="Allow notifications in Android settings to enable payment alerts."
    }
    var currencyDialog by remember { mutableStateOf(false) }; var currency by remember { mutableStateOf(FiatPreference.read(context)) }
    var display by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var network by remember { mutableStateOf(false) }
    var chainServers by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            BraidLogo(34.dp); Spacer(Modifier.width(10.dp))
            Text("Settings",fontSize=24.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=(-0.3).sp)
        }
        SettingsGroup("Preferences",listOf(
            SettingItem("Display",when(prefs.getString("theme","Light")) { "Dark"->"Dark"; "System"->"Match your phone"; else->"Light" },TwistIcon.THEME) { display=true },
            SettingItem("Currency",currency,TwistIcon.COINS) { currencyDialog=true },
            SettingItem("Address book","Your saved receiving and mining addresses",TwistIcon.BOOK,onAddresses)))
        SectionHeader("Security & alerts")
        SettingsCard {
            ToggleRow(TwistIcon.LOCK,"App lock","Use your phone unlock to open Braid Wallet",appLock) { enable ->
                val secure=(context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceSecure
                if(enable && !secure) optionError="Set a phone screen lock first." else { appLock=enable; options.edit().putBoolean("app-lock",enable).apply() }
            }
            SettingsDivider()
            ToggleRow(TwistIcon.BELL,"Payment notifications","Sent payments and new activity",notifications) { enable ->
                if(enable && android.os.Build.VERSION.SDK_INT>=33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else { notifications=enable; PaymentNotifications.configure(context,enable) }
            }
            SettingsDivider()
            ToggleRow(TwistIcon.CAMERA,"Allow screen capture","Turns off screenshot protection on recovery-word and private-key screens until you close and reopen Braid Wallet.",captureAllowed) { ScreenCapture.allowed=it; captureAllowed=it }
            if(captureAllowed) Text("Screenshots are allowed everywhere. Never share pictures of recovery words or private keys.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(start=16.dp,end=16.dp,bottom=12.dp))
            optionError?.let { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(start=16.dp,end=16.dp,bottom=12.dp)) }
        }
        SettingsGroup("Your wallet",listOf(
            SettingItem("Backup & security","Your 24 recovery words back up all your coins",TwistIcon.SHIELD,onBackup),
            SettingItem("Import a private key","TwistCoin, Bitcoin or Bitcoin Cash",TwistIcon.KEY,onSweep),
            SettingItem("Privacy","How your wallet connects",TwistIcon.EYE) { privacy=true }))
        SettingsGroup("Connection & app",listOf(
            SettingItem("Network","TwistCoin: public nodes or your preferred server",TwistIcon.GLOBE) { network=true },
            SettingItem("Bitcoin & Bitcoin Cash servers",Chain.values().filter { ChainServerSettings.read(context,it)!=null }.let { own ->
                if(own.isEmpty()) "Public servers, or your own node" else "Your own server for "+own.joinToString(" and ") { it.title } },TwistIcon.GLOBE) { chainServers=true },
            SettingItem("About Braid Wallet","Version and project information",TwistIcon.INFO) { about=true }))
        Spacer(Modifier.height(8.dp))
    }
    if(display) AlertDialog(onDismissRequest={ display=false },title={ Text("Display") },text={ Column {
        for(mode in listOf("System","Light","Dark")) TextButton(onClick={ prefs.edit().putString("theme",mode).apply(); display=false },modifier=Modifier.fillMaxWidth()) { Text(if(mode==prefs.getString("theme","Light")) "$mode  ✓" else mode) }
    } },confirmButton={ OutlinedButton(onClick={ display=false },shape=RoundedCornerShape(14.dp)) { Text("Close",fontWeight=FontWeight.Bold) } })
    if(currencyDialog) AlertDialog(onDismissRequest={ currencyDialog=false },title={ Text("Currency") },text={ Column { Text("Fiat values will appear when a reliable TwistCoin market price is available."); for(code in FiatPreference.currencies) TextButton(onClick={ FiatPreference.write(context,code); currency=code; currencyDialog=false },modifier=Modifier.fillMaxWidth()) { Text(if(code==currency) "$code  ✓" else code) } } },confirmButton={ OutlinedButton(onClick={ currencyDialog=false },shape=RoundedCornerShape(14.dp)) { Text("Close",fontWeight=FontWeight.Bold) } })
    if(privacy) AlertDialog(onDismissRequest={ privacy=false },title={ Text("Privacy") },text={ Text("Private keys stay on this phone. Balance and transaction checks share public addresses with the selected network service. No analytics are included. Private-key and recovery screens block screenshots unless you turn on Allow screen capture, which lasts until the app is closed.") },confirmButton={ OutlinedButton(onClick={ privacy=false },shape=RoundedCornerShape(14.dp)) { Text("Close",fontWeight=FontWeight.Bold) } })
    if(about) AlertDialog(onDismissRequest={ about=false },title={ Text("Braid Wallet") },text={ Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("Android wallet for TwistCoin, Bitcoin and Bitcoin Cash\nVersion ${context.packageManager.getPackageInfo(context.packageName,0).versionName}\n\nSend and Receive work with your recovery-word wallet and imported keys. Transactions require review and phone unlock.")
        // If the app ever closed unexpectedly, the saved reason can be copied and sent for fixing.
        var crash by remember { mutableStateOf(CrashLog.read(context)) }
        val clip=androidx.compose.ui.platform.LocalClipboardManager.current
        var copied by remember { mutableStateOf(false) }
        crash?.let { report ->
            Text("The app closed unexpectedly on ${report.lines().getOrNull(1) ?: "an earlier run"}. A report was saved (no keys or balances).",color=MaterialTheme.colorScheme.error)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick={ clip.setText(androidx.compose.ui.text.AnnotatedString(report)); copied=true },shape=RoundedCornerShape(14.dp)) { Text(if(copied) "Copied" else "Copy crash report") }
                TextButton(onClick={ CrashLog.clear(context); crash=null }) { Text("Clear") }
            }
        }
    } },confirmButton={ OutlinedButton(onClick={ about=false },shape=RoundedCornerShape(14.dp)) { Text("Close",fontWeight=FontWeight.Bold) } })
    if(network) NetworkSettingsDialog { network=false }
    if(chainServers) ChainServerDialog { chainServers=false }
}
internal data class SettingItem(val title: String,val subtitle: String,val icon: TwistIcon,val action: ()->Unit)
@Composable private fun SettingsCard(content: @Composable ColumnScope.()->Unit) {
    Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(18.dp),border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),modifier=Modifier.fillMaxWidth()) {
        Column(content=content)
    }
}
@Composable private fun SettingsDivider() = HorizontalDivider(Modifier.padding(start=70.dp,end=16.dp),color=MaterialTheme.colorScheme.outlineVariant)
@Composable private fun IconTile(icon: TwistIcon) {
    Surface(color=MaterialTheme.colorScheme.primary.copy(alpha=0.10f),shape=RoundedCornerShape(12.dp),modifier=Modifier.size(40.dp)) {
        Box(contentAlignment=Alignment.Center) { TwistIconView(icon,MaterialTheme.colorScheme.primary,20.dp) }
    }
}
@Composable private fun ToggleRow(icon: TwistIcon,title: String,subtitle: String,checked: Boolean,onChange: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title,fontWeight=FontWeight.Bold,fontSize=15.sp)
            Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked,onChange,modifier=Modifier.semantics { contentDescription=title })
    }
}
@Composable private fun SettingsGroup(title: String,items: List<SettingItem>) {
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        SectionHeader(title)
        SettingsCard {
            items.forEachIndexed { index,item ->
                Surface(onClick=item.action,color=Color.Transparent) {
                    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                        IconTile(item.icon)
                        Column(Modifier.weight(1f)) { Text(item.title,fontWeight=FontWeight.Bold,fontSize=15.sp); Text(item.subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                        TwistIconView(TwistIcon.CHEVRON,MaterialTheme.colorScheme.onSurfaceVariant,18.dp)
                    }
                }
                if(index<items.lastIndex) SettingsDivider()
            }
        }
    }
}
@Composable private fun NetworkSettingsDialog(onClose: ()->Unit) {
    val context=LocalContext.current
    val settings=remember { FulcrumSettings(context) }
    val initial=remember { settings.read() }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf(initial?.port?.toString() ?: "50002") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest=onClose,title={ Text("Network") },text={ Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(if(initial==null) "Using public TwistCoin nodes" else "Using your chosen secure server")
        TextButton(onClick={ settings.usePublicNodes(); onClose() }) { Text("Use public nodes") }
        OutlinedTextField(host,{ host=it },label={ Text("Secure server hostname") })
        OutlinedTextField(port,{ port=it },label={ Text("Port") })
        error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
    } },confirmButton={ TextButton(onClick={ try { settings.save(FulcrumEndpoint(host.trim(),port.toInt())); onClose() } catch(e:Exception) { error="Check hostname and port." } }) { Text("Save server") } },dismissButton={ TextButton(onClick=onClose) { Text("Close") } })
}




