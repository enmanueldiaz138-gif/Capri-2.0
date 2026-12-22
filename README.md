# CAPRI 2.0

Asistente personal **CAPRI 2.0** — una aplicación Android con identidad, personalidad y arquitectura modular propias.

CAPRI es una inteligencia artificial conversacional con una personalidad definida (joven, juguetona, curiosa y honesta), un sistema de aprendizaje con consentimiento explícito y una interfaz cyberpunk en Jetpack Compose.

> **Estado actual:** motor local completo (conversación, análisis de mensajes, aprendizaje con consentimiento y gestión de tareas) **y arquitectura de comunicación con motor externo implementada y cubierta por pruebas automatizadas** (`UI → CapriChatViewModel → CapriCore → ConsentGatedClient → CapriHttpClient → Cloudflare Worker → Grok`), con los contratos Android/Worker unificados. **Sin memoria permanente entre reinicios** (perteneciente a una etapa posterior). **La conexión real con Grok no está configurada ni validada en producción**: el Cloudflare Worker no está desplegado y no hay secretos reales configurados; las pruebas automatizadas son locales y no demuestran funcionamiento en producción.

---

## Requisitos de compilación

| Componente | Versión |
|---|---|
| JDK | 17 |
| Android Gradle Plugin | 8.9.2 |
| Gradle | 8.11.1 (incluido mediante el Wrapper) |
| Kotlin | 1.9.24 |
| Jetpack Compose | BOM 2024.06.00 |
| compileSdk / targetSdk | 36 |
| Build Tools | 36.0.0 |
| minSdk | 31 (Android 12) |

No es necesario instalar Gradle: el repositorio incluye el **Gradle Wrapper** (`./gradlew`).

---

## Cómo compilar

```bash
# Compilar los APK de depuración de cada variante (Etapa 9.5)
./gradlew assembleDevDebug
./gradlew assembleProductionDebug
# Variante internal (pruebas internas de Play, Etapa 9.8A):
./gradlew assembleInternalDebug

# Los APK quedan en:
# app/build/outputs/apk/dev/debug/app-dev-debug.apk         (CAPRI Dev)
# app/build/outputs/apk/production/debug/app-production-debug.apk (CAPRI)
# app/build/outputs/apk/internal/debug/app-internal-debug.apk (CAPRI Test Interno)

# Ejecutar las pruebas unitarias (las tres variantes)
./gradlew testDevDebugUnitTest
./gradlew testProductionDebugUnitTest
./gradlew testInternalDebugUnitTest

# Análisis estático (lint) de las tres variantes
./gradlew lintDevDebug
./gradlew lintProductionDebug
./gradlew lintInternalDebug

# Limpiar compilaciones
./gradlew clean
```

### Variante `internal` (pruebas internas de Google Play)

La variante `internal` usa el **package ID oficial**
(`com.capri.assistant`), se identifica visualmente como
**CAPRI Test Interno** y solo puede conectarse al **Worker Dev**, con
configuración inyectada por **propiedades locales de Gradle** (jamás
versionadas en Git; sin claves, tokens ni credenciales; sin firma
release):

```bash
# Configure estas propiedades en ~/.gradle/gradle.properties (el del
# usuario): NUNCA en un gradle.properties versionado dentro del
# repositorio.
#   capriDevWorkerEndpoint=https://capri-grok-bridge-dev.<sub>.workers.dev
#   capriGcpProjectNumber=<número público de proyecto Google Cloud>
./gradlew assembleInternalDebug
```

Sin esas propiedades la conexión queda **desactivada** (endpoint
vacío y proyecto `0`). Incluso con propiedades, solo se acepta un
endpoint HTTPS del entorno Dev (`*.workers.dev` del Worker
`capri-grok-bridge-dev`): un endpoint de producción se rechaza y la
app queda en el motor local. `dev` nunca accede a ningún Worker y
`production` conserva sus valores por defecto desactivados.

### AAB de `internal` para Google Play (Etapa 9.8B)

La variante `internal` puede generar un **Android App Bundle** para
el track interno de Google Play:

