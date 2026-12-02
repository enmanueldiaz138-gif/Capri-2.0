
package com.capri.assistant

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent {
            CapriTheme {
                CapriChat()
            }
        }
    }
}

private val CapriBlack = Color(0xFF07050D)
private val CapriPink = Color(0xFFFF176B)
private val CapriGreen = Color(0xFF00F58A)
private val CapriBlue = Color(0xFF087CFF)
private val CapriText = Color(0xFFE8E6F0)
private val CapriMuted = Color(0xFF9A96A8)
private val CapriLine = Color(0xFF3A3A48)
private val CapriPurple = Color(0xFF9A55FF)

private const val WelcomeText =
    "Hola. Soy CAPRI. Sistemas activos. ¿Qué necesitas?"

private const val MaxMessageLength = 400

private data class ChatLine(val fromUser: Boolean, val text: String)

private val chatLinesSaver = listSaver<List<ChatLine>, String>(
    save = { value ->
        value.flatMap {
            listOf(if (it.fromUser) "1" else "0", it.text)
        }
    },
    restore = { saved ->
        if (saved.isEmpty() || saved.size % 2 != 0) {
            listOf(ChatLine(false, WelcomeText))
        } else {
            saved.chunked(2).map {
                ChatLine(it[0] == "1", it[1])
            }
        }
    },
)

@Composable
private fun CapriTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = CapriBlack,
            onBackground = CapriText,
            surface = CapriBlack,
            primary = CapriPink,
            secondary = CapriGreen,
        ),
        content = content,
    )
}

@Composable
private fun CapriChat() {
    var draft by rememberSaveable { mutableStateOf("") }

    var currentMood by rememberSaveable {
        mutableStateOf(CapriMood.NORMAL)
    }
    
    var isSpeaking by remember {
    mutableStateOf(false)
    }

    var lines by rememberSaveable(stateSaver = chatLinesSaver) {
        mutableStateOf(listOf(ChatLine(false, WelcomeText)))
    }

    val listState = rememberLazyListState()
val scope = rememberCoroutineScope()

LaunchedEffect(lines.size) {
    if (lines.isNotEmpty()) {
        listState.animateScrollToItem(lines.lastIndex)
    }
}

fun send() {
    val message = draft.trim()
    if (message.isEmpty() || isSpeaking) return

    draft = ""

    if (message.length > MaxMessageLength) {
        lines = lines +
            ChatLine(true, message.take(80) + "…") +
            ChatLine(false, "Ese mensaje es demasiado largo. Intenta resumirlo.")
        return
    }

    val response = CapriPersonality.respond(message)
    currentMood = response.mood

    lines = lines +
        ChatLine(true, message) +
        ChatLine(false, response.text)

    isSpeaking = true

    scope.launch {
        delay((response.text.length * 45L).coerceIn(1200L, 5000L))
        isSpeaking = false
    }
}

Column(
    modifier = Modifier
        .fillMaxSize()
        .background(CapriBlack)
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .imePadding(),
) {
    ChatHeader()

        CapriAvatar(
    mood = currentMood,
    isSpeaking = isSpeaking,
    modifier = Modifier
        .fillMaxWidth()
        .height(260.dp),

        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(
                horizontal = 12.dp,
                vertical = 10.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(lines, key = { index, _ -> index }) { _, line ->
                ChatBubble(line)
            }
        }

        ComposerBar(
            draft = draft,
            onDraftChange = { draft = it },
            onSend = ::send,
        )
    }
}

@Composable
private fun ChatHeader() {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CapriMark(Modifier.size(28.dp))

            Text(
                "CAPRI",
                modifier = Modifier.padding(start = 10.dp),
                color = CapriText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.sp,
            )

            Spacer(Modifier.weight(1f))

            Text(
                "HOLOGRAM",
                color = CapriGreen,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CapriPink.copy(alpha = 0.4f)),
        )
    }
}

