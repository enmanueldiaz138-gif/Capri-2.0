# CAPRI 2.0

Asistente personal **CAPRI 2.0** — una aplicación Android con identidad, personalidad y arquitectura modular propias.

CAPRI es una inteligencia artificial conversacional con una personalidad definida (joven, juguetona, curiosa y honesta), un sistema de aprendizaje con consentimiento explícito y una interfaz cyberpunk en Jetpack Compose.

> **Estado actual:** etapa 2. Funcionalidades de conversación local, análisis de mensajes, aprendizaje con consentimiento y gestión de tareas. **Sin memoria permanente entre sesiones** (perteneciente a una etapa posterior) ni conexión a un modelo de lenguaje externo.

---

## Requisitos de compilación

| Componente | Versión |
|---|---|
| JDK | 17 |
| Android Gradle Plugin | 8.5.2 |
| Gradle | 8.7 (incluido mediante el Wrapper) |
| Kotlin | 1.9.24 |
| Jetpack Compose | BOM 2024.06.00 |
| compileSdk / targetSdk | 34 |
| minSdk | 31 (Android 12) |

No es necesario instalar Gradle: el repositorio incluye el **Gradle Wrapper** (`./gradlew`).

---

## Cómo compilar

```bash
# Compilar el APK de depuración
./gradlew assembleDebug

# El APK queda en:
# app/build/outputs/apk/debug/app-debug.apk

# Ejecutar las pruebas unitarias
./gradlew testDebugUnitTest

# Análisis estático (lint)
./gradlew lintDebug

# Limpiar compilaciones
./gradlew clean
```

### Obtener el APK desde GitHub Actions

Cada `push` a `main`, cada pull request y cada ejecución manual del workflow **Build debug APK** compila el proyecto, ejecuta las pruebas y el lint, y publica el APK como artefacto:

1. Ve a la pestaña **Actions** del repositorio.
2. Selecciona la ejecución **Build debug APK** más reciente.
3. Descarga el artefacto **capri-debug-apk** (disponible 14 días).

---

## Arquitectura de módulos

CAPRI está organizado en módulos coordinados por un núcleo central. Cada módulo tiene una responsabilidad acotada y documentada en su código.

```
com.capri.assistant
├── core/            CapriCore — núcleo coordinador de todos los módulos
│                    CapriIdentity — identidad protegida y principios
├── values/          CapriValues — principios, permisos y validación de acciones
├── personality/     CapriPersonality — rasgos estables y estilo de comunicación
├── reasoning/       CapriReasoning — análisis de intención (primera capa)
├── conversation/    CapriConversationAnalysis — señales conversacionales
│                    CapriConversationalIntelligence — aprendizaje controlado
├── context/         CapriContextManager — contexto temporal de sesión
├── interests/       CapriInterests — intereses propios de CAPRI
├── learning/        CapriLearning — aprendizajes y sus evidencias
├── experience/      CapriExperience — experiencias temporales
├── initiative/      CapriInitiative — propuestas (nunca se autoejecutan)
├── activity/        CapriActivity — tareas y máquina de estados
├── expression/      CapriExpression — estados visuales (@DrawableRes)
└── MainActivity     Interfaz cyberpunk en Jetpack Compose

CapriPersonality (raíz) — motor local de respuestas con la voz de Capri
```

### Principios arquitectónicos

- **El núcleo coordina, no ejecuta.** Las tareas de fondo las administra `CapriActivity`; ningún módulo lanza procesos automáticamente.
- **Razonamiento y ejecución separados.** Toda acción local pasa por `CapriValues.canPerformAction()` / `CapriCore.authorizeAction()`. Una respuesta del modelo nunca autoriza por sí sola una acción.
- **Capacidad STOP.** Las acciones pendientes pueden cancelarse (`stopPendingActions`); las tareas en ejecución se pausan, no se cancelan en caliente.
- **Almacenamiento temporal y limitado.** Todos los módulos tienen tope de memoria y política de expulsión segura. No hay memoria permanente entre sesiones todavía.

---

## Sistema de privacidad y consentimiento

Este es el eje del proyecto. Reglas verificadas por pruebas automáticas:

1. **Analizar nunca es consentir.** El análisis de mensajes (`CapriReasoning`, `CapriConversationAnalysis`) produce hipótesis, no aprendizajes.
2. **Confirmación explícita.** Registrar un aprendizaje requiere `userConfirmed = true` desde el flujo de autorización de la interfaz (`CapriCore.registerLearningObservation`, `CapriConversationalIntelligence.registerConfirmedObservation`).
3. **Datos privados = autorización.** Las observaciones con datos privados requieren autorización adicional (`containsPrivateData` + `authorized`).
4. **Hipótesis ≠ hechos.** El nivel de evidencia (`HYPOTHESIS → DEVELOPING → ESTABLISHED`) se muestra siempre; una hipótesis jamás se etiqueta como confirmada en el contexto del modelo.
5. **Rechazo respetado.** Una observación rechazada por el usuario (`reject`) no se reactiva jamás.
6. **Experiencias.** Nacen sin confirmar; la confirmación es una acción explícita (`confirmExperience(id)`).
7. **Separación de identidades.** Los aprendizajes del usuario (`LearningSubject.USER`) y los de CAPRI (`LearningSubject.CAPRI`) se almacenan por separado.
8. **Filtros de atribución.** No se atribuyen al usuario frases citadas, preferencias de terceros, escenarios hipotéticos ni preguntas.

---

## Sistema de aprendizaje

- Las evidencias se deduplican por identificador; un mismo hecho repetido no infla el nivel de respaldo.
- Niveles: 1–2 evidencias = `HYPOTHESIS`, 3–4 = `DEVELOPING`, ≥5 = `ESTABLISHED` (que no significa verdad absoluta).
- Las correcciones reinician el nivel de respaldo y se registra la observación corregida.
- Límites: 50 aprendizajes, 25 evidencias por aprendizaje, con expulsión segura (nunca se eliminan aprendizajes establecidos).

---

## Ejecución de pruebas

```bash
./gradlew testDebugUnitTest
```

Las pruebas cubren consentimiento y privacidad, `CapriValues`, `CapriLearning` (evidencias, rechazos, transiciones), `CapriReasoning`, `CapriConversationAnalysis` (falsos positivos), `CapriActivity` (transiciones de estado, STOP), coordinación de prioridades del núcleo, y los contratos de cada módulo. Los informes quedan en `app/build/reports/tests/`.

---

## Recursos gráficos

Las expresiones de CAPRI (`capri_normal`, `capri_feliz`, `capri_seria`, `capri_curiosa`, `capri_sorprendida`, `capri_enojada`) son imágenes WebP en `app/src/main/res/drawable-nodpi/`, referenciadas mediante identificadores tipados (`@DrawableRes`).
