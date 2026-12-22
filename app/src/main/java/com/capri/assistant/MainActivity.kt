
package com.capri.assistant

import android.content.ContentResolver
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.capri.assistant.core.CapriIdentity
import com.capri.assistant.ai.CapriEngine
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.EXTERNAL_CONSENT_NOTICE
import com.capri.assistant.ui.CapriHaloSpec
import com.capri.assistant.ui.CapriPresentation
import com.capri.assistant.ui.CapriVisualState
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

/**
 * Las animaciones del sistema se consideran activas solo si ninguna de las
 * escalas de animación del sistema (ventana, transición, animador) está en
 * cero (9.9B-2: con animaciones desactivadas no se muestra transición).
 */
private fun systemAnimationsEnabled(resolver: ContentResolver): Boolean {
    fun scale(name: String): Float = Settings.Global.getFloat(resolver, name, 1f)
    return scale(Settings.Global.WINDOW_ANIMATION_SCALE) > 0f &&
        scale(Settings.Global.TRANSITION_ANIMATION_SCALE) > 0f &&
        scale(Settings.Global.ANIMATOR_DURATION_SCALE) > 0f
}

/** Transición de ENTRADA de los indicadores (ninguna si no hay animaciones). */
@Composable
private fun indicatorEnter(): EnterTransition =
    if (systemAnimationsEnabled(LocalContext.current.contentResolver)) {
        fadeIn(tween(CapriPresentation.indicatorMillis(true))) +
            slideInVertically(tween(CapriPresentation.indicatorMillis(true))) { it / 2 }
    } else {
        EnterTransition.None
    }

/** Transición de SALIDA de los indicadores (ninguna si no hay animaciones). */
@Composable
private fun indicatorExit(): ExitTransition =
    if (systemAnimationsEnabled(LocalContext.current.contentResolver)) {
        fadeOut(tween(CapriPresentation.indicatorMillis(true))) +
            slideOutVertically(tween(CapriPresentation.indicatorMillis(true))) { it / 2 }
    } else {
        ExitTransition.None
    }

/**
 * Halo visual del avatar (9.9B-4): aparece SOLO mientras la voz está
 * locutando (sincronizado exclusivamente con voice.isSpeaking), con
 * fundido suave y un pulso sutil de brillo. Al dejar de hablar
 * (incluido STOP) el pulso se detiene de inmediato y el halo se
 * desvanece; con las animaciones del sistema desactivadas se muestra
 * fijo y sin transiciones. Sin locución no existe animación alguna.
 */
@Composable
private fun AvatarHalo(spec: CapriHaloSpec, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = spec.visible,
        modifier = modifier,
        enter = fadeIn(tween(spec.fadeMillis)),
        exit = fadeOut(tween(spec.fadeMillis))
    ) {
        // El pulso SOLO vive mientras se habla: al cesar la voz, la
        // transición infinita sale de la composición de inmediato y
        // el anillo queda fijo durante el fundido de salida.
        val brillo = if (spec.visible && spec.pulseMillis > 0) {
            val transicion = rememberInfiniteTransition(label = "capri-halo")
            transicion.animateFloat(
                initialValue = 0.30f,
                targetValue = 0.70f,
                animationSpec = infiniteRepeatable(
                    animation = tween(spec.pulseMillis),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "capri-halo-brillo"
            ).value
        } else {
            0.5f
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = 2.dp,
                    color = CapriCyan.copy(alpha = brillo),
                    shape = RoundedCornerShape(14.dp)
                )
        )
    }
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
        // Inyección segura del contexto de aplicación: solo el
        // proveedor de Play Integrity lo usa, en memoria (Etapa 9.7).
        val viewModel = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return CapriChatViewModel(appContext = applicationContext) as T
                }
            }
        )[CapriChatViewModel::class.java]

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
    val engine = viewModel.activeEngine.value
    val waiting = viewModel.isWaiting.value
    val consent = viewModel.externalConsent.value
    val input = remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Estado visual resuelto (9.9B-3): prioridad habla > pensamiento
    // > emoción, derivado de los estados vigentes del ViewModel.
    val visual = CapriPresentation.resolve(
        isSpeaking = viewModel.voice.isSpeaking.value,
        isWaiting = waiting,
        emotion = expression
    )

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
            visual = visual,
            status = status
        )

        Spacer(Modifier.height(8.dp))

        EngineConsentPanel(
            engine = engine,
            waiting = visual.showWaitingIndicator,
            consent = consent,
            available = viewModel.externalAvailable,
            onGrant = { viewModel.grantExternalConsent() },
            onRevoke = { viewModel.revokeExternalConsent() }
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

            // Voz (9.9A): TTS local del dispositivo. DESACTIVADA por
            // defecto; solo lee las respuestas reales de Capri.
            OutlinedButton(
                onClick = {
                    viewModel.voice.setEnabled(!viewModel.voice.enabled.value)
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    if (viewModel.voice.enabled.value) "VOZ: SÍ" else "VOZ: NO",
                    color = CapriCyan,
                    fontSize = 12.sp
                )
            }
        }

        // Indicador de locución y avisos de voz (nunca datos privados).
        // Semántica accesible: liveRegion PAUSADA (solo anuncia cambios
        // de estos indicadores puntuales, evitando anuncios excesivos).
        AnimatedVisibility(
            visible = visual.showSpeakingIndicator,
            enter = indicatorEnter(),
            exit = indicatorExit()
        ) {
            Text(
                stringResource(R.string.speaking_indicator),
                color = CapriCyan,
                fontSize = 11.sp,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                }
            )
        }
        AnimatedVisibility(
            visible = viewModel.voice.warning.value != null,
            enter = indicatorEnter(),
            exit = indicatorExit()
        ) {
            viewModel.voice.warning.value?.let { aviso ->
                Text(
                    aviso,
                    color = CapriMagenta,
                    fontSize = 11.sp,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    }
                )
            }
        }
    }
}

