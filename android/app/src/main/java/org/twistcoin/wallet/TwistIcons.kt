package org.twistcoin.wallet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Simple stroke icons drawn in code, so the app needs no extra icon library. */
internal enum class TwistIcon { SEND, RECEIVE, SCAN, EYE, HOME, SETTINGS, BACK, PLUS, REFRESH, WALLET, CHEVRON, ACTIVITY, COINS, SHIELD, SEARCH, EDIT, COPY, SHARE, KEY, LOCK, BELL, CAMERA, GLOBE, INFO, THEME, BOOK }

@Composable internal fun TwistIconView(icon: TwistIcon, color: Color, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val w=this.size.width; val stroke=w*0.09f
        fun line(x1: Float,y1: Float,x2: Float,y2: Float) = drawLine(color,Offset(w*x1,w*y1),Offset(w*x2,w*y2),stroke,StrokeCap.Round)
        val style=Stroke(stroke,cap=StrokeCap.Round)
        when(icon) {
            TwistIcon.SEND -> { line(.28f,.72f,.72f,.28f); line(.34f,.28f,.72f,.28f); line(.72f,.28f,.72f,.66f) }
            TwistIcon.RECEIVE -> { line(.72f,.28f,.28f,.72f); line(.28f,.34f,.28f,.72f); line(.28f,.72f,.66f,.72f) }
            TwistIcon.SCAN -> {
                listOf(Offset(.15f,.15f),Offset(.85f,.15f),Offset(.15f,.85f),Offset(.85f,.85f)).forEach { c ->
                    val dx=if(c.x<.5f) .2f else -.2f; val dy=if(c.y<.5f) .2f else -.2f
                    line(c.x,c.y,c.x+dx,c.y); line(c.x,c.y,c.x,c.y+dy)
                }
                line(.3f,.5f,.7f,.5f)
            }
            TwistIcon.EYE -> {
                drawOval(color,Offset(w*.08f,w*.26f),Size(w*.84f,w*.48f),style=style)
                drawCircle(color,w*.12f,Offset(w*.5f,w*.5f),style=style)
            }
            TwistIcon.HOME -> { line(.14f,.48f,.5f,.18f); line(.5f,.18f,.86f,.48f); line(.24f,.42f,.24f,.84f); line(.76f,.42f,.76f,.84f); line(.24f,.84f,.76f,.84f) }
            TwistIcon.SETTINGS -> {
                drawCircle(color,w*.14f,Offset(w*.5f,w*.5f),style=style)
                for(i in 0 until 8) { val a=Math.PI*i/4; val c=Math.cos(a).toFloat(); val s=Math.sin(a).toFloat()
                    line(.5f+c*.26f,.5f+s*.26f,.5f+c*.38f,.5f+s*.38f) }
            }
            TwistIcon.BACK -> { line(.62f,.2f,.32f,.5f); line(.32f,.5f,.62f,.8f) }
            TwistIcon.PLUS -> { line(.5f,.2f,.5f,.8f); line(.2f,.5f,.8f,.5f) }
            TwistIcon.REFRESH -> {
                drawArc(color,30f,290f,false,Offset(w*.18f,w*.18f),Size(w*.64f,w*.64f),style=style)
                line(.78f,.2f,.8f,.4f); line(.8f,.4f,.6f,.4f)
            }
            TwistIcon.WALLET -> {
                drawRoundRect(color,Offset(w*.12f,w*.26f),Size(w*.76f,w*.54f),androidx.compose.ui.geometry.CornerRadius(w*.1f),style=style)
                line(.12f,.4f,.88f,.4f); line(.64f,.6f,.72f,.6f)
            }
            TwistIcon.CHEVRON -> { line(.38f,.22f,.66f,.5f); line(.66f,.5f,.38f,.78f) }
            TwistIcon.ACTIVITY -> { line(.1f,.55f,.3f,.55f); line(.3f,.55f,.42f,.25f); line(.42f,.25f,.58f,.8f); line(.58f,.8f,.7f,.45f); line(.7f,.45f,.9f,.45f) }
            TwistIcon.COINS -> {
                drawOval(color,Offset(w*.18f,w*.2f),Size(w*.64f,w*.24f),style=style)
                line(.18f,.32f,.18f,.68f); line(.82f,.32f,.82f,.68f)
                drawArc(color,0f,180f,false,Offset(w*.18f,w*.56f),Size(w*.64f,w*.24f),style=style)
                drawArc(color,0f,180f,false,Offset(w*.18f,w*.38f),Size(w*.64f,w*.24f),style=style)
            }
            TwistIcon.SHIELD -> { line(.5f,.12f,.84f,.26f); line(.84f,.26f,.78f,.6f); line(.78f,.6f,.5f,.88f); line(.5f,.88f,.22f,.6f); line(.22f,.6f,.16f,.26f); line(.16f,.26f,.5f,.12f); line(.36f,.5f,.47f,.61f); line(.47f,.61f,.66f,.4f) }
            TwistIcon.SEARCH -> { drawCircle(color,w*.24f,Offset(w*.44f,w*.44f),style=style); line(.62f,.62f,.86f,.86f) }
            TwistIcon.COPY -> {
                drawRoundRect(color,Offset(w*.34f,w*.34f),Size(w*.48f,w*.5f),androidx.compose.ui.geometry.CornerRadius(w*.08f),style=style)
                line(.18f,.64f,.18f,.24f); line(.18f,.24f,.22f,.18f); line(.22f,.18f,.6f,.18f)
            }
            TwistIcon.SHARE -> {
                drawCircle(color,w*.1f,Offset(w*.72f,w*.22f),style=style); drawCircle(color,w*.1f,Offset(w*.26f,w*.5f),style=style); drawCircle(color,w*.1f,Offset(w*.72f,w*.78f),style=style)
                line(.35f,.45f,.63f,.27f); line(.35f,.55f,.63f,.73f)
            }
            TwistIcon.KEY -> {
                drawCircle(color,w*.17f,Offset(w*.32f,w*.5f),style=style)
                line(.49f,.5f,.88f,.5f); line(.76f,.5f,.76f,.66f); line(.88f,.5f,.88f,.62f)
            }
            TwistIcon.LOCK -> {
                drawRoundRect(color,Offset(w*.2f,w*.44f),Size(w*.6f,w*.42f),androidx.compose.ui.geometry.CornerRadius(w*.08f),style=style)
                drawArc(color,180f,180f,false,Offset(w*.32f,w*.16f),Size(w*.36f,w*.4f),style=style)
                line(.5f,.6f,.5f,.7f)
            }
            TwistIcon.BELL -> {
                drawArc(color,180f,180f,false,Offset(w*.24f,w*.16f),Size(w*.52f,w*.5f),style=style)
                line(.24f,.41f,.24f,.66f); line(.76f,.41f,.76f,.66f); line(.16f,.72f,.84f,.72f); line(.24f,.66f,.16f,.72f); line(.76f,.66f,.84f,.72f)
                drawArc(color,0f,180f,false,Offset(w*.42f,w*.72f),Size(w*.16f,w*.14f),style=style)
            }
            TwistIcon.CAMERA -> {
                drawRoundRect(color,Offset(w*.1f,w*.3f),Size(w*.8f,w*.52f),androidx.compose.ui.geometry.CornerRadius(w*.1f),style=style)
                drawCircle(color,w*.14f,Offset(w*.5f,w*.56f),style=style)
                line(.36f,.3f,.42f,.2f); line(.42f,.2f,.58f,.2f); line(.58f,.2f,.64f,.3f)
            }
            TwistIcon.GLOBE -> {
                drawCircle(color,w*.36f,Offset(w*.5f,w*.5f),style=style)
                drawOval(color,Offset(w*.34f,w*.14f),Size(w*.32f,w*.72f),style=style)
                line(.14f,.5f,.86f,.5f)
            }
            TwistIcon.INFO -> { drawCircle(color,w*.36f,Offset(w*.5f,w*.5f),style=style); line(.5f,.46f,.5f,.7f); drawCircle(color,w*.05f,Offset(w*.5f,w*.32f)) }
            TwistIcon.THEME -> {
                drawCircle(color,w*.34f,Offset(w*.5f,w*.5f),style=style)
                drawArc(color,90f,180f,true,Offset(w*.16f,w*.16f),Size(w*.68f,w*.68f))
            }
            TwistIcon.BOOK -> {
                drawRoundRect(color,Offset(w*.2f,w*.12f),Size(w*.6f,w*.76f),androidx.compose.ui.geometry.CornerRadius(w*.08f),style=style)
                line(.34f,.12f,.34f,.88f); line(.46f,.36f,.68f,.36f); line(.46f,.5f,.68f,.5f)
            }
            TwistIcon.EDIT -> { line(.2f,.8f,.28f,.56f); line(.28f,.56f,.66f,.18f); line(.66f,.18f,.82f,.34f); line(.82f,.34f,.44f,.72f); line(.44f,.72f,.2f,.8f) }
        }
    }
}