```bash
./gradlew :app:bundleInternalRelease
# → app/build/outputs/bundle/internalRelease/app-internal-release.aab
```

Solo `internalRelease` existe como variante release: `devRelease` y
`productionRelease` están **deshabilitadas estructuralmente** y no
pueden generar ningún bundle.

#### Firma local (clave de subida) y custodia

1. **Genere la clave de subida usted mismo** — este repositorio y la
   automatización **nunca generan ni almacenan claves**:
   ```bash
   keytool -genkeypair -v -keystore ~/keystores/capri-upload.jks \
     -alias capri-upload -keyalg RSA -keysize 2048 -validity 10000
   ```
2. **Custodia**: guarde una copia de respaldo offline y en un gestor
   de contraseñas. La pérdida de la clave de subida obliga a un
   trámite de restablecimiento con Google. **Nunca** la suba a Git ni
   a ningún sistema de CI.
3. **Configure la firma en `~/.gradle/gradle.properties`** (el del
   usuario; **nunca** en un `gradle.properties` versionado):
   ```properties
   capriUploadKeystore=/home/<usuario>/keystores/capri-upload.jks
   capriUploadStorePassword=…
   capriUploadKeyAlias=capri-upload
   capriUploadKeyPassword=…
   ```
4. Con esas propiedades, `bundleInternalRelease` firma el AAB con la
   clave de subida; **sin ellas el bundle queda sin firmar** (es el
   estado de CI, que valida pero no contiene claves reales).

El AAB resultante es **solo para pruebas internas de Play**. El
`versionCode` se comparte con el futuro `production` (mismo package
ID) y debe incrementarse en cada subida. **No promover** este AAB a
producción.

#### CI del AAB (manual)

El workflow **Build internal AAB** se ejecuta únicamente con
`workflow_dispatch` (sin triggers automáticos: no se dispara con
`push` ni con eventos de pull request). Compila `internalRelease`
**sin claves**, comprueba que únicamente `internalRelease` puede
generar bundle y valida paquete, etiqueta, versión, SDK, endpoint
Dev y ausencia de credenciales (`scripts/validar-aab-internal.sh`).
Publica solo el informe de pruebas: el AAB no se distribuye desde
CI.

### Obtener el APK desde GitHub Actions

Cada `push` a `main`, cada pull request y cada ejecución manual del workflow **Build debug APK** compila el proyecto, ejecuta las pruebas y el lint, y publica el APK como artefacto:

1. Ve a la pestaña **Actions** del repositorio.
2. Selecciona la ejecución **Build debug APK** más reciente.
3. Descarga el artefacto **capri-dev-debug-apk** (variante Dev, disponible 14 días). El APK de la variante Production se compila para validación pero **no se publica** (no hay versión de producción firmada).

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
├── ai/              CapriAiClient — contrato del motor de inteligencia
│                    CapriAiJson — códec del contrato unificado
│                    CapriHttpClient — cliente HTTP del Cloudflare Worker
│                    ConsentGatedClient / CapriExternalConsent —
│                    consentimiento externo explícito y revocable
│                    ConsentTransmissionCoordinator — sincronización
│                    revocación ↔ transmisión (monitor único)
├── CapriChatViewModel — conversación, generaciones y STOP
└── MainActivity     Interfaz cyberpunk en Jetpack Compose

CapriPersonality (raíz) — motor local de respuestas con la voz de Capri
worker/            Cloudflare Worker (puente hacia la API de Grok):
                   validación, límites y privacidad; solo texto
