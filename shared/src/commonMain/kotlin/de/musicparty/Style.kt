package de.musicparty

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.decodeToImageBitmap

internal val Navy = Color(0xFF0E1020)
internal val Ink = Color(0xFFF7F7FF)
internal val Accent = Color(0xFFB4A1FF)
internal val Panel = Color(0xFF22283D)
internal val Mist = Color(0xFFC9C9DD)
internal val Corners = RoundedCornerShape(20.dp)
internal val Line = Color.White.copy(alpha = .13f)

@Composable
internal fun Label(value: String, tint: Color = Accent) {
    Text(value.uppercase(), color = tint, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
        fontWeight = Bold, letterSpacing = 1.sp)
}

@Composable
internal fun Heading(value: String) {
    Text(value, fontSize = 39.sp, fontWeight = Bold, lineHeight = 39.sp, letterSpacing = (-2).sp)
}

@Composable
internal fun Action(value: String, enabled: Boolean = true, plain: Boolean = false, icon: Mark? = null, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, shape = Corners,
        colors = ButtonDefaults.buttonColors(containerColor = if (plain) Color.Transparent else Accent,
            contentColor = if (plain) Ink else Navy),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        if (icon != null && icon != Mark.Forward) {
            Glyph(icon, side = 16.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(value, fontWeight = Bold, fontSize = 17.sp)
        if (icon == Mark.Forward) {
            Spacer(Modifier.width(6.dp))
            Glyph(icon, side = 16.dp)
        }
    }
}

@Composable
internal fun ColumnScope.Gap() = Spacer(Modifier.weight(1f))

internal fun Modifier.tile() = clip(Corners).background(Panel).border(1.dp, Line, Corners)

@Composable
internal fun Header(back: (() -> Unit)?, account: String?, open: () -> Unit) {
    @Composable fun badge(text: String?, click: () -> Unit) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Panel).border(1.dp, Line, CircleShape)
            .semantics { contentDescription = if (text == null) "Back" else "Account" }
            .clickable(onClick = click), contentAlignment = Alignment.Center) {
            if (text == null) Glyph(Mark.Back) else Text(text, fontWeight = Bold, fontSize = 15.sp)
        }
    }
    Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) badge(null, back)
        Canvas(Modifier.size(28.dp)) {
            listOf(.32f, .68f, .98f, .52f, .26f).forEachIndexed { index, height ->
                val x = (.1f + index * .2f) * size.width
                val dy = (height - .15f) * size.height / 2
                drawLine(Accent, Offset(x, center.y - dy), Offset(x, center.y + dy), size.width * .15f, StrokeCap.Round)
            }
        }
        Text("Music Party", fontWeight = Bold, fontSize = 22.sp, letterSpacing = (-1).sp, modifier = Modifier.weight(1f))
        if (account != null) badge(account.split(" ").take(2).joinToString("") { it.take(1) }.uppercase(), open)
    }
}

internal fun DrawScope.star(x: Float, y: Float, r: Float, color: Color) {
    translate(x, y) {
        repeat(4) { i ->
            rotate(i * 90f, Offset.Zero) {
                val path = Path().apply {
                    moveTo(0f, -r)
                    quadraticTo(.1f*r, -.1f*r, r, 0f)
                    lineTo(0f, 0f)
                    close()
                }
                drawPath(path, color)
            }
        }
    }
}

@Composable
internal fun Orbit(play: Boolean = false) {
    Box(Modifier.fillMaxWidth().aspectRatio(300f/180), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 300f, pivot = Offset.Zero) {
                repeat(32) { star((it*93%300).toFloat(), (it*it*17%173).toFloat(), 1f + it%3, Ink) }
                fun ball(x: Float, y: Float, r: Float) {
                    drawCircle(Brush.radialGradient(
                        0f to Ink, .24f to Color(0xFFD5CDFF), .53f to Color(0xFFA290FF),
                        .78f to Color(0xFF613AD2), 1f to Color(0xFF201459),
                        center = Offset(x - .36f*r, y - .6f*r), radius = 1.6f*r), r, Offset(x,y))
                }
                rotate(-22f, Offset(150f,90f)) {
                    fun arcs(start: Float) {
                        repeat(3) {
                            val rx = 116f + it*14
                            val ry = 29f + it*7
                            drawArc(if (start == 0f) Ink else Accent, start, 180f, false,
                                Offset(150-rx,90-ry), Size(2*rx,2*ry), style = Stroke(1.2f))
                        }
                    }
                    arcs(180f)
                    ball(150f,90f,73f)
                    drawCircle(Ink,39f,Offset(150f,90f))
                    arcs(0f)
                }
                ball(46f,68f,14f)
                ball(243f,137f,9f)
                star(230f,41f,20f,Color(0xFFA4FFDF))
                star(81f,143f,12f,Ink)
            }
        }
        Text(if (play) "▶" else "7", fontWeight = FontWeight.Black, fontSize = 61.sp,
            color = Color(0xFF36237B), modifier = Modifier.graphicsLayer { rotationZ = if (play) 0f else -22f })
    }
}