@Composable
private fun CapriAvatar(
    mood: CapriMood,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "capri")
    val mouthMovement by transition.animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
        animation = tween(
            durationMillis = 180,
            easing = FastOutSlowInEasing
        ),
        repeatMode = RepeatMode.Reverse
    ),
    label = "mouthMovement"
)

    val hairSway by transition.animateFloat(
        initialValue = -2.0f,
        targetValue = 2.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 2200,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "hairSway"
    )

    val blink by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 3600
                0f at 0
                0f at 1650
                1f at 1720
                0f at 1800
                0f at 3600
            }
        ),
        label = "blink"
    )

    val floating by transition.animateFloat(
        initialValue = -2.5f,
        targetValue = 2.5f,
        animationSpec = infiniteRepeatable(
            tween(2400, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "floating",
    )

    val movement by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(3000, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "movement",
    )

    val glow by transition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1800),
            RepeatMode.Reverse,
        ),
        label = "glow",
    )

    val moodName = when (mood) {
        CapriMood.NORMAL -> "NEUTRAL"
        CapriMood.HAPPY -> "FELIZ"
        CapriMood.THINKING -> "PENSATIVA"
        CapriMood.CURIOUS -> "CURIOSA"
        CapriMood.SURPRISED -> "SORPRENDIDA"
    }

    Column(
        modifier = modifier.padding(top = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val sx = size.width / 320f
            val sy = size.height / 250f
            val bob = floating
            val drift = movement * 5f
            val hairOffset = hairSway * sx

            fun point(x: Float, y: Float) =
                Offset(x * sx, (y + bob) * sy)

            fun curved(
                startX: Float,
                startY: Float,
                commands: Path.() -> Unit,
            ): Path {
                return Path().apply {
                    moveTo(startX * sx, (startY + bob) * sy)
                    commands()
                }
            }

            fun Path.cubic(
                x1: Float, y1: Float,
                x2: Float, y2: Float,
                x3: Float, y3: Float,
            ) {
                cubicTo(
                    x1 * sx, (y1 + bob) * sy,
                    x2 * sx, (y2 + bob) * sy,
                    x3 * sx, (y3 + bob) * sy,
                )
            }

            fun Path.line(x: Float, y: Float) {
                lineTo(x * sx, (y + bob) * sy)
            }

            // Halo de luz posterior
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        CapriPink.copy(alpha = 0.13f * glow),
                        CapriPurple.copy(alpha = 0.07f),
                        Color.Transparent,
                    ),
                    center = point(160f, 112f),
                    radius = 125f * sx,
                ),
                radius = 125f * sx,
                center = point(160f, 112f),
            )

            drawCircle(
                CapriPurple.copy(alpha = 0.35f),
                91f * sx,
                point(160f, 112f),
                style = Stroke(1.2f * sx),
            )

            drawArc(
                CapriGreen.copy(alpha = 0.65f),
                205f,
                75f,
                false,
                topLeft = Offset(69f * sx, (21f + bob) * sy),
                size = Size(182f * sx, 182f * sy),
                style = Stroke(1.3f * sx),
            )
