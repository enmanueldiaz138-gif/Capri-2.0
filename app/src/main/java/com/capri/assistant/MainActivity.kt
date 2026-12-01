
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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

private val CapriBlack = Color(0xFF07080D)
private val CapriPink = Color(0xFFFF4D8D)
private val CapriGreen = Color(0xFF3DFFB0)
private val CapriText = Color(0xFFE8E6F0)
private val CapriMuted = Color(0xFF9A96A8)
private val CapriField = Color(0xFF101018)
private val CapriLine = Color(0xFF3A3A48)

private const val WelcomeText =
    "Hola. Soy CAPRI, en prueba local. Escribe y te respondo con frases guardadas en la app. Nada sale a internet."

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
            listOf(ChatLine(fromUser = false, text = WelcomeText))
        } else {
            saved.chunked(2).map { parts ->
                ChatLine(fromUser = parts[0] == "1", text = parts[1])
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
    var lines by rememberSaveable(stateSaver = chatLinesSaver) {
        mutableStateOf(listOf(ChatLine(fromUser = false, text = WelcomeText)))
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
        lines = if (text.length > MaxMessageLength) {
            lines + ChatLine(fromUser = true, text = text.take(80) + "…") +
                ChatLine(
                    fromUser = false,
                    text = "Muy largo para esta prueba. Escríbeme una frase corta.",
                )
        } else {
            lines + ChatLine(fromUser = true, text = text) +
                ChatLine(fromUser = false, text = localReply(text, lines.size))
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        CapriBackdrop()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
        ) {
            ChatHeader()
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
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
                text = "LOCAL",
                color = CapriGreen,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CapriPink.copy(alpha = 0.35f)),
        )
    }
}

@Composable
private fun ChatBubble(line: ChatLine) {
    val mine = line.fromUser
    val shape = if (mine) {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 4.dp, bottomStart = 16.dp)
    } else {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 4.dp)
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
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp),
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
private fun CapriBackdrop() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(CapriBlack)
        val step = 48.dp.toPx()
        var x = 0f
        while (x <= size.width) {
            drawLine(
                color = CapriPink.copy(alpha = 0.05f),
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 1.dp.toPx(),
            )
            x += step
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

private fun localReply(raw: String, turn: Int): String {
    val text = raw.trim().foldAccents()
    return when {
        text.contains("hola") || text.contains("buenas") || text == "hey" ->
            "Hola. Estoy en el teléfono, en modo de prueba."
        text.contains("quien eres") || text.contains("tu nombre") || text.contains("como te llamas") ->
            "Soy CAPRI. Por ahora solo uso frases guardadas en la app."
        text.contains("ayuda") || text.contains("que puedes") ->
            "Puedes escribir y yo respondo con textos locales. No uso internet ni miro la pantalla."
        text.contains("etapa") || text.contains("version") ->
            "Etapa 2: chat local. La conexión con un modelo viene después."
        text.contains("gracias") ->
            "De nada."
        text.contains("adios") || text.contains("hasta luego") || text.contains("nos vemos") ->
            "Aquí sigo, dentro de la app."
        text.contains("stop") || text.contains("parar") || text.contains("detente") ->
            "En esta etapa no hay acciones que detener. El botón STOP llegará más adelante."
        else -> fallbacks[turn % fallbacks.size]
    }
}

private val fallbacks = listOf(
    "Te leí. Esta frase ya estaba en la app: no la inventó un modelo.",
    "Sigo en local. Tu mensaje no salió del teléfono.",
    "Anotado. Cuando haya red, podré pensar la respuesta. Hoy no.",
    "Prueba con hola, ayuda o etapa. Esas las reconozco.",
)

private fun String.foldAccents(): String = lowercase()
    .replace('á', 'a')
    .replace('é', 'e')
    .replace('í', 'i')
    .replace('ó', 'o')
    .replace('ú', 'u')
    .replace('ü', 'u')