// CABECERA CON EXPRESIÓN DE CAPRI

@Composable
private fun CapriHeader(
    viewModel: CapriChatViewModel,
    visual: CapriVisualState,
    status: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // La expresión visual la decide el núcleo (CapriCore); la
        // espera muestra THINKING sin tocar la emoción (9.9B-3).
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.5.dp, CapriCyan, RoundedCornerShape(14.dp))
                .background(CapriSurface)
        ) {
            val animacionesActivas = systemAnimationsEnabled(LocalContext.current.contentResolver)
            Crossfade(
                targetState = visual.avatarExpression,
                animationSpec = tween(
                    CapriPresentation.avatarCrossfadeMillis(animacionesActivas)
                ),
                label = "capri-avatar"
            ) { estado ->
                Image(
                    painter = painterResource(
                        id = viewModel.core.getExpressionImage(estado)
                    ),
                    contentDescription = stringResource(
                        R.string.avatar_content_description,
                        stringResource(CapriPresentation.expressionLabel(estado))
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                )
            }

            // Halo de voz (9.9B-4): SOLO mientras se habla.
            AvatarHalo(
                spec = CapriPresentation.haloSpec(
                    isSpeaking = visual.showSpeakingIndicator,
                    animationsEnabled = animacionesActivas
                ),
                modifier = Modifier.matchParentSize()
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
            text = stringResource(CapriPresentation.expressionLabel(visual.avatarExpression)),
            color = CapriDim,
            fontSize = 11.sp,
            textAlign = TextAlign.End
        )
    }
}

// MOTOR ACTIVO Y CONSENTIMIENTO EXTERNO

@Composable
private fun EngineConsentPanel(
    engine: CapriEngine,
    waiting: Boolean,
    consent: Boolean,
    available: Boolean,
    onGrant: () -> Unit,
    onRevoke: () -> Unit
) {

    val motorTexto = if (engine == CapriEngine.GROK) {
        "MOTOR: GROK"
    } else {
        "MOTOR: LOCAL"
    }
    val motorColor = if (engine == CapriEngine.GROK) {
        CapriCyan
    } else {
        Color(0xFF00E676)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CapriSurface)
            .border(1.dp, motorColor.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = motorTexto,
                color = motorColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            AnimatedVisibility(
                visible = waiting,
                enter = indicatorEnter(),
                exit = indicatorExit()
            ) {
                val descripcionEspera =
                    stringResource(R.string.waiting_indicator_description)
                Text(
                    text = stringResource(R.string.waiting_indicator),
                    color = CapriDim,
                    fontSize = 11.sp,
                    modifier = Modifier.semantics {
                        contentDescription = descripcionEspera
                    }
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        when {
            !available -> Text(
                // Sin endpoint no hay nada que autorizar: la
                // interfaz no debe dar a entender que Grok esté
                // disponible.
                text = "Motor externo no configurado (sin endpoint). " +
                    "Solo motor local.",
                color = CapriDim,
                fontSize = 11.sp
            )
            consent -> OutlinedButton(
                onClick = onRevoke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("REVOCAR MOTOR EXTERNO", color = CapriMagenta, fontSize = 12.sp)
            }
            else -> ExternalConsentFlow(onGrant = onGrant)
        }
    }
}

/**
 * Flujo de consentimiento informado: el aviso previo completo se
 * muestra ANTES de poder autorizar.
 */
@Composable
private fun ExternalConsentFlow(onGrant: () -> Unit) {

    val showNotice = remember { mutableStateOf(false) }

    if (!showNotice.value) {
        OutlinedButton(
            onClick = { showNotice.value = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("AUTORIZAR MOTOR EXTERNO", color = CapriCyan, fontSize = 12.sp)
        }
    } else {
        Text(
            text = EXTERNAL_CONSENT_NOTICE,
            color = CapriDim,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onGrant,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CapriCyan,
                    contentColor = Color(0xFF021018)
                )
            ) {
                Text("CONFIRMAR", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { showNotice.value = false },
                modifier = Modifier.weight(1f)
            ) {
                Text("CANCELAR", color = CapriDim, fontSize = 12.sp)
            }
        }
    }
}

// BURBUJAS DE CHAT

@Composable
private fun ChatBubble(message: ChatMessage) {

    val isUser = message.author == ChatAuthor.USER
    val isExternal = message.origin == CapriReplyOrigin.AI_ENGINE
    val accent = when {
        isUser -> CapriMagenta
        isExternal -> CapriCyan
        else -> moodColor(message.mood)
    }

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
                text = if (isUser) {
                    "TÚ"
                } else {
                    val motor = if (isExternal) " · GROK" else " · LOCAL"
                    CapriIdentity.NAME + motor
                },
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