withTransform({
    translate(left = hairOffset)
}) {
            // Cabello: capa posterior con curvas

            // CABELLERA CAPRI 2.0 — SILUETA ANIME

            // Capa posterior: volumen principal
            val backHair = curved(100f, 112f) {
                cubic(72f, 105f, 43f, 82f, 43f, 48f)
                cubic(38f, 30f, 51f, 25f, 75f, 48f)
                cubic(64f, 17f, 76f, 5f, 103f, 35f)
                cubic(103f, 7f, 122f, -3f, 145f, 35f)
                cubic(157f, -9f, 180f, -4f, 188f, 35f)
                cubic(211f, 1f, 232f, 10f, 225f, 47f)
                cubic(258f, 13f, 280f, 25f, 251f, 68f)
                cubic(284f, 55f, 280f, 91f, 245f, 121f)
                cubic(211f, 151f, 131f, 151f, 100f, 112f)
                close()
            }

            drawPath(
                backHair,
                Brush.linearGradient(
                    listOf(
                        Color(0xFFFF91C1),
                        Color(0xFFFF176B),
                        Color(0xFF970044),
                    ),
                    start = point(70f, 5f),
                    end = point(255f, 150f),
                ),
            )

            // Mechón lateral izquierdo: puntas largas
            val leftLock = curved(105f, 65f) {
                cubic(78f, 45f, 53f, 22f, 31f, 20f)
                cubic(39f, 48f, 48f, 79f, 78f, 103f)
                cubic(55f, 94f, 34f, 90f, 20f, 75f)
                cubic(32f, 119f, 63f, 143f, 105f, 137f)
                cubic(91f, 111f, 92f, 85f, 105f, 65f)
                close()
            }

            drawPath(leftLock, Color(0xFFE20B63))

            // Mechón lateral derecho
            val rightLock = curved(215f, 65f) {
                cubic(244f, 43f, 267f, 21f, 289f, 20f)
                cubic(282f, 51f, 272f, 81f, 242f, 104f)
                cubic(266f, 94f, 285f, 88f, 300f, 72f)
                cubic(287f, 117f, 255f, 143f, 215f, 137f)
                cubic(229f, 111f, 228f, 85f, 215f, 65f)
                close()
            }

            drawPath(rightLock, Color(0xFFD80A60))

            // Picos superiores: cabello característico de CAPRI
            val topLock = curved(103f, 72f) {
                cubic(82f, 48f, 72f, 23f, 82f, 9f)
                cubic(99f, 13f, 111f, 27f, 119f, 48f)

                cubic(119f, 23f, 129f, 5f, 146f, -5f)
                cubic(158f, 15f, 160f, 33f, 160f, 52f)

                cubic(174f, 22f, 194f, 9f, 211f, 14f)
                cubic(216f, 33f, 207f, 51f, 197f, 65f)

                cubic(222f, 42f, 240f, 37f, 251f, 45f)
                cubic(245f, 67f, 226f, 83f, 211f, 91f)

                cubic(176f, 109f, 126f, 103f, 103f, 72f)
                close()
            }

            drawPath(
                topLock,
                Brush.linearGradient(
                    listOf(
                        Color(0xFFFF83B5),
                        Color(0xFFFF3D91),
                        Color(0xFFCB075C),
                    ),
                    start = point(105f, 0f),
                    end = point(220f, 105f),
                ),
            )

            // Mechones interiores para dar profundidad
            drawPath(
                curved(91f, 48f) {
                    cubic(102f, 28f, 111f, 25f, 122f, 51f)
                    cubic(112f, 46f, 102f, 45f, 91f, 48f)
                    close()
                },
                Color(0xFFFFB0D0),
            )

            drawPath(
                curved(164f, 42f) {
                    cubic(177f, 16f, 190f, 17f, 199f, 43f)
                    cubic(185f, 35f, 175f, 37f, 164f, 42f)
                    close()
                },
                Color(0xFFFFA1C8),
            )

            drawPath(
                curved(213f, 57f) {
                    cubic(228f, 42f, 241f, 43f, 246f, 58f)
                    cubic(234f, 55f, 223f, 57f, 213f, 67f)
                    close()
                },
                Color(0xFFFF8DBD),
            )

            // Puntas verdes entre los mechones
            drawPath(
                curved(78f, 78f) {
                    cubic(61f, 61f, 48f, 49f, 42f, 48f)
                    cubic(48f, 73f, 59f, 91f, 82f, 107f)
                    cubic(73f, 91f, 76f, 83f, 78f, 78f)
                    close()
                },
                CapriGreen,
            )

            drawPath(
                curved(239f, 79f) {
                    cubic(254f, 61f, 270f, 49f, 280f, 47f)
                    cubic(274f, 74f, 262f, 94f, 237f, 108f)
                    cubic(245f, 91f, 243f, 85f, 239f, 79f)
                    close()
                },
                CapriGreen,
            )

            drawPath(
                curved(137f, 38f) {
                    cubic(143f, 20f, 151f, 12f, 158f, 8f)
                    cubic(158f, 25f, 155f, 39f, 151f, 49f)
                    close()
                },
                Color(0xFFB6FF75),
            )

            drawPath(
                curved(199f, 43f) {
                    cubic(212f, 30f, 222f, 26f, 232f, 24f)
                    cubic(227f, 42f, 216f, 55f, 205f, 63f)
                    close()
                },
                Color(0xFFB6FF75),
            )
}
            // Cuello
            drawPath(
                curved(141f, 132f) {
                    line(179f, 132f)
                    line(183f, 155f)
                    line(137f, 155f)
                    close()
                },
                Color(0xFF17131F),
            )

            // Cuerpo estilizado
            val body = curved(129f, 145f) {
                cubic(143f, 137f, 177f, 137f, 191f, 145f)
                cubic(203f, 159f, 208f, 179f, 198f, 204f)
                cubic(190f, 221f, 179f, 235f, 160f, 238f)
                cubic(141f, 235f, 130f, 221f, 122f, 204f)
                cubic(112f, 180f, 117f, 158f, 129f, 145f)
                close()
            }

            drawPath(
                body,
                Brush.linearGradient(
                    listOf(
                        Color(0xFF302637),
                        Color(0xFF0D0A13),
                        Color(0xFF251321),
                    ),
                    start = point(110f, 145f),
                    end = point(205f, 235f),
                ),
            )

            // Brazos
            drawPath(
                curved(127f, 151f) {
                    cubic(112f, 153f, 99f, 172f, 88f, 202f)
                    cubic(83f, 212f, 75f, 208f, 79f, 198f)
                    cubic(89f, 166f, 101f, 148f, 121f, 143f)
                    close()
                },
                Color(0xFF19141F),
            )

            drawPath(
                curved(193f, 151f) {
                    cubic(208f, 153f, 221f, 172f, 232f, 202f)
                    cubic(237f, 212f, 245f, 208f, 241f, 198f)
                    cubic(231f, 166f, 219f, 148f, 199f, 143f)
                    close()
                },
                Color(0xFF19141F),
            )

            // Piernas
            drawPath(
                curved(137f, 216f) {
                    cubic(144f, 214f, 153f, 215f, 157f, 218f)
                    line(151f, 249f)
                    line(130f, 249f)
                    close()
                },
                Color(0xFF17131F),
            )

            drawPath(
                curved(163f, 218f) {
                    cubic(167f, 215f, 176f, 214f, 183f, 216f)
                    line(190f, 249f)
                    line(169f, 249f)
                    close()
                },
                Color(0xFF17131F),
            )

            // Líneas de energía del cuerpo
            drawLine(
                CapriPurple.copy(alpha = 0.85f),
                point(160f, 157f),
                point(160f, 220f),
                2f * sx,
            )

            drawLine(
                CapriPink,
                point(128f, 168f),
                point(111f, 197f),
                2f * sx,
            )

            drawLine(
                CapriPurple,
                point(192f, 168f),
                point(209f, 197f),
                2f * sx,
            )

            // Máscara verde
            val mask = curved(99f, 68f) {
                cubic(124f, 64f, 195f, 64f, 221f, 68f)
                cubic(225f, 90f, 230f, 112f, 218f, 130f)
                cubic(203f, 144f, 185f, 151f, 160f, 153f)
                cubic(135f, 151f, 117f, 144f, 102f, 130f)
                cubic(90f, 112f, 95f, 90f, 99f, 68f)
                close()
            }

            drawPath(
                mask,
                Brush.linearGradient(
                    listOf(
                        Color(0xFF72FFC0),
                        CapriGreen,
                        Color(0xFF00B86D),
                    ),
                    start = point(100f, 65f),
                    end = point(220f, 150f),
                ),
            )

            drawPath(
                mask,
                Color(0xFFB4FFD8),
                style = Stroke(1.5f * sx),
            )

            // Sombra de ojos
            drawPath(
                curved(105f, 87f) {
                    cubic(119f, 79f, 140f, 80f, 151f, 91f)
                    line(147f, 111f)
                    cubic(129f, 119f, 113f, 113f, 105f, 87f)
                    close()
                },
                Color(0xFF00734F).copy(alpha = 0.6f),
            )

            drawPath(
                curved(169f, 91f) {
                    cubic(180f, 80f, 201f, 79f, 215f, 87f)
                    cubic(207f, 113f, 191f, 119f, 173f, 111f)
                    close()
                },
                Color(0xFF00734F).copy(alpha = 0.6f),
            )

            // Ojos azules
            val eyeBlink = if (blink > 0.5f) 0.12f else 1f
            val eyeScale = when (mood) {
                CapriMood.SURPRISED -> 1.16f
                CapriMood.HAPPY -> 0.92f
                else -> 1f
            }

            val pupilShift = when (mood) {
                CapriMood.CURIOUS -> 4f
                CapriMood.THINKING -> -4f
                else -> 0f
            }

            val eyeY = if (mood == CapriMood.THINKING) 101f else 99f

            
