
package com.capri.assistant

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
    val moodName = when (mood) {
        CapriMood.NORMAL -> "NEUTRAL"
        CapriMood.HAPPY -> "FELIZ"
        CapriMood.THINKING -> "PENSATIVA"
        CapriMood.CURIOUS -> "CURIOSA"
        CapriMood.SURPRISED -> "SORPRENDIDA"
    }

    Column(
        modifier = modifier.padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val sx = size.width / 300f
            val sy = size.height / 240f

            fun p(x: Float, y: Float) =
                Offset(x * sx, y * sy)

            fun shape(vararg v: Float): Path {
                return Path().apply {
                    moveTo(v[0] * sx, v[1] * sy)
                    var i = 2
                    while (i < v.size) {
                        lineTo(v[i] * sx, v[i + 1] * sy)
                        i += 2
                    }
                    close()
                }
            }

            // Fragmentos holográficos exteriores
            drawPath(
                shape(
                    105f, 90f, 22f, 35f, 55f, 105f,
                    12f, 83f, 50f, 155f, 92f, 132f
                ),
                CapriPink
            )

            drawPath(
                shape(
                    190f, 80f, 280f, 30f, 245f, 105f,
                    292f, 75f, 255f, 155f, 207f, 135f
                ),
                CapriPink
            )

            // Cabello rosa fragmentado
            drawPath(
                shape(
                    65f, 90f, 50f, 10f, 105f, 48f,
                    125f, 0f, 155f, 45f, 190f, 8f,
                    205f, 52f, 260f, 5f, 238f, 90f,
                    220f, 125f, 75f, 125f
                ),
                CapriPink
            )

            // Puntas verdes del cabello
            drawPath(
                shape(55f, 78f, 42f, 51f, 68f, 85f),
                CapriGreen
            )

            drawPath(
                shape(235f, 79f, 263f, 52f, 248f, 91f),
                CapriGreen
            )

            // Cuerpo oscuro y estilizado
            drawPath(
                shape(
                    116f, 130f, 184f, 130f,
                    205f, 165f, 193f, 205f,
                    180f, 220f, 120f, 220f,
                    107f, 205f, 95f, 165f
                ),
                Color(0xFF111019)
            )

            // Brazos
            drawPath(
                shape(
                    112f, 143f, 92f, 155f,
                    78f, 199f, 91f, 205f,
                    119f, 163f
                ),
                Color(0xFF171321)
            )

            drawPath(
                shape(
                    188f, 143f, 208f, 155f,
                    222f, 199f, 209f, 205f,
                    181f, 163f
                ),
                Color(0xFF171321)
            )

            // Piernas
            drawPath(
                shape(
                    120f, 207f, 148f, 207f,
                    143f, 239f, 125f, 239f
                ),
                Color(0xFF171321)
            )

            drawPath(
                shape(
                    152f, 207f, 180f, 207f,
                    175f, 239f, 157f, 239f
                ),
                Color(0xFF171321)
            )

            // Líneas violetas del cuerpo
            drawLine(
                Color(0xFF9A55FF),
                p(112f, 165f),
                p(103f, 198f),
                strokeWidth = 2f * sx
            )

            drawLine(
                Color(0xFF9A55FF),
                p(188f, 165f),
                p(197f, 198f),
                strokeWidth = 2f * sx
            )

            // Rostro geométrico
            drawPath(
                shape(
                    83f, 64f, 217f, 64f,
                    228f, 110f, 195f, 143f,
                    105f, 143f, 72f, 110f
                ),
                CapriGreen
            )

            // Ojos circulares azules
            val eyeSize = when (mood) {
                CapriMood.SURPRISED -> 1.22f
                CapriMood.HAPPY -> 0.88f
                else -> 1f
            }

            val pupilShift = when (mood) {
                CapriMood.CURIOUS -> 5f
                CapriMood.THINKING -> -5f
                else -> 0f
            }

            val eyes = listOf(
                p(119f, 99f),
                p(181f, 99f)
            )

            eyes.forEach { eye ->
                drawCircle(
                    CapriBlack,
                    22f * sx * eyeSize,
                    eye
                )

                drawCircle(
                    CapriGreen,
                    19f * sx * eyeSize,
                    eye,
                    style = Stroke(2.5f * sx)
                )

                drawCircle(
                    CapriBlue,
                    14f * sx * eyeSize,
                    Offset(eye.x + pupilShift * sx, eye.y)
                )

                drawCircle(
                    Color.White,
                    5f * sx,
                    Offset(eye.x + pupilShift * sx, eye.y)
                )
            }

            // Boca y expresiones
            when (mood) {
                CapriMood.HAPPY -> {
                    drawLine(
                        Color.White,
                        p(133f, 128f),
                        p(150f, 137f),
                        2.5f * sx
                    )

                    drawLine(
                        Color.White,
                        p(150f, 137f),
                        p(167f, 128f),
                        2.5f * sx
                    )
                }

                CapriMood.SURPRISED -> {
                    drawCircle(
                        Color.White,
                        5f * sx,
                        p(150f, 131f)
                    )
                }

                else -> {
                    drawLine(
                        Color.White,
                        p(134f, 131f),
                        p(166f, 131f),
                        2f * sx,
                        cap = StrokeCap.Round
                    )
                }
            }

            // Fragmentos digitales flotantes
            val fragments = listOf(
                p(30f, 175f),
                p(265f, 180f),
                p(48f, 205f),
                p(250f, 45f),
                p(70f, 20f),
                p(230f, 220f)
            )

            fragments.forEachIndexed { index, position ->
                drawCircle(
                    if (index % 2 == 0) CapriPink else CapriGreen,
                    2.5f * sx,
                    position
                )
            }

            // Destellos violetas
            drawLine(
                Color(0xFF9A55FF),
                p(40f, 145f),
                p(20f, 165f),
                2f * sx
            )

            drawLine(
                Color(0xFF9A55FF),
                p(260f, 145f),
                p(280f, 165f),
                2f * sx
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
