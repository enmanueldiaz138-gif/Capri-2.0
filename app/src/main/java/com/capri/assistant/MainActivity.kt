
package com.capri.assistant

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
private val CapriDark = Color(0xFF111019)

private const val WelcomeText =
    "Hola. Soy CAPRI. Sistemas activos. ¿Qué necesitas?"

private const val MaxMessageLength = 400

private data class ChatLine(val fromUser: Boolean, val text: String)

private val chatLinesSaver = listSaver<List<ChatLine>, String>(
    save = { value ->
        value.flatMap { line ->
            listOf(if (line.fromUser) "1" else "0", line.text)
        }
    },
    restore = { saved ->
        if (saved.isEmpty() || saved.size % 2 != 0) {
            listOf(ChatLine(false, WelcomeText))
        } else {
            saved.chunked(2).map { parts ->
                ChatLine(parts[0] == "1", parts[1])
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

    var lines by rememberSaveable(stateSaver = chatLinesSaver) {
        mutableStateOf(listOf(ChatLine(false, WelcomeText)))
    }

    val listState = rememberLazyListState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty()) return

        draft = ""

        if (text.length > MaxMessageLength) {
            lines = lines + ChatLine(true, text.take(80) + "…") +
                ChatLine(false, "Ese mensaje es demasiado largo. Intenta resumirlo.")
            return
        }

        val response = CapriPersonality.respond(text)
        currentMood = response.mood

        lines = lines +
            ChatLine(true, text) +
            ChatLine(false, response.text)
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
            CapriMark(modifier = Modifier.size(28.dp))

            Text(
                text = "CAPRI",
                modifier = Modifier.padding(start = 10.dp),
                color = CapriText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.sp,
            )

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = "HOLOGRAM",
                color = CapriGreen,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CapriPink.copy(alpha = 0.4f)),
        )
    }
}