listOf(126f, 194f).forEach { eyeX ->
    val center = point(eyeX, eyeY)

    withTransform({
        scale(
            scaleX = 1f,
            scaleY = eyeBlink,
            pivot = center
        )
    }) {
        drawCircle(
            Color(0xFF003A42),
            20f * sx * eyeScale,
            center,
        )

        drawCircle(
            CapriBlue.copy(alpha = 0.25f),
            17f * sx * eyeScale,
            center,
        )

        drawCircle(
            CapriBlue,
            13f * sx * eyeScale,
            Offset(
                center.x + pupilShift * sx,
                center.y,
            ),
        )

        drawCircle(
            Color(0xFF9DE4FF),
            5f * sx,
            Offset(
                center.x + (pupilShift - 3f) * sx,
                center.y - 4f * sy,
            ),
        )
    }
}


            // Boca y expresiones
val mouthOffset = if (isSpeaking) {
    mouthMovement * 5f
} else {
    0f
}

when (mood) {
    CapriMood.HAPPY -> {
        drawLine(
            Color.White,
            point(143f, 134f - mouthOffset),
            point(160f, 140f + mouthOffset),
            2.5f * sx,
            cap = StrokeCap.Round,
        )
        drawLine(
            Color.White,
            point(160f, 140f + mouthOffset),
            point(177f, 134f - mouthOffset),
            2.5f * sx,
            cap = StrokeCap.Round,
        )
    }

    CapriMood.SURPRISED -> {
        drawOval(
            Color.White,
            topLeft = point(155f, 131f),
            size = Size(10f * sx, (10f + mouthOffset) * sy),
        )
    }

    else -> {
        drawLine(
            Color.White,
            point(145f, 136f),
            point(175f, 136f),
            (2f + mouthOffset * 0.3f) * sx,
            cap = StrokeCap.Round,
        )
    }
}