@Composable
internal fun bitmap(data: String) = remember(data) {
    if (data.isEmpty()) null else runCatching { Base64.decode(data).decodeToImageBitmap() }.getOrNull()
}

@Composable
internal fun Cover(services: PartyServices, url: String, modifier: Modifier) {
    val data by produceState("", url) {
        value = ""
        if (url.isNotBlank()) value = attempt({}) { services.artwork(url) }.orEmpty()
    }
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Panel), contentAlignment = Alignment.Center) {
        val image = bitmap(data)
        if (image != null) Image(image, null, Modifier.fillMaxSize())
        else Glyph(Mark.Disc, Accent, 24.dp)
    }
}

internal suspend fun <T> attempt(failed: (String) -> Unit, block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    failed(e.message ?: "Something went wrong. Try again.")
    null
}

internal enum class Mark { Back, Forward, Open, Check, Empty, Plus, Minus, Play, Pause, Disc, Levels, Speaker, Phone, Computer, Up, Close }

@Composable
internal fun Glyph(mark: Mark, tint: Color = LocalContentColor.current, side: Dp = 20.dp) {
    Canvas(Modifier.size(side)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            fun line(x: Int, y: Int, u: Int, v: Int) = drawLine(tint,
                Offset(x.toFloat(), y.toFloat()), Offset(u.toFloat(), v.toFloat()), 2.4f, StrokeCap.Round)
            when (mark) {
                Mark.Back, Mark.Forward, Mark.Open -> {
                    val angle = when (mark) {
                        Mark.Back -> 180f
                        Mark.Open -> -45f
                        else -> 0f
                    }
                    rotate(angle, Offset(12f,12f)) {
                        line(3,12,21,12)
                        line(14,5,21,12)
                        line(14,19,21,12)
                    }
                }
                Mark.Up -> {
                    line(6,15,12,9)
                    line(12,9,18,15)
                }
                Mark.Close -> {
                    line(5,5,19,19)
                    line(5,19,19,5)
                }
                Mark.Speaker, Mark.Phone -> {
                    drawRoundRect(tint, Offset(5f,2f), Size(14f,20f), CornerRadius(3f), style = Stroke(2f))
                    if (mark == Mark.Phone) line(11,18,13,18)
                    else {
                        drawCircle(tint, 1.4f, Offset(12f,6f))
                        drawCircle(tint, 4f, Offset(12f,14f), style = Stroke(2f))
                    }
                }
                Mark.Computer -> {
                    drawRect(tint, Offset(4f,5f), Size(16f,12f), style = Stroke(2f))
                    line(2,20,22,20)
                }
                Mark.Check -> {
                    line(3,13,9,19)
                    line(9,19,21,5)
                }
                Mark.Empty -> drawCircle(tint, 9f, Offset(12f,12f), style = Stroke(2f))
                Mark.Plus, Mark.Minus -> {
                    line(4,12,20,12)
                    if (mark == Mark.Plus) line(12,4,12,20)
                }
                Mark.Play -> drawPath(Path().apply {
                    moveTo(5f,2f)
                    lineTo(21f,12f)
                    lineTo(5f,22f)
                    close()
                }, tint)
                Mark.Pause -> {
                    drawRect(tint, Offset(5f,3f), Size(5f,18f))
                    drawRect(tint, Offset(14f,3f), Size(5f,18f))
                }
                Mark.Disc -> {
                    drawCircle(tint, 10f, Offset(12f,12f), style = Stroke(2f))
                    drawCircle(tint, 3f, Offset(12f,12f))
                }
                Mark.Levels -> listOf(5,13,19,8,15,4).forEachIndexed { i, h ->
                    line(2+i*4,21,2+i*4,21-h)
                }
            }
        }
    }
}