```

### Principios arquitectónicos

- **El núcleo coordina, no ejecuta.** Las tareas de fondo las administra `CapriActivity`; ningún módulo lanza procesos automáticamente.
- **Razonamiento y ejecución separados.** Toda acción local pasa por `CapriValues.canPerformAction()` / `CapriCore.authorizeAction()`. Una respuesta del modelo nunca autoriza por sí sola una acción.
- **Capacidad STOP.** Las acciones pendientes pueden cancelarse (`stopPendingActions`); las tareas en ejecución se pausan, no se cancelan en caliente.
- **Almacenamiento temporal y limitado.** Todos los módulos tienen tope de memoria y política de expulsión segura. No hay memoria permanente entre sesiones todavía.

---

## Motor externo: Grok vía Cloudflare Worker

La app puede complementar su motor local con texto generado por un
modelo externo (Grok, de xAI) a través de un Cloudflare Worker
intermedio. La arquitectura de comunicación es:

```
UI → CapriChatViewModel → CapriCore → ConsentGatedClient
   → CapriHttpClient → Cloudflare Worker (worker/) → Grok (API de xAI)
```

- **Grok solo genera texto.** La personalidad, identidad, emociones,
  expresiones, permisos y acciones viven en la app y en CapriCore:
  el modelo externo no los controla ni autoriza acciones locales.
- **Contrato unificado Android ↔ Worker** (verificado por pruebas de
  integración): petición `{message, history:[{author, text}], context}`
  y respuesta `{"reply", "model", "origin"}`. Solo un texto real de
  Grok se etiqueta `origin: "grok"`; cualquier fallback se rechaza
  como éxito externo y la app muestra su propio fallback local con
  etiqueta LOCAL.
- **Lo que se transmite:** el mensaje actual, el diálogo reciente de
  la sesión (historial volátil limitado) y un contexto operativo
  (identidad, principios, rasgos, estilo, intención, límites). Los
  datos personales (intereses, experiencias, aprendizajes) **nunca**
  se envían.

### Consentimiento externo explícito y revocable

- Antes de autorizar el motor externo se muestra un **aviso previo
  completo** (`EXTERNAL_CONSENT_NOTICE`), que incluye qué datos se
  transmiten y la política de retención del proveedor (xAI conserva
  las solicitudes hasta 30 días por defecto salvo Zero Data
  Retention).
- El consentimiento es **explícito, revocable en cualquier momento y
  volátil de sesión**: no persiste entre reinicios de la app.
- **Revocar impide nuevas transmisiones y cancela las solicitudes en
  vuelo**; una revocación invalida también las solicitudes anteriores
  (nunca se rehabilitan con una concesión posterior).
- El consentimiento del **aprendizaje local** es independiente y
  nunca habilita el envío al motor externo, ni viceversa.

### Estado de esta integración

- El Worker **no está desplegado en producción** y **no hay secretos
  reales configurados** (ni `GROK_API_KEY` ni
  `GOOGLE_SERVICE_ACCOUNT_JSON`).
- **No existe comunicación real con Grok validada**: las pruebas de
  integración usan el manejador real del Worker y el cliente HTTP
  real de la app, con la frontera de xAI simulada. Una prueba
  simulada **no demuestra funcionamiento en producción**.
- La verificación de Play Integrity (Etapa 9.7, implementada) es
  **estadística** (lo que Google afirma de la app y el dispositivo),
  no una identidad criptográfica por instalación; sustituyó al
  antiguo `APP_TOKEN` embebido en el APK (extraíble), que fue
  ELIMINADO. Si Google indica que el proveedor de tokens expiró, la
  app lo descarta (cada fallo identifica al proveedor exacto que lo
  produjo: un fallo tardío jamás descarta un proveedor nuevo),
  prepara uno nuevo y reintenta la solicitud UNA sola vez; si la
  recuperación falla, la app sigue con el motor local
  (LOCAL_ENGINE), sin reintentos ilimitados.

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
9. **Consentimiento externo independiente.** Confirmar un aprendizaje local no habilita el envío de datos al motor externo; ese envío exige su propio consentimiento explícito, informado y revocable (ver *Motor externo*), y los intereses, experiencias y aprendizajes nunca se transmiten.

---

## Sistema de aprendizaje

- Las evidencias se deduplican por identificador; un mismo hecho repetido no infla el nivel de respaldo.
- Niveles: 1–2 evidencias = `HYPOTHESIS`, 3–4 = `DEVELOPING`, ≥5 = `ESTABLISHED` (que no significa verdad absoluta).
- Las correcciones reinician el nivel de respaldo y se registra la observación corregida.
- Límites: 50 aprendizajes, 25 evidencias por aprendizaje, con expulsión segura (nunca se eliminan aprendizajes establecidos).

---

## Voz de Capri (TTS local, Etapa 9.9A)

Capri puede leer sus respuestas en voz alta con el **TTS del propio
dispositivo** (sin servicios externos de voz y sin permisos nuevos):

- **Desactivada por defecto**: se activa con el botón «VOZ» de la
  interfaz. Preferencia de sesión: no se almacena.
- **Solo respuestas reales de Capri**: los estados, avisos y notas
  internas nunca se verbalizan; el texto se lee tal cual se publica,
  sin modificarse.
- **Solo voces locales en español**: si el dispositivo no tiene una
  voz española local (o solo tiene voces que requieren red), Capri
  permanece en silencio y muestra un aviso. Nunca cambia
  automáticamente de idioma.
- **STOP interrumpe la voz** de inmediato; una respuesta nueva
  sustituye a la locución anterior; no hay locuciones duplicadas.
- Los recursos TTS se liberan al cerrar el modelo de la vista.

## Ejecución de pruebas

```bash
# Pruebas Android (JVM; una suite completa por variante)
./gradlew testDevDebugUnitTest testProductionDebugUnitTest