@Composable
private fun CapriAvatar(
    mood: CapriMood,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "capri")

    val hairSway by transition.animateFloat(
        initialValue = -2f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            tween(2200, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "hairSway"
    )

    val blink by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 3600
                0f at 0
                0f at 1650
                1f at 1720
                0f at 1800
                0f at 3600
            }
        ),
        label = "blink"
    )

    val floating by transition.animateFloat(
        initialValue = -2f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            tween(2400),
            RepeatMode.Reverse
        ),
        label = "floating"
    )

    val movement by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(3000),
            RepeatMode.Reverse
        ),
        label = "movement"
    )

    val glow by transition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1800),
            RepeatMode.Reverse
        ),
        label = "glow"
    )

    val mouthMovement by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(180),
            RepeatMode.Reverse
        ),
        label = "mouthMovement"
    )

    val moodName = when (mood) {
        CapriMood.NORMAL -> "NEUTRAL"
        CapriMood.HAPPY -> "FELIZ"
        CapriMood.THINKING -> "PENSATIVA"
        CapriMood.CURIOUS -> "CURIOSA"
        CapriMood.SURPRISED -> "SORPRENDIDA"
    }

    Column(
        modifier = modifier.padding(top = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val sx = size.width / 320f
            val sy = size.height / 360f

            val bob = floating
            val drift = movement * 5f
            val hairOffset = hairSway * sx

            fun point(x: Float, y: Float) =
                Offset(x * sx, (y + bob) * sy)

            fun curved(
                startX: Float,
                startY: Float,
                commands: Path.() -> Unit,
            ): Path {
                return Path().apply {
                    moveTo(startX * sx, (startY + bob) * sy)
                    commands()
                }
            }

            fun Path.cubic(
                x1: Float, y1: Float,
                x2: Float, y2: Float,
                x3: Float, y3: Float,
            ) {
                cubicTo(
                    x1 * sx, (y1 + bob) * sy,
                    x2 * sx, (y2 + bob) * sy,
                    x3 * sx, (y3 + bob) * sy,
                )
            }

            fun Path.line(x: Float, y: Float) {
                lineTo(x * sx, (y + bob) * sy)
            }

            // FONDO HOLOGRAFICO
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        CapriPink.copy(alpha = 0.17f * glow),
                        CapriPurple.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = point(160f, 180f),
                    radius = 170f * sx
                ),
                radius = 170f * sx,
                center = point(160f, 180f)
            )

            drawCircle(
                CapriPurple.copy(alpha = 0.45f),
                145f * sx,
                point(160f, 180f),
                style = Stroke(1.4f * sx)
            )

            drawArc(
                CapriPink.copy(alpha = 0.75f),
                205f,
                105f,
                false,
                topLeft = Offset(35f * sx, (35f + bob) * sy),
                size = Size(250f * sx, 250f * sy),
                style = Stroke(1.5f * sx)
            )

            // CUERPO: PIERNAS
            drawPath(
                curved(137f, 272f) {
                    cubic(125f, 289f, 119f, 321f, 111f, 347f)
                    line(130f, 352f)
                    cubic(147f, 330f, 153f, 306f, 157f, 278f)
                    close()
                },
                Brush.linearGradient(
                    listOf(
                        Color(0xFF24202E),
                        Color(0xFF08070D)
                    )
                )
            )

            drawPath(
                curved(166f, 273f) {
                    cubic(181f, 292f, 190f, 319f, 205f, 346f)
                    line(224f, 341f)
                    cubic(218f, 309f, 205f, 281f, 187f, 266f)
                    close()
                },
                Color(0xFF100D18)
            )

            // Botas angulares
            drawPath(
                curved(111f, 342f) {
                    line(130f, 346f)
                    line(135f, 356f)
                    line(105f, 356f)
                    close()
                },
                Color(0xFF09070D)
            )

            drawPath(
                curved(205f, 340f) {
                    line(224f, 337f)
                    line(239f, 352f)
                    line(210f, 356f)
                    close()
                },
                Color(0xFF09070D)
            )

            // Detalles verdes de las piernas
            drawPath(
                curved(131f, 299f) {
                    line(149f, 310f)
                    line(135f, 333f)
                    line(123f, 325f)
                    close()
                },
                CapriGreen
            )

            drawPath(
                curved(187f, 307f) {
                    line(203f, 321f)
                    line(215f, 337f)
                    line(201f, 339f)
                    close()
                },
                CapriPink
            )

            // BRAZO IZQUIERDO LEVANTADO
            drawPath(
                curved(126f, 205f) {
                    cubic(105f, 199f, 88f, 178f, 72f, 156f)
                    cubic(61f, 143f, 55f, 127f, 61f, 119f)
                    line(72f, 122f)
                    cubic(79f, 143f, 98f, 158f, 113f, 169f)
                    line(143f, 188f)
                    close()
                },
                Color(0xFF100D17)
            )

            // Mano izquierda
            drawPath(
                curved(61f, 121f) {
                    cubic(49f, 112f, 44f, 99f, 49f, 91f)
                    line(54f, 88f)
                    line(58f, 108f)
                    line(62f, 83f)
                    line(68f, 82f)
                    line(68f, 106f)
                    line(77f, 91f)
                    line(83f, 95f)
                    line(73f, 116f)
                    line(70f, 128f)
                    close()
                },
                Color(0xFF17121E)
            )

            // Brazo derecho descendente
            drawPath(
                curved(187f, 202f) {
                    cubic(207f, 200f, 221f, 221f, 234f, 246f)
                    cubic(240f, 260f, 246f, 272f, 257f, 278f)
                    line(247f, 290f)
                    cubic(227f, 276f, 216f, 254f, 206f, 235f)
                    line(177f, 220f)
                    close()
                },
                Color(0xFF110D18)
            )

            // Mano derecha
            drawPath(
                curved(248f, 278f) {
                    line(258f, 270f)
                    line(265f, 277f)
                    line(255f, 294f)
                    line(270f, 284f)
                    line(274f, 290f)
                    line(258f, 307f)
                    line(245f, 299f)
                    close()
                },
                Color(0xFF17121E)
            )

            // TORSO GEOMETRICO
            val torso = curved(127f, 185f) {
                cubic(143f, 176f, 177f, 176f, 193f, 187f)
                line(207f, 235f)
                line(188f, 279f)
                line(160f, 291f)
                line(130f, 277f)
                line(111f, 234f)
                close()
            }

            drawPath(
                torso,
                Brush.linearGradient(
                    listOf(
                        Color(0xFF302536),
                        Color(0xFF09070D),
                        Color(0xFF1D1222)
                    ),
                    start = point(110f, 180f),
                    end = point(205f, 290f)
                )
            )

            // Armadura verde del hombro izquierdo
            drawPath(
                curved(121f, 188f) {
                    line(139f, 181f)
                    line(151f, 204f)
                    line(132f, 220f)
                    line(115f, 207f)
                    close()
                },
                CapriGreen
            )

            // Armadura rosa del hombro derecho
            drawPath(
                curved(181f, 182f) {
                    line(199f, 190f)
                    line(211f, 213f)
                    line(191f, 224f)
                    line(176f, 204f)
                    close()
                },
                CapriPink
            )

            // Diseño angular del pecho
            drawPath(
                curved(144f, 205f) {
                    line(160f, 218f)
                    line(176f, 205f)
                    line(184f, 237f)
                    line(160f, 258f)
                    line(136f, 237f)
                    close()
                },
                Color(0xFFE90C68)
            )

            drawPath(
                curved(160f, 218f) {
                    line(176f, 205f)
                    line(184f, 237f)
                    line(160f, 258f)
                    close()
                },
                CapriPink
            )

            drawPath(
                curved(135f, 239f) {
                    line(160f, 258f)
                    line(151f, 275f)
                    line(130f, 263f)
                    close()
                },
                CapriGreen
            )

            // LINEAS DE ENERGIA DEL TRAJE
            drawLine(
                CapriPurple,
                point(113f, 218f),
                point(94f, 239f),
                2.5f * sx
            )

            drawLine(
                CapriPink,
                point(190f, 226f),
                point(209f, 247f),
                2.5f * sx
            )

            drawLine(
                CapriGreen,
                point(160f, 260f),
                point(160f, 283f),
                2.5f * sx
            )

            // CUELLO
            drawPath(
                curved(143f, 158f) {
                    line(177f, 158f)
                    line(181f, 193f)
                    line(160f, 207f)
                    line(137f, 193f)
                    close()
                },
                Color(0xFF17121F)
            )

            drawPath(
                curved(145f, 173f) {
                    line(160f, 190f)
                    line(176f, 173f)
                    line(170f, 194f)
                    line(160f, 201f)
                    line(150f, 194f)
                    close()
                },
                CapriGreen
            )

            // CABELLO POSTERIOR
            withTransform({
                translate(left = hairOffset)
            }) {
                val backHair = curved(103f, 125f) {
                    cubic(67f, 112f, 37f, 91f, 34f, 54f)
                    line(14f, 17f)
                    cubic(46f, 23f, 66f, 43f, 81f, 66f)

                    line(60f, 8f)
                    cubic(93f, 8f, 108f, 37f, 120f, 55f)

                    line(112f, 2f)
                    cubic(148f, 0f, 157f, 35f, 162f, 52f)

                    line(191f, 1f)
                    cubic(211f, 15f, 213f, 39f, 210f, 57f)

                    line(271f, 14f)
                    cubic(282f, 44f, 262f, 85f, 238f, 112f)

                    cubic(209f, 151f, 132f, 155f, 103f, 125f)
                    close()
                }

                drawPath(
                    backHair,
                    Brush.linearGradient(
                        listOf(
                            Color(0xFFFF83BA),
                            Color(0xFFFF176B),
                            Color(0xFF9B064F)
                        ),
                        start = point(50f, 5f),
                        end = point(260f, 155f)
                    )
                )

                // MECHONES LATERALES AFILADOS
                drawPath(
                    curved(105f, 78f) {
                        line(18f, 43f)
                        cubic(39f, 86f, 65f, 115f, 105f, 150f)
                        line(63f, 130f)
                        line(27f, 126f)
                        cubic(58f, 158f, 84f, 166f, 115f, 154f)
                        close()
                    },
                    Color(0xFFE50963)
                )

                drawPath(
                    curved(215f, 78f) {
                        line(302f, 43f)
                        cubic(280f, 87f, 254f, 117f, 215f, 150f)
                        line(258f, 130f)
                        line(294f, 125f)
                        cubic(264f, 158f, 237f, 166f, 205f, 154f)
                        close()
                    },
                    Color(0xFFD90961)
                )

                // PICOS SUPERIORES
                val topHair = curved(85f, 93f) {
                    line(58f, 17f)
                    cubic(82f, 21f, 100f, 44f, 112f, 65f)

                    line(111f, 0f)
                    cubic(140f, 14f, 150f, 40f, 157f, 65f)

                    line(183f, 4f)
                    cubic(206f, 18f, 208f, 46f, 202f, 69f)

                    line(259f, 17f)
                    cubic(253f, 51f, 236f, 78f, 214f, 99f)

                    cubic(177f, 125f, 119f, 124f, 85f, 93f)
                    close()
                }

                drawPath(
                    topHair,
                    Brush.linearGradient(
                        listOf(
                            Color(0xFFFFA0CA),
                            Color(0xFFFF3D91),
                            Color(0xFFCB075C)
                        ),
                        start = point(100f, 0f),
                        end = point(220f, 120f)
                    )
                )

                // MECHONES DE FRONTAL
                drawPath(
                    curved(106f, 78f) {
                        cubic(92f, 51f, 91f, 29f, 108f, 18f)
                        cubic(124f, 33f, 127f, 54f, 137f, 76f)
                        line(121f, 65f)
                        close()
                    },
                    Color(0xFFFF70AC)
                )

                drawPath(
                    curved(145f, 75f) {
                        line(164f, 5f)
                        cubic(183f, 30f, 181f, 51f, 181f, 77f)
                        line(162f, 64f)
                        close()
                    },
                    Color(0xFFFF8ABC)
                )

                drawPath(
                    curved(191f, 78f) {
                        cubic(207f, 42f, 225f, 28f, 245f, 31f)
                        cubic(233f, 58f, 218f, 76f, 201f, 91f)
                        close()
                    },
                    Color(0xFFFF5A9D)
                )

                // PUNTAS VERDES INTEGRADAS
                drawPath(
                    curved(73f, 91f) {
                        line(25f, 64f)
                        cubic(43f, 94f, 56f, 110f, 85f, 128f)
                        line(73f, 104f)
                        close()
                    },
                    CapriGreen
                )

                drawPath(
                    curved(246f, 90f) {
                        line(290f, 62f)
                        cubic(274f, 93f, 260f, 111f, 233f, 128f)
                        line(245f, 105f)
                        close()
                    },
                    CapriGreen
                )

                drawPath(
                    curved(125f, 38f) {
                        line(144f, 12f)
                        line(140f, 53f)
                        close()
                    },
                    Color(0xFFB6FF75)
                )

                drawPath(
                    curved(204f, 43f) {
                        line(230f, 20f)
                        line(215f, 58f)
                        close()
                    },
                    Color(0xFFB6FF75)
                )

                // REFLEJOS DEL CABELLO
                drawPath(
                    curved(92f, 45f) {
                        cubic(108f, 27f, 118f, 34f, 126f, 57f)
                        cubic(110f, 48f, 101f, 47f, 92f, 45f)
                        close()
                    },
                    Color(0xFFFFC0D9).copy(alpha = 0.8f)
                )

                drawPath(
                    curved(181f, 35f) {
                        cubic(194f, 21f, 208f, 28f, 216f, 47f)
                        cubic(201f, 41f, 191f, 39f, 181f, 35f)
                        close()
                    },
                    Color(0xFFFFB0D0).copy(alpha = 0.75f)
                )
            }

            // MASCARA ANGULAR
            val mask = curved(99f, 94f) {
                line(124f, 85f)
                line(195f, 85f)
                line(221f, 95f)
                line(229f, 124f)
                cubic(221f, 151f, 198f, 169f, 160f, 179f)
                cubic(122f, 169f, 99f, 151f, 91f, 124f)
                close()
            }

            drawPath(
                mask,
                Brush.linearGradient(
                    listOf(
                        Color(0xFF9AFFD0),
                        CapriGreen,
                        Color(0xFF00A866)
                    ),
                    start = point(100f, 85f),
                    end = point(220f, 180f)
                )
            )

            drawPath(
                mask,
                Color(0xFFD0FFE7),
                style = Stroke(2f * sx)
            )

            // MARCO OSCURO DE LOS OJOS
            drawPath(
                curved(104f, 108f) {
                    cubic(119f, 96f, 141f, 99f, 151f, 113f)
                    line(149f, 145f)
                    cubic(129f, 154f, 110f, 145f, 104f, 108f)
                    close()
                },
                Color(0xFF006345)
            )

            drawPath(
                curved(169f, 113f) {
                    cubic(180f, 99f, 201f, 96f, 216f, 108f)
                    cubic(210f, 145f, 191f, 154f, 171f, 145f)
                    close()
                },
                Color(0xFF006345)
            )

            // OJOS AZULES
            val eyeBlink = if (blink > 0.5f) 0.12f else 1f

            val eyeScale = when (mood) {
                CapriMood.SURPRISED -> 1.15f
                CapriMood.HAPPY -> 0.92f
                else -> 1f
            }

            val pupilShift = when (mood) {
                CapriMood.CURIOUS -> 4f
                CapriMood.THINKING -> -4f
                else -> 0f
            }

            val eyeY = if (mood == CapriMood.THINKING) 119f else 117f

            listOf(126f, 194f).forEach { eyeX ->
                val center = point(eyeX, eyeY)

                withTransform({
                    scale(
                        scaleX = 1f,
                        scaleY = eyeBlink,
                        pivot = center
                    )
                }) {
                    drawCircle(
                        Color(0xFF001E2C),
                        21f * sx * eyeScale,
                        center
                    )

                    drawCircle(
                        Color(0xFF005B9E),
                        17f * sx * eyeScale,
                        center
                    )

                    drawCircle(
                        CapriBlue,
                        13f * sx * eyeScale,
                        Offset(
                            center.x + pupilShift * sx,
                            center.y
                        )
                    )

                    drawCircle(
                        Color(0xFFA8E9FF),
                        5f * sx,
                        Offset(
                            center.x + (pupilShift - 3f) * sx,
                            center.y - 5f * sy
                        )
                    )
                }
            }

            // SONRISA Y EXPRESIONES
            val mouthOffset =
                if (isSpeaking) mouthMovement * 4f else 0f

            when (mood) {
                CapriMood.HAPPY -> {
                    drawPath(
                        curved(139f, 151f) {
                            line(160f, 160f + mouthOffset)
                            line(181f, 151f)
                            cubic(170f, 174f, 150f, 174f, 139f, 151f)
                            close()
                        },
                        Color.White
                    )
                }

                CapriMood.SURPRISED -> {
                    drawOval(
                        Color.White,
                        topLeft = point(154f, 148f),
                        size = Size(
                            13f * sx,
                            (15f + mouthOffset) * sy
                        )
                    )
                }

                else -> {
                    drawLine(
                        Color.White,
                        point(144f, 157f),
                        point(176f, 157f + mouthOffset),
                        2.5f * sx,
                        cap = StrokeCap.Round
                    )
                }
            }

            // DETALLES DE LA MASCARA
            drawLine(
                Color(0xFFD0FFE7),
                point(101f, 140f),
                point(116f, 147f),
                1.5f * sx
            )

            drawLine(
                Color(0xFFD0FFE7),
                point(219f, 140f),
                point(204f, 147f),
                1.5f * sx
            )

            // CIRCUITOS
            drawLine(
                CapriGreen,
                point(104f, 160f),
                point(119f, 168f),
                2f * sx
            )

            drawLine(
                CapriGreen,
                point(216f, 160f),
                point(201f, 168f),
                2f * sx
            )

            // PARTICULAS DIGITALES
            val particles = listOf(
                Triple(25f, 180f + drift, CapriPink),
                Triple(291f, 193f - drift, CapriGreen),
                Triple(42f, 251f - drift, CapriPurple),
                Triple(279f, 264f + drift, CapriPink),
                Triple(48f, 42f + drift, CapriGreen),
                Triple(270f, 52f - drift, CapriPink),
                Triple(17f, 112f - drift, CapriGreen),
                Triple(303f, 125f + drift, CapriPurple),
            )

            particles.forEachIndexed { index, particle ->
                val center = point(particle.first, particle.second)
                val radius = if (index % 3 == 0) 4f else 2.5f

                drawCircle(
                    particle.third.copy(alpha = 0.2f),
                    radius * 2.5f * sx,
                    center
                )

                drawCircle(
                    particle.third,
                    radius * sx,
                    center
                )
            }

            // FRAGMENTOS HOLOGRAFICOS
            drawPath(
                curved(42f, 221f + drift) {
                    line(57f, 203f + drift)
                    line(54f, 232f + drift)
                    close()
                },
                CapriPink
            )

            drawPath(
                curved(274f, 226f - drift) {
                    line(290f, 207f - drift)
                    line(284f, 239f - drift)
                    close()
                },
                CapriGreen
            )

            // BASE DE PROYECCION
            drawLine(
                CapriGreen.copy(alpha = 0.65f),
                point(107f, 354f),
                point(213f, 354f),
                1.5f * sx
            )

            drawArc(
                CapriPurple.copy(alpha = 0.75f),
                0f,
                180f,
                false,
                topLeft = Offset(88f * sx, (330f + bob) * sy),
                size = Size(144f * sx, 36f * sy),
                style = Stroke(1.5f * sx)
            )
        }

        Text(
            text = moodName,
            color = CapriGreen,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(bottom = 5.dp)
        )
    }
}

