# CAPRI 2.0 ↔ GROK BRIDGE — Cloudflare Worker

Intermediario seguro entre la aplicación Android de **CAPRI 2.0**
y la API de **Grok** (xAI). Recibe solicitudes validadas, pide al
modelo **solo texto** y devuelve texto. Sin dependencias; las
pruebas se ejecutan con `node --test` (Node ≥ 20).

> **Estado: Etapa 2 (completada).** El Worker NO está desplegado
> ni conectado a la app. La conexión desde Android (cliente HTTP)
> pertenece a la Etapa 3, pendiente de autorización.

---

## 1. Arquitectura

```
┌────────────────────┐   POST / (JSON)    ┌──────────────────────┐   POST /v1/chat/completions   ┌──────────┐
│ App Android CAPRI  │ ─────────────────▶ │ capri-grok-bridge    │ ────────────────────────────▶ │ Grok API │
│ (Etapa 3, futuro)  │ ◀───────────────── │ (este Worker)        │ ◀──────────────────────────── │ (xAI)    │
└────────────────────┘  {"text"}/{"error"}└──────────────────────┘   solo texto                   └──────────┘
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
| Éxito | `200` | `{"text": "..."}` (no vacío, ≤ 4000 caracteres) |
| Solicitud fuera de contrato | `400` | `{"error": "bad_request", "field": "message"\|"history"\|"context"\|"body"}` (solo el nombre del campo, nunca valores) |
| Método no permitido | `405` | `{"error": "method_not_allowed"}` |
| Cuerpo excesivo | `413` | `{"error": "payload_too_large"}` |
| Content-Type incorrecto | `415` | `{"error": "unsupported_media_type"}` |
| Exceso de solicitudes | `429` | `{"error": "rate_limited"}` + `Retry-After` |
| Timeout de Grok | `504` | `{"error": "upstream_timeout"}` |
| Error de conexión/HTTP con Grok | `502` | `{"error": "upstream_error"}` |
| Respuesta de Grok malformada | `502` | `{"error": "invalid_response"}` |
| Respuesta de Grok vacía | `502` | `{"error": "empty_response"}` |
| Respuesta de Grok > 4000 car. | `502` | `{"error": "response_too_long"}` (se **rechaza**, nunca se trunca) |
| Fallo de configuración del Worker | `500` | `{"error": "internal_error"}` (genérico, sin detalles) |

**Mapeo RECOMENDADO hacia `AiResult` (para el futuro cliente
Android de la Etapa 3), sin cambiar el contrato:**

| Respuesta del Worker | `AiResult` |
|---|---|
| `200 {"text"}` | `Success(text)` |
| `504 upstream_timeout` | `Timeout` |
| `502 upstream_error` | `NetworkError` |
| `502 invalid_response\|empty_response\|response_too_long` | `InvalidResponse` |
| `4xx/429/500` | `HttpError(código)` |
| Fallo de red o timeout app↔Worker | `NetworkError` / `Timeout` |

En todos los casos el cliente local de la app aplicará su
**fallback honesto** (`LOCAL_ENGINE`) si no hay `Success`.

### Por qué Chat Completions y no Responses API

La llamada usa `POST https://api.x.ai/v1/chat/completions`
(OpenAI-compatible). La API `Responses` de xAI **almacena las
respuestas en el servidor durante 30 días por defecto**
(`store: true`), incompatible con la regla "no almacenar
conversaciones, mensajes, historial ni contexto". Chat
Completions es **stateless** ("no storage — manage history
yourself"): cada petición transporta lo necesario y no persiste
nada. Si xAI retirara este endpoint, el punto de migración es
`src/grok.js` (y debería usarse `store: false`).

## 3. Seguridad y privacidad

- **Credenciales:** la clave de Grok SOLO existe como secreto del
  Worker (`GROK_API_KEY`, `npx wrangler secret put GROK_API_KEY`).
  Prohibido: archivos del repositorio, APK, BuildConfig, GitHub
  Actions, logs o mensajes de error. La clave viaja únicamente en
  la cabecera `Authorization` hacia `api.x.ai` y **nunca** aparece
  en respuestas (verificado por pruebas).
- **Sin almacenamiento:** el Worker es petición→respuesta. No hay
  KV, Durable Objects ni base de datos. El único estado interno
  son contadores de límite de uso por IP (sin datos de
  conversación). Verificado por pruebas (una petición no ve datos
  de otra).
- **Sin logs:** no existe ninguna llamada a `console.*`; la
  observabilidad de Cloudflare está desactivada en
  `wrangler.toml`. Los errores devuelven solo códigos.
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
- **Abuso:** límite de solicitudes por IP en memoria (30/min por
  defecto) + límites estrictos de tamaño. Protección razonable;
  una cuota global exacta requeriría recursos de Cloudflare que
  exigen autorización adicional.

### Consentimiento (auditoría M-3, pendiente)

**No se asume que la aplicación haya resuelto el consentimiento
de cada dato.** Por defecto (`ALLOW_PERSONAL_CONTEXT = "false"`)
las secciones del contexto con información personal del usuario —
`INTERESES ACTIVOS`, `EXPERIENCIAS CONFIRMADAS`,
`APRENDIZAJES DEL USUARIO` — **se eliminan antes de enviar nada a
Grok**, aunque la app las incluya. Solo viajan con
`ALLOW_PERSONAL_CONTEXT = "true"`, cosa que **no debe activarse
antes de resolver M-3** (consentimiento explícito por dato). La
identidad, rasgos, estilo y límites de Capri (que no son datos
personales del usuario) siempre viajan. El contexto no se
almacena ni se usa para otros fines: solo alimenta el prompt de
la petición en curso.

## 4. Pruebas

```bash
cd worker
npm test        # node --test — sin dependencias
```

39 pruebas cubren: solicitudes válidas (incluida la llamada
correcta a Grok con `Authorization`), JSON malformado, campos
fuera de contrato, límites de `message`/`history`/`context`,
historial excesivo, respuestas vacías/malformadas/>4000 de Grok,
errores HTTP y de conexión de Grok, timeout real, error 500 sin
clave, **ausencia de filtraciones del secreto**, **ausencia de
logs**, **ausencia de almacenamiento entre conversaciones**, el
filtro de privacidad del contexto, el límite de solicitudes
(429) y la configuración de CORS.

## 5. Despliegue (requiere autorización previa)

> El Worker **no** está desplegado. Estos pasos son para cuando
> autorices el despliegue. Requieren una cuenta de Cloudflare.

```bash
cd worker

# 1. Instalar wrangler (herramienta oficial, no se guarda en el repo)
npm install --no-save wrangler

# 2. Autenticarse con Cloudflare (una sola vez)
npx wrangler login

# 3. Configurar la clave de Grok SOLO como secreto del Worker
#    (la clave se crea en console.x.ai → API Keys; se pega de
#    forma interactiva: nunca se escribe en archivos ni en shell
#    con historial visible)
npx wrangler secret put GROK_API_KEY

# 4. Revisar wrangler.toml (variables no sensibles):
#    - GROK_API_URL / GROK_MODEL / GROK_TIMEOUT_MS / GROK_MAX_TOKENS
#    - ALLOWED_ORIGINS (vacío para app nativa)
#    - ALLOW_PERSONAL_CONTEXT = "false" (hasta resolver M-3)

# 5. Desplegar (produce una URL https://...workers.dev)
npx wrangler deploy

# 6. Verificación manual (sin exponer secretos)
curl -s -X POST "https://<tu-worker>.workers.dev/" \
  -H "Content-Type: application/json" \
  -d '{"message":"responde solo: ok"}'
# → {"text":"ok"} (o similar)
```

Configuración recomendada posterior (con autorización):
fijar un dominio propio con HTTPS, ajustar el límite de
solicitudes en `src/worker.js`, y valorar el Rate Limiting
distribuido de Cloudflare para cuotas globales exactas.

**Prohibido por defecto:** desplegar sin autorización, guardar la
clave fuera del secreto del Worker, activar observabilidad/logs,
activar `ALLOW_PERSONAL_CONTEXT` antes de resolver M-3, permitir
orígenes web innecesarios o `*`.