# Pruebas del Cloudflare Worker (Node 20+; node:test, sin dependencias)
cd worker && npm test
```

- **Android (327 pruebas por variante; 29 clases):** consentimiento y privacidad, concurrencia
  y cancelación (carreras de revocación, STOP, sustitución de turnos),
  cliente HTTP (contrato, límites, errores, honestidad de origen),
  contratos del motor de inteligencia, y los módulos funcionales
  (`CapriValues`, `CapriLearning`, `CapriReasoning`,
  `CapriConversationAnalysis`, `CapriActivity`, núcleo…). Los informes
  quedan en `app/build/reports/tests/`.
- **Worker (128 pruebas):** validación de solicitudes, límites,
  seguridad del token, privacidad del contexto, errores y contrato de
  respuesta.
- **Integración app ↔ Worker (`WorkerIntegrationTest`):** usa el
  **manejador real del Worker** servido por HTTP frente al **cliente
  HTTP real de la app**, con la frontera de la API de xAI simulada.
  Detecta incompatibilidades reales de contrato entre ambos lados.
- **CI:** cada pull request ejecuta las pruebas Android (Gradle), las
  pruebas del Worker (`node --test`), el lint y la compilación del
  APK (workflows *Build debug APK* y *Worker tests*, ambos con
  permisos mínimos de solo lectura).

Las pruebas se ejecutan en JVM/CI, **no en un dispositivo Android
real**; y las pruebas con componentes simulados (incluida la frontera
xAI) **no demuestran funcionamiento en producción**.

---

## Limitaciones conocidas (estado real)

- **Sin memoria permanente entre reinicios**: el estado es volátil de
  sesión, incluido el consentimiento del motor externo. La memoria
  permanente está expresamente pospuesta a una etapa posterior.
- **Sin validación en producción**: el Worker no está desplegado, no
  hay secretos reales y la conexión real con Grok no está configurada
  ni probada. Todo lo verificado hoy es local/CI.
- **Pruebas sin dispositivo**: las pruebas Android corren en JVM
  (locales y CI); no se han ejecutado en un dispositivo ni emulador
  Android real. Una prueba simulada no demuestra comportamiento en
  producción.
- **Play Integrity es verificación estadística**, no identidad por
  instalación; un dispositivo comprometido puede no obtener token y
  quedarse solo con el motor local (ver *Motor externo* y
  `worker/README.md`).

---

## Recursos gráficos

Las expresiones de CAPRI (`capri_normal`, `capri_feliz`, `capri_seria`, `capri_curiosa`, `capri_sorprendida`, `capri_enojada`) son imágenes WebP en `app/src/main/res/drawable-nodpi/`, referenciadas mediante identificadores tipados (`@DrawableRes`).
