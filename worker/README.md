# CAPRI 2.0 ↔ GROK BRIDGE — Cloudflare Worker

Intermediario seguro entre la aplicación Android de **CAPRI 2.0**
y la API de **Grok** (xAI). Recibe solicitudes validadas, pide al
modelo **solo texto** y devuelve texto. Sin dependencias de
ejecución; las pruebas se ejecutan con `node --test` (Node ≥ 20).
Wrangler está fijado SOLO como herramienta de validación de
configuración (ver *Pruebas*).

> **Estado real.** El cliente HTTP Android ya está implementado
> (`CapriHttpClient`, con consentimiento externo, cancelación y
> contratos probados), pero este Worker **no está desplegado ni
> conectado operativamente** con la app: no hay URL configurada en
> Android (`CapriAiConfig.ENDPOINT` vacío), no hay secretos y no hay
> despliegues. **Grok sigue desactivado.** El despliegue y la
> conexión real requieren autorización explícita (ver §5).

---

## 1. Arquitectura

```
┌────────────────────┐   POST / (JSON)    ┌──────────────────────┐   POST /v1/chat/completions   ┌──────────┐
│ App Android CAPRI  │ ─────────────────▶ │ capri-grok-bridge-*  │ ────────────────────────────▶ │ Grok API │
│ (cliente listo)    │ ◀───────────────── │ (este Worker)        │ ◀──────────────────────────── │ (xAI)    │
└────────────────────┘  {"reply","model","origin"} / {"error"}└──────────────────────┘   solo texto                   └──────────┘
```

| Módulo | Responsabilidad |
|---|---|
| `src/worker.js` | Método, límite de uso, Content-Type, tamaño, CORS, cabeceras seguras, mapeo de errores |
| `src/validation.js` | Validación estricta del contrato `AiRequest` (Etapa 1) |
| `src/prompt.js` | Ensamblaje del prompt + **filtro de privacidad del contexto** |
| `src/grok.js` | Llamada a Grok (HTTPS, timeout, clave secreta) + validación de la respuesta |
| `src/rateLimit.js` | Protección razonable contra abuso (en memoria, por IP) |
| `src/constants.js` | Límites del contrato (espejo de `ai/CapriAiClient.kt`) + códigos de error |

