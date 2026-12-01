package org.twistcoin.wallet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The TwistCoin logo (the app's Ŧ mark), for headings and wallet rows. */
@Composable internal fun TwistLogo(size: androidx.compose.ui.unit.Dp = 22.dp, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.wallet_icon),null,modifier.size(size))
}

/** Section heading: a centred banner in capitals, with a tinted background, a border and the Twist logo at each end. */
/** The app's own mark (a braid of three strands); TwistLogo stays the TwistCoin coin icon. */
@Composable internal fun BraidLogo(size: Dp = 28.dp) {
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.braid_icon),"Braid Wallet",Modifier.size(size))
}

@Composable internal fun SectionHeader(title: String, caption: String? = null, accent: Color = MaterialTheme.colorScheme.primary) {
    Column(Modifier.fillMaxWidth().padding(top=4.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
        // Plain centred caps between two hairlines: clearly a heading, nothing that looks pressable, no coin-specific logo.
        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f),thickness=1.dp,color=MaterialTheme.colorScheme.outlineVariant)
            Text(title.uppercase(),fontSize=14.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=2.4.sp,color=accent,
                textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=1,
                modifier=Modifier.padding(horizontal=12.dp).semantics { heading() })
            HorizontalDivider(Modifier.weight(1f),thickness=1.dp,color=MaterialTheme.colorScheme.outlineVariant)
        }
        caption?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center) }
    }
}

/** Dark fill for solid buttons: ink on the light theme, a lifted slate on the dark theme so buttons never vanish into the background. */
@Composable internal fun solidInk(): Color = if(MaterialTheme.colorScheme.background.luminance()<0.5f) Color(0xff34445a) else TwistColors.Ink

/** A solid, raised action button (icon + label) for primary actions such as Backup. */
@Composable internal fun SolidButton(text: String, icon: TwistIcon? = null, background: Color = solidInk(), content: Color = Color.White,
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: ()->Unit) {
    Button(onClick=onClick,enabled=enabled,modifier=modifier.heightIn(min=48.dp),shape=RoundedCornerShape(14.dp),
        colors=ButtonDefaults.buttonColors(containerColor=background,contentColor=content),
        elevation=ButtonDefaults.buttonElevation(defaultElevation=3.dp,pressedElevation=1.dp),
        contentPadding=PaddingValues(horizontal=16.dp,vertical=10.dp)) {
        icon?.let { TwistIconView(it,content,18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text,fontWeight=FontWeight.Bold,maxLines=1)
    }
}

/** A link to another page or action, drawn as a clear pill button with an icon and an arrow. */
@Composable internal fun NavButton(text: String, icon: TwistIcon? = null, accent: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true,
    modifier: Modifier = Modifier, arrow: Boolean = true, onClick: ()->Unit) {
    OutlinedButton(onClick=onClick,enabled=enabled,modifier=modifier.heightIn(min=46.dp),shape=RoundedCornerShape(50),
        border=BorderStroke(1.5.dp,accent.copy(alpha=if(enabled) 0.55f else 0.2f)),
        colors=ButtonDefaults.outlinedButtonColors(containerColor=accent.copy(alpha=0.06f),contentColor=accent),
        contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp)) {
        icon?.let { TwistIconView(it,accent,18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text,fontWeight=FontWeight.Bold,maxLines=1)
        if(arrow) { Spacer(Modifier.width(6.dp)); TwistIconView(TwistIcon.CHEVRON,accent,14.dp) }
    }
}
