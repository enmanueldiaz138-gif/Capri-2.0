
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
                .height(190.dp),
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
            val sy = size.height / 180f

            fun point(x: Float, y: Float) =
                Offset(x * sx, y * sy)

            fun polygon(vararg coordinates: Float): Path {
                return Path().apply {
                    moveTo(coordinates[0] * sx, coordinates[1] * sy)
                    var i = 2
                    while (i < coordinates.size) {
                        lineTo(coordinates[i] * sx, coordinates[i + 1] * sy)
                        i += 2
                    }
                    close()
                }
            }

            // Fragmentos holográficos rosas del cabello
            drawPath(
                polygon(
                    55f, 75f, 35f, 5f, 75f, 30f,
                    100f, 0f, 120f, 42f, 150f, 8f,
                    170f, 48f, 215f, 0f, 207f, 62f,
                    260f, 18f, 240f, 90f, 75f, 105f
                ),
                CapriPink
            )

            // Fragmentos laterales
            drawPath(
                polygon(48f, 75f, 15f, 45f, 28f, 105f, 55f, 118f),
                CapriPink
            )
            drawPath(
                polygon(230f, 65f, 282f, 38f, 257f, 110f, 225f, 120f),
                CapriPink
            )

            // Rostro geométrico verde
            drawPath(
                polygon(
                    83f, 55f, 215f, 55f, 229f, 103f,
                    196f, 137f, 107f, 137f, 70f, 105f
                ),
                CapriGreen
            )

            // Cuello y cuerpo negro
            drawPath(
                polygon(125f, 127f, 177f, 127f, 188f, 157f, 112f, 157f),
                CapriBlack
            )
            drawPath(
                polygon(
                    112f, 151f, 188f, 151f, 218f, 180f,
                    82f, 180f
                ),
                Color(0xFF100D19)
            )

            // Ojos: expresión según el estado emocional
            val eyeScale = when (mood) {
                CapriMood.SURPRISED -> 1.22f
                CapriMood.HAPPY -> 0.88f
                else -> 1f
            }

            val pupilShift = when (mood) {
                CapriMood.CURIOUS -> 5f
                CapriMood.THINKING -> -5f
                else -> 0f
            }

            val left = point(119f, 91f)
            val right = point(187f, 91f)
            val eyeRadius = 19f * sx * eyeScale

            for ((center, shift) in listOf(
                left to pupilShift,
                right to pupilShift
            )) {
                drawCircle(
                    color = CapriBlack,
                    radius = eyeRadius * 1.28f,
                    center = center,
                )
                drawCircle(
                    color = CapriGreen,
                    radius = eyeRadius * 1.08f,
                    center = center,
                    style = Stroke(width = 2.5f * sx),
                )
                drawCircle(
                    color = CapriBlue,
                    radius = eyeRadius * 0.70f,
                    center = Offset(center.x + shift * sx, center.y),
                )
                drawCircle(
                    color = Color.White,
                    radius = eyeRadius * 0.29f,
                    center = Offset(center.x + shift * sx, center.y),
                )
            }

            // Boca geométrica
            if (mood == CapriMood.HAPPY) {
                drawPath(
                    polygon(130f, 145f, 150f, 153f, 171f, 145f, 150f, 160f),
                    Color.White
                )
            } else if (mood == CapriMood.SURPRISED) {
                drawCircle(
                    color = Color.White,
                    radius = 5f * sx,
                    center = point(151f, 151f),
                )
            } else {
                drawLine(
                    color = Color.White.copy(alpha = 0.9f),
                    start = point(132f, 151f),
                    end = point(169f, 151f),
                    strokeWidth = 1.8f * sx,
                    cap = StrokeCap.Round,
                )
            }

            // Líneas de energía violeta
            drawLine(
                color = Color(0xFF9A55FF),
                start = point(53f, 112f),
                end = point(35f, 140f),
                strokeWidth = 2f * sx,
            )
            drawLine(
                color = Color(0xFF9A55FF),
                start = point(244f, 112f),
                end = point(265f, 140f),
                strokeWidth = 2f * sx,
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