**La personalidad e identidad de CAPRI pertenecen a la aplicación,
no a Grok.** El Worker no define identidad, tono ni emociones: el
preámbulo del motor (`ENGINE_PREAMBLE`) es solo de formato y
comportamiento ("genera únicamente texto"; "la identidad, el tono
y el estilo los define el contexto operativo"). El contexto que
envía la app (`IDENTIDAD`, `RASGOS`, `ESTILO`, `LÍMITES`…) es lo
único que aporta identidad. Grok **no puede** controlar ánimo,
expresiones, permisos ni acciones: el Worker no implementa
herramientas, comandos ni acciones externas, y solo devuelve
texto plano.

`*` = `-dev` o `-prod`, según el entorno (ver *Entornos*).

## 1.1 Entornos: Dev / Production (Etapa 9.6)

El Worker existe en DOS entornos completamente independientes,
cada uno con su propio archivo de configuración Wrangler:

| Entorno | Worker | Configuración |
|---|---|---|
| **Dev** | `capri-grok-bridge-dev` | `worker/wrangler.dev.toml` |
| **Production** | `capri-grok-bridge-prod` | `worker/wrangler.prod.toml` |

- **Código compartido, configuración NO compartida:** ambos usan
  `src/` (sin duplicar código), pero cada archivo TOML es completo y
  autosuficiente: ningún valor, nombre o secreto se hereda del otro
  entorno. No hay un `wrangler.toml` común; ejecutar wrangler sin
  `--config` falla en lugar de usar un entorno por error.
- **Sin secretos en Git:** `GROK_API_KEY` y
  `GOOGLE_SERVICE_ACCOUNT_JSON` (cuenta de servicio que verifica
  Play Integrity) se definen SOLO con `wrangler secret put`, por entorno
  (`--config wrangler.dev.toml` / `--config wrangler.prod.toml`).
- **Fail-closed conservado:** sin credenciales configuradas el
  Worker devuelve error genérico y no sirve (comportamiento probado
  por `test/environments.test.js` y las pruebas del Worker).
- **ESTADO: ambos entornos están SIN DESPLEGAR.** No hay secretos
  configurados, no hay despliegues y Grok sigue desactivado. La
  separación de entornos no despliega ni activa nada; es solo
  configuración, pruebas y documentación.

Antes de poder desplegar cualquiera de los dos entornos hace falta
(una etapa futura, con autorización explícita): cuenta de
Cloudflare, `wrangler login`, secretos por entorno, límites de
gasto en la cuenta de xAI, decisión sobre retención/ZDR y la
configuración de WAF recomendada (ver §5).

## 2. Solicitudes y respuestas

### Solicitud (contrato `AiRequest` de la Etapa 1)

`POST /` con `Content-Type: application/json`:

```json
{
  "message": "mensaje actual del usuario",
  "history": [
    { "author": "USER",  "text": "turno anterior" },
    { "author": "CAPRI", "text": "respuesta anterior" }
  ],
  "context": "IDENTIDAD: ...\nRASGOS: ...\nLÍMITES: ..."
}
```

Validaciones (lo que no cumple, se rechaza):

| Campo | Regla | Límite |
|---|---|---|
| método | solo `POST` | `405` |
| `Content-Type` | `application/json` | `415` |
| cuerpo | tamaño máximo | 131072 bytes → `413` |
| `message` | requerido, string no vacío | ≤ 4000 caracteres |
| `history` | opcional, array de `{author, text}` con `author ∈ {USER, CAPRI}` | ≤ 10 turnos (`MAX_HISTORY_TURNS`), ≤ 1000 caracteres por turno (`MAX_TURN_LENGTH`) |
| `context` | opcional, string | ≤ 8192 caracteres |

`MAX_REPLY_LENGTH = 4000`, `MAX_HISTORY_TURNS = 10` y
`MAX_TURN_LENGTH = 1000` son **espejo exacto** del contrato de la
Etapa 1 (`app/src/main/java/com/capri/assistant/ai/CapriAiClient.kt`).
Campos desconocidos se ignoran (tolerancia futura); los campos del
contrato se validan de forma estricta.

### Respuestas

| Caso | Estado | Cuerpo |
|---|---|---|
| Éxito | `200` | `{"reply": "...", "model": "...", "origin": "grok"}` (contrato unificado con `CapriAiJson.parseReply`; `reply` no vacío, ≤ 4000 caracteres; SOLO texto real de Grok se etiqueta `"origin": "grok"`) |
| Solicitud fuera de contrato | `400` | `{"error": "bad_request", "field": "message"\|"history"\|"context"\|"body"}` (solo el nombre del campo, nunca valores) |
| Método no permitido | `405` | `{"error": "method_not_allowed"}` |
| Cuerpo excesivo | `413` | `{"error": "payload_too_large"}` |
| Content-Type incorrecto | `415` | `{"error": "unsupported_media_type"}` |
| Token de acceso ausente o incorrecto | `401` | `{"error": "unauthorized"}` |
| Exceso de solicitudes | `429` | `{"error": "rate_limited"}` + `Retry-After` |
| Presupuesto diario de consumo agotado | `429` | `{"error": "budget_exhausted"}` + `Retry-After` |
| Timeout de Grok | `504` | `{"error": "upstream_timeout"}` |
| Error de conexión/HTTP con Grok | `502` | `{"error": "upstream_error"}` |
| Respuesta de Grok malformada | `502` | `{"error": "invalid_response"}` |
| Respuesta de Grok vacía | `502` | `{"error": "empty_response"}` |
| Respuesta de Grok > 4000 car. | `502` | `{"error": "response_too_long"}` (se **rechaza**, nunca se trunca) |
| Fallo de configuración del Worker | `500` | `{"error": "internal_error"}` (genérico, sin detalles) |

**Mapeo hacia `AiResult` (implementado por el cliente Android
`CapriHttpClient` sobre este contrato):**

| Respuesta del Worker | `AiResult` |
|---|---|
| `200 {"reply","model","origin":"grok"}` | `Success(reply)` |
| `200` con `origin` distinto de `"grok"` (p. ej. un fallback) | `InvalidResponse` (nunca se presenta como motor externo) |
| `504 upstream_timeout` | `Timeout` |
| `502 upstream_error` | `NetworkError` |
| `502 invalid_response\|empty_response\|response_too_long` | `InvalidResponse` |
| `4xx/429/500` | `HttpError(código)` |
| Fallo de red o timeout app↔Worker | `NetworkError` / `Timeout` |

En todos los casos el cliente local de la app aplicará su
**fallback honesto** (`LOCAL_ENGINE`) si no hay `Success`.

### Por qué Chat Completions y no Responses API

La llamada usa `POST https://api.x.ai/v1/chat/completions`
(OpenAI-compatible). Chat Completions es **stateless**: no mantiene
continuidad de conversación en el lado de xAI ni guarda el
historial como servicio. La API `Responses`, en cambio, almacena
las respuestas para retomar conversaciones (`store: true` por
defecto), incompatible con la regla "no almacenar conversaciones,
mensajes, historial ni contexto". Si xAI retirara Chat
Completions, el punto de migración es `src/grok.js` (y debería
usarse `store: false`).

### Retención de datos de xAI (política del proveedor)

> **"Stateless" NO significa que las peticiones nunca se
> almacenen del lado del proveedor.**

Según la política documentada de xAI (FAQ de seguridad de la API
y Términos Enterprise):

- **Por defecto, las peticiones y respuestas de la API se
  conservan cifradas en los servidores de xAI durante 30 días**
  (auditoría de abuso o uso indebido) y se eliminan automáticamente
  después. xAI declara que **no entrena modelos con esos datos**
  salvo permiso expreso del cliente.
- **Zero Data Retention (ZDR)**: ajuste a nivel de equipo en la
  consola de Grok (Team Settings). Con ZDR activo, las entradas y
  salidas del modelo no se persisten en disco y la retención de 30
  días no se aplica. xAI devuelve la cabecera de respuesta
  `x-zero-data-retention: true|false` para poder **verificar** el
  estado real. ZDR desactiva funcionalidades que dependen de
  almacenamiento (Responses con estado, Files/Collections, Batch,
  completados diferidos, historial de voz): **Chat Completions es
  compatible con ZDR**.
- **Este repositorio NO puede afirmar que ZDR esté activo**: es un
  ajuste de la cuenta de xAI, no del código. La verificación
  obligatoria está en el procedimiento de despliegue (§5): activar
  ZDR si las exigencias de privacidad lo requieren y confirmar la
  cabecera en la prueba de humo.
- Sin ZDR, los términos enterprise además prevén el uso de datos
  agregados o desidentificados derivados del servicio.

Por tanto, los mensajes que la app envíe **serán procesados por un
tercero (xAI) con la retención arriba indicada**. Esto debe
reflejarse en el aviso de privacidad de la aplicación (Etapa 5) y
compatible con el consentimiento pendiente de M-3.

## 3. Seguridad y privacidad

- **Credenciales:** la clave de Grok SOLO existe como secreto del
  Worker (`GROK_API_KEY`, `npx wrangler secret put GROK_API_KEY`);
  igual el JSON de la cuenta de servicio de Google que verifica
  Play Integrity (`GOOGLE_SERVICE_ACCOUNT_JSON`, Etapa 9.7; el
  endpoint OAuth está FIJO en `https://oauth2.googleapis.com/token`
  y el `token_uri` del JSON se ignora y se rechaza si es alterno).
  Prohibido: archivos del repositorio, APK, BuildConfig, GitHub
  Actions, logs o mensajes de error. La clave viaja únicamente en
  la cabecera `Authorization` hacia `api.x.ai` y **nunca** aparece
  en respuestas (verificado por pruebas). APP_TOKEN/X-Capri-Token
  fueron ELIMINADOS: no existe modo de autenticación débil.
- **Sin almacenamiento:** el Worker es petición→respuesta. No hay
  KV, Durable Objects ni base de datos. El único estado interno
  son contadores de límite de uso por IP (sin datos de
  conversación). Verificado por pruebas (una petición no ve datos
  de otra).
- **Sin logs:** no existe ninguna llamada a `console.*`; la
  observabilidad de Cloudflare está desactivada en
  `wrangler.dev.toml` / `wrangler.prod.toml`. Los errores devuelven
  solo códigos.
- **Sin memoria permanente** de ningún tipo.
- **Sin acciones:** el modelo solo genera texto; sin herramientas,
  comandos ni ejecución externa.
- **HTTPS:** las llamadas a Grok solo se permiten hacia URLs
  `https://` (validado en código). El tráfico hacia el Worker va
  por HTTPS (plataforma Cloudflare).
- **Cabeceras:** `Cache-Control: no-store` (las respuestas nunca
  se cachean) y `X-Content-Type-Options: nosniff`.
- **CORS:** desactivado por defecto (el consumo previsto es la app
  Android nativa). `ALLOWED_ORIGINS` acepta una lista **exacta**
  de orígenes web; nunca `*`. No se inventan dominios.
  `Access-Control-Allow-Headers` autoriza `Content-Type` y
  `X-Capri-Integrity-Token` (la cabecera de Play Integrity), y el
  preflight `OPTIONS` de un origen autorizado responde `204` con
  esas cabeceras. El preflight NO autentica nada: la solicitud real
  (POST) exige la verificación de integridad completa.
- **Abuso y acceso:** defensa por capas detallada abajo.

### Protección del endpoint: capas y limitaciones

Ningún mecanismo aislado es suficiente; el Worker aplica capas y
documenta **honestamente** lo que cada una protege y lo que no:

| Capa | Qué hace | Limitaciones (reales) |
|---|---|---|
| 0. No desplegado | El endpoint no existe públicamente hasta autorización | — |
| 1. **Play Integrity** (cabecera `X-Capri-Integrity-Token`, verificada contra Google; Etapa 9.7) | Solo acepta solicitudes de la app oficial instalada (`PLAY_RECOGNIZED` + `LICENSED`) en dispositivo íntegro (`MEETS_DEVICE_INTEGRITY`), con hash SHA-256 del cuerpo exacto coincidente y marca temporal reciente (formato estricto de `timestampMillis`: cadena numérica o entero exacto, en un rango de fechas válido); **fail-closed** sin credenciales (`GOOGLE_SERVICE_ACCOUNT_JSON` → 500) o sin verificación (401) | Verificación **estadística** de la app y el dispositivo a nivel de población, no identidad criptográfica por instalación; un dispositivo comprometido puede no obtener token (la app sigue solo con motor local); sustituye al antiguo `APP_TOKEN` (token embebido extraíble), que fue ELIMINADO |
| 2. Rate limit por IP (30/min, en memoria) | Acota la tasa por cliente | Por aislante (no global); se reinicia al reciclar aislantes; detrás de NAT varias personas comparten cuota; IPs distribuidas lo eluden |
| 3. Presupuesto diario de llamadas al motor (500/día por aislante, `DAILY_REQUEST_BUDGET`) | Acota el **coste** máximo de la API por aislante, incluso con IPs distribuidas | No es cuota global exacta: cada aislante cuenta por separado |
| 4. Límites de tamaño y validación estricta | Imposibilita cuerpos o campos abusivos | (Ver §2) |
| 5. Límites de gasto y alcance de la clave en **xAI** (consola: créditos, `api-key:endpoint:chat`, modelo restringido, rotación) | Techo real de dinero y de superficie de la clave | Requiere configuración en la cuenta (al desplegar) |
| 6. **Cloudflare** WAF / Rate Limiting / alertas de abuso (al desplegar) | Reglas por geo/ASN, cuotas distribuidas, notificaciones | Requiere configuración en la cuenta (al desplegar); no se configura en este repositorio |

**CORS no forma parte de esta protección**: solo afecta a
navegadores y no autentica a nadie; su configuración (vacía por
defecto) evita usos web no deseados, no sustituye al token.

**Opciones futuras (no implementadas, con sus propios límites):**
tokens por usuario con validación en servidor (requiere backend de
identidad) o *certificate pinning* en la app (etapa futura). La
attestación de integridad (Play Integrity) ya está implementada
(Etapa 9.7) con sus limitaciones documentadas arriba. Cualquier
promesa de "autenticación total" desde el APK sería falsa: un
cliente distribuido siempre puede ser analizado.

### Consentimiento (auditoría M-3, pendiente)

**No se asume que la aplicación haya resuelto el consentimiento
de cada dato.** Por defecto (`ALLOW_PERSONAL_CONTEXT = "false"`)
las secciones del contexto con información personal del usuario —
`INTERESES ACTIVOS`, `EXPERIENCIAS CONFIRMADAS`,
`APRENDIZAJES DEL USUARIO` — **se eliminan antes de enviar nada a
Grok**, aunque la app las incluya. El filtro corta **desde la
primera sección personal hasta el final del contexto** (A2-1):
tampoco viajan sus líneas de continuación multilínea ni nada de lo
que venga después, de modo que el contenido del usuario no puede
introducir cabeceras falsas para reactivar el envío. Solo viajan
con `ALLOW_PERSONAL_CONTEXT = "true"`, cosa que **no debe
activarse antes de resolver M-3** (consentimiento explícito por
dato). La identidad, rasgos, estilo y límites de Capri (que no son
datos personales del usuario, y que la app escribe antes de las
secciones personales) siempre viajan. El contexto no se
almacena ni se usa para otros fines: solo alimenta el prompt de
la petición en curso.

## 4. Pruebas

```bash
cd worker
npm ci          # instala SOLO wrangler fijado (validación de config)
npm test        # node --test — sin dependencias de ejecución

# Validación REAL de las configuraciones con Wrangler 4.176.0
# (deploy --dry-run: compila y valida; NO despliega, NO pide
# credenciales, NO activa nada):
npm run validate:dev    # wrangler.dev.toml  (capri-grok-bridge-dev)
npm run validate:prod   # wrangler.prod.toml (capri-grok-bridge-prod)
```

**128 pruebas** (ejecución real verificada) cubren: solicitudes
válidas (incluida la llamada correcta a Grok con `Authorization`),
JSON malformado, campos fuera de contrato, límites de
`message`/`history`/`context`, historial excesivo, respuestas
vacías/malformadas/>4000 de Grok, errores HTTP y de conexión de
Grok, timeout real, error 500 sin clave, **ausencia de
filtraciones del secreto**, **ausencia de logs**, **ausencia de
almacenamiento entre conversaciones**, el filtro de privacidad del
contexto, el límite de solicitudes (429), la configuración de
CORS, el **aislamiento de entornos** (nombres dev/prod,
independencia de configuraciones, ausencia de secretos en los
archivos versionados pertinentes y fallo cerrado sin credenciales),
y los **12 escenarios de verificación de Play Integrity** (token
válido/ausente/manipulado, hash del cuerpo incorrecto, paquete
incorrecto, app no reconocida, licencia inválida, integridad de
dispositivo insuficiente, token vencido o futuro, credenciales de
Google ausentes, error de OAuth y error de Google al decodificar),
la **validación estricta de `timestampMillis`** (formato
documentado por Google como cadena numérica; números enteros
exactos por conveniencia; rechazo de texto, vacíos, valores no
finitos o inseguros y fechas fuera de rango — 8 pruebas), con
dependencias simuladas inyectadas (`test/integrity.test.js`), la
**configuración CORS** (`Allow-Headers` con `X-Capri-Integrity-Token`,
preflight `OPTIONS` y ausencia de bypass de la autenticación) y la
**Corrección de auditoría del OAuth de Google** (endpoint fijado
en `https://oauth2.googleapis.com/token`, `token_uri` de las
credenciales ignorado y un destino alterno rechazado, sin
redirecciones que puedan desviar la aserción firmada).

La validación Wrangler usa la versión **exacta** `wrangler@4.176.0`
fijada en `devDependencies` y `package-lock.json` (reproducible):
es una herramienta de validación de configuración, no una
dependencia de ejecución, y en modo `--dry-run` no despliega ni
accede a credenciales.

## 5. Despliegue (requiere autorización previa)

> El Worker **no** está desplegado (ningún entorno). Estos pasos
> son para cuando autorices el despliegue. Requieren una cuenta de
> Cloudflare. Elige el entorno de forma EXPLÍCITA en cada comando
> (`--config wrangler.dev.toml` o `--config wrangler.prod.toml`):
> no existe configuración por defecto, precisamente para que ningún
> entorno se use accidentalmente.

```bash
cd worker

# 1. Instalar la versión FIJADA de wrangler (devDependency exacta
#    en package.json + package-lock.json; nunca una versión suelta)
npm ci

# 2. Autenticarse con Cloudflare (una sola vez)
npx wrangler login

# 3. Configurar los secretos SOLO como secretos del Worker, POR
#    ENTORNO (nunca en archivos, shell con historial, repo ni CI)
#    DEV:
npx wrangler secret put GROK_API_KEY --config wrangler.dev.toml
npx wrangler secret put GOOGLE_SERVICE_ACCOUNT_JSON --config wrangler.dev.toml
#    PRODUCTION:
npx wrangler secret put GROK_API_KEY --config wrangler.prod.toml
npx wrangler secret put GOOGLE_SERVICE_ACCOUNT_JSON --config wrangler.prod.toml

# 4. Endurecer la cuenta de xAI (límites reales de coste):
#    - Límite de gasto / créditos en console.x.ai → Billing
#    - Clave con alcance mínimo: endpoint chat + modelo concreto
#    - Plan de rotación de claves

# 5. PRIVACIDAD — verificar la retención en la cuenta de xAI
#    (NO asumir nada sobre el código):
#    - Decidir si se activa Zero Data Retention (ZDR) en
#      Team Settings de la consola de Grok (recuerda: desactiva
#      Responses con estado, Files/Collections, Batch y deferred)
#    - En la prueba de humo (paso 7), capturar la cabecera
#      `x-zero-data-retention` de la respuesta y comprobar que
#      refleja el estado decidido. NO declarar ZDR activo sin
#      esta verificación real.

# 6. Revisar la configuración del entorno elegido
#    (wrangler.dev.toml o wrangler.prod.toml; variables no sensibles):
#    - GROK_API_URL / GROK_MODEL / GROK_TIMEOUT_MS / GROK_MAX_TOKENS
#    - DAILY_REQUEST_BUDGET (presupuesto diario por aislante)
#    - ALLOWED_ORIGINS (vacío para app nativa)
#    - ALLOW_PERSONAL_CONTEXT = "false" (hasta resolver M-3)

# 7. Desplegar SOLO el entorno elegido (URL https://...workers.dev)
#    DEV:        npx wrangler deploy --config wrangler.dev.toml
#    PRODUCTION: npx wrangler deploy --config wrangler.prod.toml

# 8. Verificación manual (sin exponer secretos)
#    Sin token → debe devolver 401 unauthorized:
#    SIN token de integridad válido, el Worker responde 401: solo
#    la app oficial genera tokens Play Integrity (Etapa 9.7). La
#    comprobación funcional se hace desde la app; desde curl solo
#    cabe verificar el rechazo (fail-closed):
curl -s -i -X POST "https://<tu-worker>.workers.dev/" \
  -H "Content-Type: application/json" \
  -d '{"message":"hola"}'
#    → 401 {"error":"unauthorized"}
# → {"reply":"ok","model":"...","origin":"grok"} + cabecera x-zero-data-retention: true|false

# 9. Configuración adicional recomendada en el panel de
#    Cloudflare (autorización aparte): reglas WAF / Rate
#    Limiting por geo-ASN y alertas de abuso.
```

Configuración recomendada posterior (con autorización):
fijar un dominio propio con HTTPS, ajustar el límite de
solicitudes en `src/worker.js`, y valorar el Rate Limiting
distribuido de Cloudflare para cuotas globales exactas.

**Prohibido por defecto:** desplegar sin autorización, guardar la
clave fuera del secreto del Worker, activar observabilidad/logs,
activar `ALLOW_PERSONAL_CONTEXT` antes de resolver M-3, permitir
orígenes web innecesarios o `*`.