@Composable
private fun ChatBubble(line: ChatLine) {
    val mine = line.fromUser

    val shape = if (mine) {
        RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 16.dp,
            bottomEnd = 4.dp,
            bottomStart = 16.dp,
        )
    } else {
        RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 16.dp,
            bottomEnd = 16.dp,
            bottomStart = 4.dp,
        )
    }

    val accent = if (mine) CapriPink else CapriGreen
    val fill = if (mine) Color(0xFF1A121C) else Color(0xFF0E1916)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Text(
            if (mine) "Tú" else "CAPRI",
            color = accent,
            fontSize = 11.sp,
            modifier = Modifier.padding(
                start = 4.dp,
                end = 4.dp,
                bottom = 2.dp,
            ),
        )

        Text(
            text = line.text,
            color = CapriText,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .background(fill, shape)
                .border(1.dp, accent.copy(alpha = 0.75f), shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun ComposerBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text("Escribe aquí") },
            textStyle = androidx.compose.ui.text.TextStyle(
                color = CapriText,
                fontSize = 15.sp,
            ),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = CapriText,
                unfocusedTextColor = CapriText,
                disabledTextColor = CapriMuted,
                focusedBorderColor = CapriGreen,
                unfocusedBorderColor = CapriLine,
                cursorColor = CapriGreen,
                focusedPlaceholderColor = CapriMuted,
                unfocusedPlaceholderColor = CapriMuted,
            ),
        )

        Spacer(Modifier.width(8.dp))

        Button(
            onClick = onSend,
            enabled = draft.isNotBlank(),
            modifier = Modifier.height(56.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = CapriPink,
                contentColor = CapriBlack,
                disabledContainerColor = Color(0xFF2A2430),
                disabledContentColor = CapriMuted,
            ),
        ) {
            Text(
                "Enviar",
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CapriMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f

        drawCircle(
            color = CapriPink,
            radius = radius * 0.78f,
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )

        drawCircle(
            color = CapriGreen,
            radius = radius * 0.42f,
            center = center,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}
