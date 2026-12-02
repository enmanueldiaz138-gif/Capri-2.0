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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private data class ChatLine(
    val fromUser: Boolean,
    val text: String
)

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
    var currentMood by rememberSaveable { mutableStateOf(CapriMood.NORMAL) }
    var isSpeaking by remember { mutableStateOf(false) }
    var lines by rememberSaveable(stateSaver = chatLinesSaver) {
        mutableStateOf(listOf(ChatLine(false, WelcomeText)))
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex)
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
        lines = lines + ChatLine(true, message) + ChatLine(false, response.text)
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
                .height(300.dp),
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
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

@Composable
private fun ChatHeader() {
    Column(Modifier.fillMaxWidth()) {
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
            Modifier.fillMaxWidth().height(1.dp)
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

    val hairSway by transition.animateFloat(
        initialValue = -2.5f,
        targetValue = 2.5f,
        animationSpec = infiniteRepeatable(
            tween(2300, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "hairSway",
    )

    val blink by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 3900
                0f at 0
                0f at 1800
                1f at 1870
                0f at 1940
                0f at 3900
            },
        ),
        label = "blink",
    )

    val floating by transition.animateFloat(
        initialValue = -2.5f,
        targetValue = 2.5f,
        animationSpec = infiniteRepeatable(tween(2500), RepeatMode.Reverse),
        label = "floating",
    )

    val glow by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1700), RepeatMode.Reverse),
        label = "glow",
    )

    val mouthMovement by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(190), RepeatMode.Reverse),
        label = "mouthMovement",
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
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val sx = size.width / 320f
            val sy = size.height / 360f
            val bob = floating

            fun pt(x: Float, y: Float) =
                Offset(x * sx, (y + bob) * sy)

            fun path(startX: Float, startY: Float, block: Path.() -> Unit) =
                Path().apply {
                    moveTo(startX * sx, (startY + bob) * sy)
                    block()
                }

            fun Path.line(x: Float, y: Float) {
                lineTo(x * sx, (y + bob) * sy)
            }

            fun Path.curve(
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

            // Aura de proyección
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        CapriPink.copy(alpha = 0.18f * glow),
                        CapriPurple.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = pt(160f, 175f),
                    radius = 170f * sx,
                ),
                radius = 170f * sx,
                center = pt(160f, 175f),
            )
            drawCircle(
                CapriPurple.copy(alpha = 0.42f),
                143f * sx,
                pt(160f, 178f),
                style = Stroke(1.3f * sx),
            )
            drawArc(
                CapriPink.copy(alpha = 0.75f),
                205f,
                105f,
                false,
                topLeft = Offset(35f * sx, (42f + bob) * sy),
                size = Size(250f * sx, 250f * sy),
                style = Stroke(1.5f * sx),
            )

            // Piernas estilizadas y botas
            drawPath(
                path(137f, 264f) {
                    curve(128f, 287f, 121f, 319f, 119f, 344f)
                    line(145f, 349f)
                    curve(153f, 322f, 158f, 293f, 160f, 270f)
                    close()
                },
                Brush.linearGradient(
                    listOf(Color(0xFF302536), Color(0xFF09070D)),
                ),
            )
            drawPath(
                path(163f, 270f) {
                    curve(168f, 297f, 177f, 325f, 192f, 346f)
                    line(218f, 341f)
                    curve(209f, 310f, 197f, 282f, 184f, 264f)
                    close()
                },
                Color(0xFF100D18),
            )
            drawPath(
                path(119f, 340f) {
                    line(144f, 345f)
                    line(151f, 357f)
                    line(109f, 357f)
                    close()
                },
                Color(0xFF09070D),
            )
            drawPath(
                path(192f, 340f) {
                    line(218f, 336f)
                    line(235f, 352f)
                    line(202f, 357f)
                    close()
                },
                Color(0xFF09070D),
            )
            drawPath(
                path(132f, 302f) {
                    line(151f, 311f)
                    line(139f, 335f)
                    line(125f, 327f)
                    close()
                },
                CapriGreen,
            )
            drawPath(
                path(184f, 307f) {
                    line(202f, 319f)
                    line(216f, 338f)
                    line(201f, 340f)
                    close()
                },
                CapriPink,
            )

            // Brazos pegados al cuerpo: postura más vertical
            drawPath(
                path(124f, 188f) {
                    curve(111f, 204f, 108f, 232f, 112f, 258f)
                    line(125f, 276f)
                    line(139f, 270f)
                    curve(133f, 243f, 137f, 217f, 145f, 199f)
                    close()
                },
                Color(0xFF17121E),
            )
            drawPath(
                path(193f, 190f) {
                    curve(207f, 205f, 213f, 232f, 208f, 257f)
                    line(198f, 276f)
                    line(184f, 270f)
                    curve(190f, 242f, 186f, 215f, 177f, 199f)
                    close()
                },
                Color(0xFF17121E),
            )
            // Manos
            drawPath(
                path(112f, 252f) {
                    line(126f, 257f)
                    line(128f, 279f)
                    line(119f, 287f)
                    line(109f, 278f)
                    close()
                },
                Color(0xFF211827),
            )
            drawPath(
                path(195f, 253f) {
                    line(209f, 250f)
                    line(214f, 276f)
                    line(204f, 287f)
                    line(195f, 278f)
                    close()
                },
                Color(0xFF211827),
            )

            // Torso fino y angular
            drawPath(
                path(132f, 178f) {
                    curve(145f, 169f, 176f, 169f, 189f, 180f)
                    line(202f, 235f)
                    line(187f, 274f)
                    line(160f, 287f)
                    line(133f, 274f)
                    line(118f, 235f)
                    close()
                },
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF342536),
                        Color(0xFF0A080F),
                        Color(0xFF211321),
                    ),
                    start = pt(115f, 175f),
                    end = pt(205f, 285f),
                ),
            )

            // Placas de hombros
            drawPath(
                path(123f, 185f) {
                    line(143f, 178f)
                    line(151f, 202f)
                    line(133f, 216f)
                    line(116f, 204f)
                    close()
                },
                CapriGreen,
            )
            drawPath(
                path(179f, 179f) {
                    line(197f, 185f)
                    line(211f, 204f)
                    line(193f, 218f)
                    line(176f, 201f)
                    close()
                },
                CapriPink,
            )

            // Emblema central y circuitos
            drawPath(
                path(145f, 207f) {
                    line(160f, 218f)
                    line(176f, 207f)
                    line(184f, 238f)
                    line(160f, 259f)
                    line(136f, 238f)
                    close()
                },
                CapriPink,
            )
            drawPath(
                path(160f, 218f) {
                    line(176f, 207f)
                    line(184f, 238f)
                    line(160f, 259f)
                    close()
                },
                Color(0xFFE90C68),
            )
            drawLine(CapriGreen, pt(160f, 258f), pt(160f, 279f), 2.5f * sx)
            drawLine(CapriPurple, pt(122f, 220f), pt(105f, 242f), 2f * sx)
            drawLine(CapriPink, pt(198f, 220f), pt(215f, 242f), 2f * sx)

            // Cuello
            drawPath(
                path(143f, 151f) {
                    line(177f, 151f)
                    line(181f, 190f)
                    line(160f, 204f)
                    line(137f, 190f)
                    close()
                },
                Color(0xFF17121F),
            )
            drawPath(
                path(145f, 169f) {
                    line(160f, 186f)
                    line(176f, 169f)
                    line(170f, 193f)
                    line(160f, 199f)
                    line(150f, 193f)
                    close()
                },
                CapriGreen,
            )

            // Cabello: gran silueta fucsia con picos
            withTransform({ translate(left = hairSway * sx) }) {
                drawPath(
                    path(105f, 121f) {
                        curve(69f, 111f, 38f, 88f, 34f, 53f)
                        line(12f, 17f)
                        curve(48f, 22f, 69f, 43f, 83f, 69f)
                        line(61f, 7f)
                        curve(94f, 10f, 109f, 37f, 122f, 59f)
                        line(113f, 0f)
                        curve(146f, 3f, 158f, 34f, 163f, 57f)
                        line(193f, 3f)
                        curve(214f, 18f, 215f, 43f, 210f, 63f)
                        line(274f, 17f)
                        curve(282f, 49f, 259f, 91f, 235f, 119f)
                        curve(205f, 153f, 132f, 154f, 105f, 121f)
                        close()
                    },
                    Brush.linearGradient(
                        listOf(
                            Color(0xFFFF9BC8),
                            Color(0xFFFF176B),
                            Color(0xFF97064C),
                        ),
                        start = pt(40f, 0f),
                        end = pt(270f, 155f),
                    ),
                )

                // Mechones laterales largos
                drawPath(
                    path(105f, 76f) {
                        line(18f, 43f)
                        curve(40f, 87f, 65f, 119f, 105f, 151f)
                        line(62f, 131f)
                        line(26f, 126f)
                        curve(57f, 159f, 84f, 166f, 115f, 153f)
                        close()
                    },
                    Color(0xFFE50963),
                )
                drawPath(
                    path(215f, 76f) {
                        line(302f, 43f)
                        curve(280f, 87f, 255f, 119f, 215f, 151f)
                        line(258f, 131f)
                        line(294f, 126f)
                        curve(264f, 159f, 237f, 166f, 205f, 153f)
                        close()
                    },
                    Color(0xFFD90961),
                )

                // Puntas superiores separadas
                drawPath(
                    path(86f, 92f) {
                        line(57f, 17f)
                        curve(84f, 23f, 101f, 45f, 113f, 67f)
                        line(111f, 0f)
                        curve(141f, 15f, 151f, 42f, 157f, 66f)
                        line(185f, 4f)
                        curve(207f, 20f, 210f, 47f, 202f, 70f)
                        line(260f, 17f)
                        curve(254f, 53f, 236f, 80f, 214f, 100f)
                        curve(177f, 126f, 119f, 124f, 86f, 92f)
                        close()
                    },
                    Brush.linearGradient(
                        listOf(
                            Color(0xFFFFB0D1),
                            Color(0xFFFF3D91),
                            Color(0xFFC9075C),
                        ),
                    ),
                )

                // Flequillos
                drawPath(
                    path(105f, 79f) {
                        curve(91f, 51f, 92f, 28f, 109f, 17f)
                        curve(126f, 34f, 128f, 55f, 138f, 78f)
                        line(120f, 65f)
                        close()
                    },
                    Color(0xFFFF70AC),
                )
                drawPath(
                    path(145f, 76f) {
                        line(164f, 5f)
                        curve(184f, 29f, 181f, 53f, 181f, 78f)
                        line(162f, 65f)
                        close()
                    },
                    Color(0xFFFF8ABC),
                )
                drawPath(
                    path(190f, 78f) {
                        curve(207f, 42f, 225f, 28f, 245f, 31f)
                        curve(233f, 59f, 218f, 77f, 201f, 91f)
                        close()
                    },
                    Color(0xFFFF5A9D),
                )

                // Puntas verdes y reflejos
                drawPath(
                    path(73f, 91f) {
                        line(25f, 64f)
                        curve(43f, 94f, 57f, 111f, 85f, 128f)
                        line(73f, 104f)
                        close()
                    },
                    CapriGreen,
                )
                drawPath(
                    path(246f, 90f) {
                        line(290f, 62f)
                        curve(274f, 94f, 259f, 112f, 233f, 128f)
                        line(245f, 105f)
                        close()
                    },
                    CapriGreen,
                )
                drawPath(
                    path(125f, 38f) {
                        line(144f, 12f)
                        line(140f, 53f)
                        close()
                    },
                    Color(0xFFB6FF75),
                )
                drawPath(
                    path(204f, 43f) {
                        line(230f, 20f)
                        line(215f, 58f)
                        close()
                    },
                    Color(0xFFB6FF75),
                )
                drawPath(
                    path(92f, 45f) {
                        curve(108f, 27f, 118f, 34f, 126f, 57f)
                        curve(110f, 48f, 101f, 47f, 92f, 45f)
                        close()
                    },
                    Color(0xFFFFC0D9).copy(alpha = 0.8f),
                )
            }

            // Rostro / máscara verde
            val mask = path(99f, 94f) {
                line(124f, 85f)
                line(195f, 85f)
                line(221f, 95f)
                line(229f, 124f)
                curve(221f, 151f, 198f, 169f, 160f, 179f)
                curve(122f, 169f, 99f, 151f, 91f, 124f)
                close()
            }
            drawPath(
                mask,
                Brush.linearGradient(
                    listOf(Color(0xFF9AFFD0), CapriGreen, Color(0xFF00A866)),
                    start = pt(100f, 85f),
                    end = pt(220f, 180f),
                ),
            )
            drawPath(mask, Color(0xFFD0FFE7), style = Stroke(2f * sx))

            // Cavidades oscuras de los ojos
            drawPath(
                path(104f, 108f) {
                    curve(119f, 96f, 141f, 99f, 151f, 113f)
                    line(149f, 145f)
                    curve(129f, 154f, 110f, 145f, 104f, 108f)
                    close()
                },
                Color(0xFF006345),
            )
            drawPath(
                path(169f, 113f) {
                    curve(180f, 99f, 201f, 96f, 216f, 108f)
                    curve(210f, 145f, 191f, 154f, 171f, 145f)
                    close()
                },
                Color(0xFF006345),
            )

            // Ojos azules con parpadeo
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
            val eyeBlink = if (blink > 0.5f) 0.12f else 1f

            listOf(126f, 194f).forEach { eyeX ->
                val center = pt(eyeX, eyeY)
                withTransform({
                    scale(1f, eyeBlink, center)
                }) {
                    drawCircle(Color(0xFF001E2C), 21f * sx * eyeScale, center)
                    drawCircle(Color(0xFF005B9E), 17f * sx * eyeScale, center)
                    drawCircle(
                        CapriBlue,
                        13f * sx * eyeScale,
                        Offset(center.x + pupilShift * sx, center.y),
                    )
                    drawCircle(
                        Color(0xFFA8E9FF),
                        5f * sx,
                        Offset(
                            center.x + (pupilShift - 3f) * sx,
                            center.y - 5f * sy,
                        ),
                    )
                }
            }

            // Boca: se mueve solo durante la respuesta escrita
            val mouthOffset = if (isSpeaking) mouthMovement * 4f else 0f
            when (mood) {
                CapriMood.HAPPY -> {
                    drawPath(
                        path(139f, 151f) {
                            line(160f, 160f + mouthOffset)
                            line(181f, 151f)
                            curve(170f, 174f, 150f, 174f, 139f, 151f)
                            close()
                        },
                        Color.White,
                    )
                }
                CapriMood.SURPRISED -> {
                    drawOval(
                        Color.White,
                        topLeft = pt(154f, 148f),
                        size = Size(13f * sx, (15f + mouthOffset) * sy),
                    )
                }
                else -> {
                    drawLine(
                        Color.White,
                        pt(144f, 157f),
                        pt(176f, 157f + mouthOffset),
                        2.5f * sx,
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Circuitos de la máscara
            drawLine(Color(0xFFD0FFE7), pt(101f, 140f), pt(116f, 147f), 1.5f * sx)
            drawLine(Color(0xFFD0FFE7), pt(219f, 140f), pt(204f, 147f), 1.5f * sx)
            drawLine(CapriGreen, pt(104f, 160f), pt(119f, 168f), 2f * sx)
            drawLine(CapriGreen, pt(216f, 160f), pt(201f, 168f), 2f * sx)

            // Partículas y fragmentos digitales
            val drift = hairSway * 2f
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
                val center = pt(particle.first, particle.second)
                val radius = if (index % 3 == 0) 4f else 2.5f
                drawCircle(particle.third.copy(alpha = 0.2f), radius * 2.5f * sx, center)
                drawCircle(particle.third, radius * sx, center)
            }
            drawPath(
                path(42f, 221f + drift) {
                    line(57f, 203f + drift)
                    line(54f, 232f + drift)
                    close()
                },
                CapriPink,
            )
            drawPath(
                path(274f, 226f - drift) {
                    line(290f, 207f - drift)
                    line(284f, 239f - drift)
                    close()
                },
                CapriGreen,
            )

            // Plataforma holográfica
            drawLine(
                CapriGreen.copy(alpha = 0.65f),
                pt(107f, 354f),
                pt(213f, 354f),
                1.5f * sx,
            )
            drawArc(
                CapriPurple.copy(alpha = 0.75f),
                0f,
                180f,
                false,
                topLeft = Offset(88f * sx, (330f + bob) * sy),
                size = Size(144f * sx, 36f * sy),
                style = Stroke(1.5f * sx),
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
            if (mine) "Tú" else "CAPRI",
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
            Text("Enviar", fontSize = 14.sp, textAlign = TextAlign.Center)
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
