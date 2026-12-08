
package com.capri.assistant

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import com.capri.assistant.core.CapriCore
import com.capri.assistant.expression.CapriExpressionState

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
private const val MaxHistoryMessages = 12

private const val CapriWorkerUrl =
    "https://capri-ai-bridge.enmanueldiaz138.workers.dev"

private data class ChatLine(
    val fromUser: Boolean,
    val text: String
)

private data class ConversationMessage(
    val role: String,
    val content: String
)

private data class CapriApiResult(
    val reply: String,
    val successful: Boolean
)

/**
 * La expresión visual la decide CAPRI CORE.
 * CapriMood se conserva como tipo de presentación de la UI.
 */
private fun CapriExpressionState.toCapriMood(): CapriMood =
    when (this) {
        CapriExpressionState.NORMAL -> CapriMood.NORMAL
        CapriExpressionState.HAPPY -> CapriMood.HAPPY
        CapriExpressionState.THINKING -> CapriMood.THINKING
        CapriExpressionState.CURIOUS -> CapriMood.CURIOUS
        CapriExpressionState.SURPRISED -> CapriMood.SURPRISED
        CapriExpressionState.ANGRY -> CapriMood.ANGRY
    }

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

private val conversationSaver =
    listSaver<List<ConversationMessage>, String>(
        save = { messages ->
            messages.flatMap {
                listOf(it.role, it.content)
            }
        },
        restore = { saved ->
            if (saved.size % 2 != 0) {
                emptyList()
            } else {
                saved.chunked(2).map {
                    ConversationMessage(
                        role = it[0],
                        content = it[1]
                    )
                }
            }
        }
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

    var accessToken by remember {
        mutableStateOf("")
    }

    var showSettings by rememberSaveable {
        mutableStateOf(true)
    }

    var currentMood by rememberSaveable {
        mutableStateOf(CapriMood.NORMAL)
    }

    var isSpeaking by remember {
        mutableStateOf(false)
    }
    
val capriCore = remember {
    CapriCore()
}
    var lines by rememberSaveable(stateSaver = chatLinesSaver) {
        mutableStateOf(listOf(ChatLine(false, WelcomeText)))
    }

    var conversationHistory by rememberSaveable(
        stateSaver = conversationSaver
    ) {
        mutableStateOf(emptyList<ConversationMessage>())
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

        if (message.length > MaxMessageLength) {
            lines = lines +
                ChatLine(true, message.take(80) + "…") +
                ChatLine(
                    false,
                    "Ese mensaje es demasiado largo. Intenta resumirlo."
                )
            draft = ""
            return
        }

        if (accessToken.isBlank()) {
            showSettings = true
            lines = lines +
                ChatLine(true, message) +
                ChatLine(
                    false,
                    "Primero configura el token de conexión en los ajustes."
                )
            draft = ""
            return
        }

        draft = ""

        // CORE procesa el mensaje completo y decide la expresión.
        // La respuesta de texto sigue generándose en el Worker.
        val coreResult = capriCore.processIncomingMessage(message)
        val coreMood = coreResult?.expression?.toCapriMood()
            ?: CapriMood.THINKING
        val coreContext = coreResult?.let {
            capriCore.buildAssistantContext(it)
        }.orEmpty()

        // Guardamos una copia del contexto anterior
        // antes de agregar el mensaje actual.
        val previousHistory = conversationHistory.takeLast(
            MaxHistoryMessages
        )

        currentMood = CapriMood.THINKING
        isSpeaking = true

        lines = lines +
            ChatLine(true, message) +
            ChatLine(false, "Conectando con mi núcleo de inteligencia...")

        scope.launch {
            val apiResult = try {
                askCapri(
                    token = accessToken,
                    message = message,
                    history = previousHistory,
                    coreContext = coreContext
                )
            } catch (e: Exception) {
                CapriApiResult(
                    reply = "No pude conectar con mi núcleo de inteligencia. " +
                        "Comprueba tu conexión e inténtalo nuevamente.",
                    successful = false
                )
            }

            lines = lines.dropLast(1) +
                ChatLine(false, apiResult.reply)

            // Solo guardamos conversaciones que recibieron
            // una respuesta correcta del servidor.
            if (apiResult.successful) {
                conversationHistory = (
                    previousHistory +
                        ConversationMessage("user", message) +
                        ConversationMessage("assistant", apiResult.reply)
                    ).takeLast(MaxHistoryMessages)
            }

            currentMood = coreMood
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
        ChatHeader(
            onSettings = {
                showSettings = !showSettings
            }
        )

        if (showSettings) {
            ConnectionSettings(
                token = accessToken,
                onTokenChange = { accessToken = it },
                onClose = {
                    showSettings = false
                }
            )
        }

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
                vertical = 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(
                lines,
                key = { index, _ -> index }
            ) { _, line ->
                ChatBubble(line)
            }
        }

        ComposerBar(
            draft = draft,
            onDraftChange = { draft = it },
            onSend = ::send,
            enabled = !isSpeaking
        )
    }
}

