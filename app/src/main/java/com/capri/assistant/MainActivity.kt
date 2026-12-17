
package com.capri.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import com.capri.assistant.core.CapriIdentity
import com.capri.assistant.expression.CapriExpressionState
import java.util.UUID

/**
 * MAIN ACTIVITY — punto de entrada de CAPRI 2.0.
 *
 * Interfaz de usuario cyberpunk en Jetpack Compose.
 *
 * Reglas arquitectónicas conservadas:
 * - El núcleo (CapriCore) coordina los módulos y genera cada
 *   turno con generateReply: una sola respuesta por mensaje.
 * - La expresión visual la decide el núcleo (reconciliada con
 *   el ánimo de la personalidad), no la UI.
 * - Los títulos usan la identidad oficial (CapriIdentity).
 * - El historial vive en CapriChatViewModel: sobrevive a la
 *   rotación, sin persistencia permanente.
 * - El análisis de un mensaje nunca equivale a consentimiento:
 *   esta UI no confirma aprendizajes automáticamente.
 * - Ninguna respuesta del modelo autoriza por sí sola acciones
 *   locales: las acciones pasan por authorizeAction/CapriValues.
 */

// PALETA CYBERPUNK

private val CapriBackground = Color(0xFF07080D)
private val CapriSurface = Color(0xFF10141F)
private val CapriCyan = Color(0xFF00E5FF)
private val CapriMagenta = Color(0xFFFF2E88)
private val CapriText = Color(0xFFE6F1FF)
private val CapriDim = Color(0xFF7A8BA6)

private val CapriColorScheme = darkColorScheme(
    primary = CapriCyan,
    onPrimary = Color(0xFF021018),
    secondary = CapriMagenta,
    onSecondary = Color(0xFF1A0410),
    background = CapriBackground,
    onBackground = CapriText,
    surface = CapriSurface,
    onSurface = CapriText
)

@Composable
fun CapriTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CapriColorScheme,
        content = content
    )
}

private fun moodColor(mood: CapriMood?): Color = when (mood) {
    CapriMood.HAPPY -> CapriCyan
    CapriMood.ANGRY -> CapriMagenta
    CapriMood.THINKING -> Color(0xFF7C4DFF)
    CapriMood.CURIOUS -> Color(0xFF00E676)
    CapriMood.SURPRISED -> Color(0xFFFFC400)
    CapriMood.NORMAL -> CapriDim
    null -> CapriDim
}

// ACTIVIDAD

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // El historial de la sesión vive en el ViewModel:
        // sobrevive a la recreación de la Activity.
        val viewModel =
            ViewModelProvider(this)[CapriChatViewModel::class.java]

        setContent {
            CapriTheme {
                CapriScreen(viewModel)
            }
        }
    }
}

// PANTALLA PRINCIPAL

@Composable
private fun CapriScreen(viewModel: CapriChatViewModel) {

    val messages = viewModel.messages
    val expression = viewModel.expression.value
    val status = viewModel.status.value
    val input = remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CapriBackground)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        CapriHeader(
            viewModel = viewModel,
            expression = expression,
            status = status
        )

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { message ->
                ChatBubble(message)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input.value,
                onValueChange = { input.value = it },
                modifier = Modifier.weight(1f),
                label = { Text("Habla con Capri") },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedTextColor = CapriText,
                    unfocusedTextColor = CapriText,
                    focusedContainerColor = CapriSurface,
                    unfocusedContainerColor = CapriSurface,
                    focusedLabelColor = CapriCyan,
                    unfocusedLabelColor = CapriDim,
                    cursorColor = CapriCyan
                )
            )

            Spacer(Modifier.width(8.dp))

            Button(
                onClick = {
                    viewModel.sendMessage(input.value)
                    input.value = ""
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CapriCyan,
                    contentColor = Color(0xFF021018)
                )
            ) {
                Text("ENVIAR", fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { viewModel.stopActions() },
                modifier = Modifier.weight(1f)
            ) {
                Text("DETENER ACCIONES", color = CapriMagenta, fontSize = 12.sp)
            }

            OutlinedButton(
                onClick = { viewModel.clearSession() },
                modifier = Modifier.weight(1f)
            ) {
                Text("LIMPIAR SESIÓN", color = CapriCyan, fontSize = 12.sp)
            }
        }
    }
}

// CABECERA CON EXPRESIÓN DE CAPRI

@Composable
private fun CapriHeader(
    viewModel: CapriChatViewModel,
    expression: CapriExpressionState,
    status: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // La expresión visual la decide el núcleo (CapriCore).
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.5.dp, CapriCyan, RoundedCornerShape(14.dp))
                .background(CapriSurface)
        ) {
            Image(
                painter = painterResource(
                    id = viewModel.core.getExpressionImage(expression)
                ),
                contentDescription = "Expresión de Capri: ${expression.name}",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp)
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                // Identidad oficial, no literales.
                text = "${CapriIdentity.NAME} ${CapriIdentity.VERSION}",
                color = CapriCyan,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = "Asistente personal · núcleo 2.1",
                color = CapriDim,
                fontSize = 12.sp
            )
            Text(
                text = status,
                color = CapriMagenta,
                fontSize = 12.sp
            )
        }

        Text(
            text = expression.name,
            color = CapriDim,
            fontSize = 11.sp,
            textAlign = TextAlign.End
        )
    }
}

// BURBUJAS DE CHAT

@Composable
private fun ChatBubble(message: ChatMessage) {

    val isUser = message.author == ChatAuthor.USER
    val accent = if (isUser) CapriMagenta else moodColor(message.mood)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) {
            Arrangement.End
        } else {
            Arrangement.Start
        }
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(CapriSurface)
                .border(1.dp, accent, RoundedCornerShape(12.dp))
                .padding(10.dp)
        ) {
            Text(
                // Identidad oficial, no literales.
                text = if (isUser) "TÚ" else CapriIdentity.NAME,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = message.text,
                color = CapriText,
                fontSize = 14.sp
            )
        }
    }
}