@Composable
private fun CapriAvatar(
    mood: CapriMood,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "capri_motion")

    val floating by transition.animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "floating",
    )

    val fragmentMotion by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "fragments",
    )

    val glowPulse by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800),
            repeatMode = RepeatMode.Reverse,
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
        modifier = modifier.padding(top = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val sx = size.width / 320f
            val sy = size.height / 250f
            val bob = floating

            fun p(x: Float, y: Float): Offset =
                Offset(x * sx, (y + bob) * sy)

            fun path(vararg values: Float): Path {
                return Path().apply {
                    moveTo(values[0] * sx, (values[1] + bob) * sy)
                    var i = 2
                    while (i < values.size) {
                        lineTo(values[i] * sx, (values[i + 1] + bob) * sy)
                        i += 2
                    }
                    close()
                }
            }

            // Fondo holográfico sutil
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        CapriPink.copy(alpha = 0.12f * glowPulse),
                        CapriPurple.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                    center = p(160f, 110f),
                    radius = 125f * sx,
                ),
                radius = 125f * sx,
                center = p(160f, 110f),
            )

            // Aro digital posterior
            drawCircle(
                color = CapriPurple.copy(alpha = 0.35f),
                radius = 91f * sx,
                center = p(160f, 112f),
                style = Stroke(width = 1.2f * sx),
            )

            drawArc(
                color = CapriGreen.copy(alpha = 0.7f),
                startAngle = 205f,
                sweepAngle = 75f,
                useCenter = false,
                topLeft = Offset(69f * sx, (21f + bob) * sy),
                size = androidx.compose.ui.geometry.Size(182f * sx, 182f * sy),
                style = Stroke(width = 1.5f * sx),
            )

            // Cabello posterior: gran masa asimétrica
            drawPath(
                path(
                    93f, 91f, 66f, 69f, 48f, 29f,
                    82f, 42f, 94f, 8f, 122f, 35f,
                    144f, 5f, 165f, 34f, 196f, 12f,
                    213f, 43f, 263f, 20f, 245f, 67f,
                    270f, 59f, 246f, 103f, 224f, 129f,
                    92f, 132f
                ),
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFFF4B91),
                        CapriPink,
                        Color(0xFF9D145B),
                    ),
                    start = p(80f, 10f),
                    end = p(245f, 135f),
                ),
            )

            // Mechones superiores
            drawPath(
                path(
                    91f, 71f, 72f, 16f, 112f, 48f,
                    132f, 2f, 149f, 47f, 170f, 11f,
                    179f, 58f, 201f, 19f, 207f, 65f,
                    187f, 87f, 111f, 91f
                ),
                Color(0xFFFF70A9),
            )

            drawPath(
                path(
                    78f, 87f, 36f, 52f, 59f, 105f,
                    31f, 92f, 61f, 139f, 97f, 129f
                ),
                Color(0xFFD91466),
            )

            drawPath(
                path(
                    224f, 79f, 277f, 47f, 248f, 105f,
                    285f, 91f, 249f, 145f, 216f, 128f
                ),
                Color(0xFFE51C70),
            )

            // Puntas verdes integradas en el cabello
            drawPath(
                path(66f, 75f, 44f, 50f, 55f, 91f, 79f, 108f),
                CapriGreen,
            )

            drawPath(
                path(235f, 77f, 267f, 51f, 249f, 98f, 229f, 112f),
                CapriGreen,
            )

            drawPath(
                path(119f, 36f, 132f, 9f, 137f, 48f),
                Color(0xFFB6FF72),
            )

            drawPath(
                path(192f, 44f, 215f, 24f, 205f, 62f),
                Color(0xFFB6FF72),
            )

            // Cuello
            drawPath(
                path(
                    139f, 129f, 181f, 129f,
                    180f, 151f, 140f, 151f
                ),
                Color(0xFF17131F),
            )

            // Cuerpo principal
            drawPath(
                path(
                    128f, 143f, 192f, 143f,
                    211f, 173f, 195f, 213f,
                    180f, 232f, 140f, 232f,
                    125f, 213f, 109f, 173f
                ),
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF282131),
                        Color(0xFF0D0A13),
                        Color(0xFF211426),
                    ),
                    start = p(110f, 145f),
                    end = p(205f, 230f),
                ),
            )

            // Detalle central del torso
            drawLine(
                CapriPurple.copy(alpha = 0.8f),
                p(160f, 153f),
                p(160f, 211f),
                strokeWidth = 1.5f * sx,
            )

            drawLine(
                CapriPink.copy(alpha = 0.75f),
                p(137f, 172f),
                p(148f, 193f),
                strokeWidth = 2f * sx,
            )

            drawLine(
                CapriGreen.copy(alpha = 0.7f),
                p(183f, 172f),
                p(172f, 193f),
                strokeWidth = 2f * sx,
            )

            // Brazos estilizados
            drawPath(
                path(
                    123f, 151f, 104f, 160f,
                    83f, 202f, 94f, 209f,
                    120f, 179f, 137f, 160f
                ),
                Color(0xFF17131F),
            )

            drawPath(
                path(
                    197f, 151f, 216f, 160f,
                    237f, 202f, 226f, 209f,
                    200f, 179f, 183f, 160f
                ),
                Color(0xFF17131F),
            )

            drawLine(
                CapriPurple,
                p(105f, 169f),
                p(91f, 199f),
                strokeWidth = 2f * sx,
            )

            drawLine(
                CapriPurple,
                p(215f, 169f),
                p(229f, 199f),
                strokeWidth = 2f * sx,
            )

            // Piernas
            drawPath(
                path(137f, 216f, 157f, 216f, 153f, 247f, 132f, 247f),
                Color(0xFF17131F),
            )

            drawPath(
                path(163f, 216f, 183f, 216f, 188f, 247f, 167f, 247f),
                Color(0xFF17131F),
            )

            // Rostro / máscara
            drawPath(
                path(
                    96f, 67f, 224f, 67f,
                    230f, 104f, 214f, 133f,
                    190f, 151f, 130f, 151f,
                    106f, 133f, 90f, 104f
                ),
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF68FFB0),
                        CapriGreen,
                        Color(0xFF00B96B),
                    ),
                    start = p(105f, 70f),
                    end = p(210f, 150f),
                ),
            )

            // Contorno de la máscara
            drawPath(
                path(
                    96f, 67f, 224f, 67f,
                    230f, 104f, 214f, 133f,
                    190f, 151f, 130f, 151f,
                    106f, 133f, 90f, 104f
                ),
                color = Color(0xFFB4FFD8).copy(alpha = 0.8f),
                style = Stroke(width = 1.4f * sx),
            )

            // Sombra superior de los ojos
            drawPath(
                path(
                    105f, 88f, 145f, 83f,
                    150f, 111f, 112f, 117f
                ),
                Color(0xFF007D55).copy(alpha = 0.55f),
            )

            drawPath(
                path(
                    175f, 83f, 215f, 88f,
                    208f, 117f, 170f, 111f
                ),
                Color(0xFF007D55).copy(alpha = 0.55f),
            )

            // Ojos
            val eyeScale = when (mood) {
                CapriMood.SURPRISED -> 1.18f
                CapriMood.HAPPY -> 0.9f
                else -> 1f
            }

            val eyeShift = when (mood) {
                CapriMood.CURIOUS -> 4f
                CapriMood.THINKING -> -4f
                else -> 0f
            }

            val eyeY = if (mood == CapriMood.THINKING) 101f else 99f

            listOf(Offset(126f, eyeY), Offset(194f, eyeY)).forEach { eye ->
                val center = p(eye.x, eye.y)

                drawCircle(
                    Color(0xFF003D42),
                    19f * sx * eyeScale,
                    center,
                )

                drawCircle(
                    CapriBlue.copy(alpha = 0.25f),
                    16f * sx * eyeScale,
                    center,
                )

                drawCircle(
                    CapriBlue,
                    12f * sx * eyeScale,
                    Offset(center.x + eyeShift * sx, center.y),
                )

                drawCircle(
                    Color(0xFF8BD9FF),
                    5f * sx,
                    Offset(
                        center.x + (eyeShift - 3f) * sx,
                        center.y - 4f * sy,
                    ),
                )
            }

            // Expresiones
            when (mood) {
                CapriMood.HAPPY -> {
                    drawLine(
                        Color.White,
                        p(141f, 132f),
                        p(160f, 139f),
                        2.6f * sx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        Color.White,
                        p(160f, 139f),
                        p(179f, 132f),
                        2.6f * sx,
                        cap = StrokeCap.Round,
                    )
                }

                CapriMood.SURPRISED -> {
                    drawCircle(
                        Color.White,
                        5f * sx,
                        p(160f, 134f),
                    )
                }

                CapriMood.THINKING -> {
                    drawLine(
                        Color.White,
                        p(145f, 135f),
                        p(174f, 135f),
                        2f * sx,
                        cap = StrokeCap.Round,
                    )
                }

                else -> {
                    drawLine(
                        Color.White,
                        p(145f, 135f),
                        p(175f, 135f),
                        2f * sx,
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Pequeños circuitos faciales
            drawLine(
                Color(0xFFB4FFD8),
                p(101f, 113f),
                p(111f, 119f),
                1.3f * sx,
            )

            drawLine(
                Color(0xFFB4FFD8),
                p(219f, 113f),
                p(209f, 119f),
                1.3f * sx,
            )

            // Fragmentos flotantes animados
            val drift = fragmentMotion * 8f

            val fragments = listOf(
                Triple(37f, 145f + drift, CapriPink),
                Triple(276f, 154f - drift, CapriGreen),
                Triple(55f, 197f - drift, CapriPurple),
                Triple(260f, 205f + drift, CapriPink),
                Triple(75f, 30f + drift, CapriGreen),
                Triple(245f, 37f - drift, CapriPink),
                Triple(29f, 91f - drift, CapriGreen),
                Triple(291f, 104f + drift, CapriPurple),
            )

            fragments.forEachIndexed { index, fragment ->
                val center = p(fragment.first, fragment.second)
                val radius = if (index % 3 == 0) 4f else 2.5f

                drawCircle(
                    fragment.third.copy(alpha = 0.2f),
                    radius * 2.5f * sx,
                    center,
                )

                drawCircle(
                    fragment.third,
                    radius * sx,
                    center,
                )
            }

            // Fragmentos triangulares
            drawPath(
                path(
                    45f, 169f + drift, 57f, 155f + drift,
                    54f, 180f + drift
                ),
                CapriPink.copy(alpha = 0.85f),
            )

            drawPath(
                path(
                    270f, 174f - drift, 284f, 160f - drift,
                    279f, 188f - drift
                ),
                CapriGreen.copy(alpha = 0.85f),
            )

            // Líneas de energía
            drawLine(
                CapriPurple.copy(alpha = 0.75f),
                p(42f, 128f),
                p(25f, 145f),
                1.5f * sx,
            )

            drawLine(
                CapriPurple.copy(alpha = 0.75f),
                p(278f, 128f),
                p(295f, 145f),
                1.5f * sx,
            )

            // Brillo inferior del holograma
            drawLine(
                CapriGreen.copy(alpha = 0.5f),
                p(122f, 244f),
                p(198f, 244f),
                1.2f * sx,
            )
        }

        Text(
            text = moodName,
            color = CapriGreen,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(bottom = 5.dp),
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
            text = if (mine) "Tú" else "CAPRI",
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

        Spacer(modifier = Modifier.width(8.dp))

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
                text = "Enviar",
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