private suspend fun askCapri(
    token: String,
    message: String,
    history: List<ConversationMessage>,
    coreContext: String
): CapriApiResult = withContext(Dispatchers.IO) {

    val connection = URL(CapriWorkerUrl)
        .openConnection() as HttpURLConnection

    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        connection.doOutput = true

        connection.setRequestProperty(
            "Content-Type",
            "application/json"
        )

        connection.setRequestProperty(
            "Authorization",
            "Bearer $token"
        )

        val historyArray = JSONArray()

        // El mensaje de sistema conecta la identidad y los módulos de CORE
        // con el modelo remoto sin guardar este contexto en el historial.
        if (coreContext.isNotBlank()) {
            historyArray.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", coreContext)
            )
        }

        history.takeLast(MaxHistoryMessages).forEach { item ->
            historyArray.put(
                JSONObject()
                    .put("role", item.role)
                    .put("content", item.content)
            )
        }

        val requestBody = JSONObject()
            .put("message", message)
            .put("history", historyArray)
            .toString()

        connection.outputStream.use { output ->
            output.write(requestBody.toByteArray(Charsets.UTF_8))
        }

        val status = connection.responseCode

        val responseText = (
            if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
        )?.bufferedReader()?.use {
            it.readText()
        }.orEmpty()

        if (status == 401) {
            return@withContext CapriApiResult(
                "El token de acceso no es válido. Revisa la configuración.",
                false
            )
        }

        if (status !in 200..299) {
            return@withContext CapriApiResult(
                "El servidor respondió con un error ($status).",
                false
            )
        }

        val json = JSONObject(responseText)

        val reply = json.optString(
            "reply",
            "No recibí una respuesta válida de Groq."
        ).ifBlank {
            "No recibí una respuesta válida de Groq."
        }

        CapriApiResult(reply, true)

    } finally {
        connection.disconnect()
    }
}

@Composable
private fun ConnectionSettings(
    token: String,
    onTokenChange: (String) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .background(
                Color(0xFF10101A),
                RoundedCornerShape(14.dp)
            )
            .border(
                1.dp,
                CapriGreen.copy(alpha = 0.55f),
                RoundedCornerShape(14.dp)
            )
            .padding(12.dp)
    ) {
        Text(
            "CONFIGURACIÓN DEL NÚCLEO",
            color = CapriGreen,
            fontSize = 11.sp,
            letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = token,
            onValueChange = onTokenChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = {
                Text("Token de acceso")
            },
            placeholder = {
                Text("Introduce tu CAPRI_ACCESS_TOKEN")
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = CapriText,
                unfocusedTextColor = CapriText,
                focusedBorderColor = CapriGreen,
                unfocusedBorderColor = CapriLine,
                cursorColor = CapriGreen,
            )
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (token.isNotBlank()) "TOKEN INTRODUCIDO" else "SIN CONFIGURAR",
                color = if (token.isNotBlank()) CapriGreen else CapriMuted,
                fontSize = 10.sp,
                modifier = Modifier.weight(1f)
            )

            TextButton(onClick = onClose) {
                Text(
                    "CERRAR",
                    color = CapriPink
                )
            }
        }

        Text(
            "El token se conserva solo mientras la aplicación permanece abierta.",
            color = CapriMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun ChatHeader(
    onSettings: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 12.dp,
                    vertical = 8.dp
                ),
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

            TextButton(onClick = onSettings) {
                Text(
                    "AJUSTES",
                    color = CapriGreen,
                    fontSize = 10.sp
                )
            }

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

    val floating by transition.animateFloat(
        initialValue = -8f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                2600,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "floating"
    )

    val glow by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow"
    )

    val imageRes = when (mood) {
        CapriMood.NORMAL -> R.drawable.capri_normal
        CapriMood.HAPPY -> R.drawable.capri_feliz
        CapriMood.THINKING -> R.drawable.capri_seria
        CapriMood.CURIOUS -> R.drawable.capri_curiosa
        CapriMood.SURPRISED -> R.drawable.capri_sorprendida
        CapriMood.ANGRY -> R.drawable.capri_enojada
    }

    val moodName = when (mood) {
        CapriMood.NORMAL -> "NEUTRAL"
        CapriMood.HAPPY -> "FELIZ"
        CapriMood.THINKING -> "PENSATIVA"
        CapriMood.CURIOUS -> "CURIOSA"
        CapriMood.SURPRISED -> "SORPRENDIDA"
        CapriMood.ANGRY -> "ENOJADA"
    }

    Column(
        modifier = modifier.padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .offset(y = floating.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            CapriPink.copy(alpha = 0.22f * glow),
                            CapriPurple.copy(alpha = 0.10f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = size.minDimension * 0.52f
                    ),
                    radius = size.minDimension * 0.52f
                )
            }

            Crossfade(
                targetState = imageRes,
                animationSpec = tween(400),
                label = "capriExpression"
            ) { res ->
                Image(
                    painter = painterResource(res),
                    contentDescription = "CAPRI holograma",
                    modifier = Modifier
                        .fillMaxHeight(0.96f)
                        .aspectRatio(0.55f),
                    contentScale = ContentScale.Fit
                )
            }
        }

        Text(
            text = moodName,
            color = CapriGreen,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(bottom = 6.dp)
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

    val fill = if (mine) {
        Color(0xFF1A121C)
    } else {
        Color(0xFF0E1916)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) {
            Alignment.End
        } else {
            Alignment.Start
        },
    ) {
        Text(
            if (mine) "Tú" else "CAPRI",
            color = accent,
            fontSize = 11.sp,
            modifier = Modifier.padding(
                start = 4.dp,
                end = 4.dp,
                bottom = 2.dp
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
                .border(
                    1.dp,
                    accent.copy(alpha = 0.75f),
                    shape
                )
                .padding(
                    horizontal = 12.dp,
                    vertical = 8.dp
                ),
        )
    }
}

@Composable
private fun ComposerBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = 12.dp,
                vertical = 8.dp
            ),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            enabled = enabled,
            placeholder = {
                Text("Escribe aquí")
            },
            textStyle = androidx.compose.ui.text.TextStyle(
                color = CapriText,
                fontSize = 15.sp,
            ),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Send
            ),
            keyboardActions = KeyboardActions(
                onSend = { onSend() }
            ),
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
            enabled = draft.isNotBlank() && enabled,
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
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CapriMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val center = Offset(
            size.width / 2f,
            size.height / 2f
        )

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
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round
            ),
        )
    }
}
