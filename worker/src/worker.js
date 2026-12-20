/**
 * CAPRI 2.0 ↔ GROK BRIDGE — CLOUDFLARE WORKER.
 *
 * Intermediario entre la aplicación Android de CAPRI y la API de
 * Grok. Recibe solicitudes validadas, pide al modelo SOLO TEXTO y
 * devuelve texto. La personalidad, identidad, emociones,
 * expresiones, permisos y acciones de CAPRI viven en la
 * aplicación; el Worker no los define ni los toca.
 *
 * REGLAS APLICADAS EN ESTE ARCHIVO:
 * - Sin herramientas, comandos ni acciones externas.
 * - Sin almacenamiento de conversaciones, mensajes, historial ni
 *   contexto (petición→respuesta; el único estado interno son
 *   contadores de límite de uso, sin datos de conversación).
 * - Sin registro (logs) de cuerpos de solicitud, respuestas ni
 *   secretos: no hay ninguna llamada a console.*.
 * - Sin memoria permanente.
 * - La clave de Grok vive SOLO como secreto del Worker
 *   (env.GROK_API_KEY, definido con `wrangler secret put`).
 *   Nunca se devuelve ni aparece en errores.
 * - CORS desactivado por defecto: el consumo previsto es la app
 *   Android nativa. ALLOWED_ORIGINS vacío = sin cabeceras CORS.
 */

import {
  ERROR_CODES,
  MAX_BODY_BYTES
} from './constants.js';
import { validateRequest } from './validation.js';
import { buildMessages } from './prompt.js';
import { callGrok } from './grok.js';
import { createRateLimiter, createRequestBudget } from './rateLimit.js';

const DEFAULT_RATE_LIMIT_PER_MINUTE = 30;

/**
 * Presupuesto diario de llamadas al motor POR AISLANTE (acota el
 * coste del abuso; no es una cuota global — ver README).
 */
const DEFAULT_DAILY_REQUEST_BUDGET = 500;

// Limitador por aislamiento (protección razonable contra abuso;
// la vida del estado es la del aislante del Worker).
const rateLimiter = createRateLimiter({
  limit: DEFAULT_RATE_LIMIT_PER_MINUTE,
  windowMs: 60_000,
  now: () => Date.now()
});

// Presupuesto diario de consumo del motor, por aislante.
const defaultBudget = createRequestBudget({ now: () => Date.now() });

/**
 * Comparación en tiempo aproximadamente constante de tokens,
 * vía digest SHA-256 (evita comparaciones que se cortan al
 * primer carácter distinto).
 */
async function tokensMatch(provided, expected) {

  const encoder = new TextEncoder();
  const [a, b] = await Promise.all([
    crypto.subtle.digest('SHA-256', encoder.encode(provided)),
    crypto.subtle.digest('SHA-256', encoder.encode(expected))
  ]);

  const va = new Uint8Array(a);
  const vb = new Uint8Array(b);
  let diff = 0;
  for (let i = 0; i < va.length; i += 1) {
    diff |= va[i] ^ vb[i];
  }
  return diff === 0;
}

/**
 * Punto de entrada comprobable del Worker.
 *
 * @param {Request} request
 * @param {Record<string, string|undefined>} env
 * @param {{fetch?: typeof fetch}} deps dependencias inyectables.
 * @returns {Promise<Response>}
 */
export async function handleRequest(request, env, deps = {}) {

  const doFetch = deps.fetch ?? ((...args) => globalThis.fetch(...args));
  const budget = deps.budget ?? defaultBudget;

  // Cabeceras CORS por petición (nunca compartidas entre
  // peticiones concurrentes).
  const cors = resolveCors(request, env);

  const respond = (status, body, extraHeaders = {}) =>
    new Response(JSON.stringify(body), {
      status,
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        // Las respuestas nunca se almacenan ni se cachean.
        'Cache-Control': 'no-store',
        'X-Content-Type-Options': 'nosniff',
        ...cors,
        ...extraHeaders
      }
    });

  // Error: SOLO código (y nombre de campo si aplica). Nunca
  // credenciales, textos internos ni detalles del servidor.
  const fail = (status, code, field = null, extraHeaders = {}) =>
    respond(
      status,
      field === null ? { error: code } : { error: code, field },
      extraHeaders
    );

  // ── Método HTTP permitido: solo POST ──────────────────────────
  if (request.method !== 'POST') {
    return fail(405, ERROR_CODES.METHOD_NOT_ALLOWED, null, {
      'Allow': 'POST'
    });
  }

  // ── Límite de solicitudes por IP ──────────────────────────────
  const clientIp = request.headers.get('CF-Connecting-IP') ?? 'unknown';

  const rate = rateLimiter.check(clientIp);
  if (!rate.allowed) {
    return fail(429, ERROR_CODES.RATE_LIMITED, null, {
      'Retry-After': String(rate.retryAfterSeconds)
    });
  }

  // ── Acceso al endpoint (A-1, defensa por capas) ──────────────
  //
  // La cabecera X-Capri-Token debe coincidir con el secreto del
  // Worker APP_TOKEN. Esto FRENAL abuso casual y el uso directo
  // de la URL, pero NO es autenticación fuerte: un token incluido
  // en la app puede extraerse de ella. Las capas restantes (rate
  // limit, presupuesto diario, límites de gasto de xAI, WAF al
  // desplegar) y sus limitaciones están documentadas en README.
  //
  // FAIL-CLOSED: sin APP_TOKEN configurado, el endpoint no sirve.
  const expectedToken = env.APP_TOKEN;
  const providedToken = request.headers.get('X-Capri-Token');

  if (
    typeof expectedToken !== 'string' ||
    expectedToken.length === 0
  ) {
    return fail(500, ERROR_CODES.INTERNAL_ERROR);
  }

  if (
    providedToken === null ||
    !(await tokensMatch(providedToken, expectedToken))
  ) {
    return fail(401, ERROR_CODES.UNAUTHORIZED);
  }

  // ── Content-Type: application/json ────────────────────────────
  const contentType = request.headers.get('Content-Type') ?? '';
  if (!contentType.toLowerCase().includes('application/json')) {
    return fail(415, ERROR_CODES.UNSUPPORTED_MEDIA_TYPE);
  }

  // ── Tamaño máximo del cuerpo ──────────────────────────────────
  const contentLength = request.headers.get('Content-Length');
  if (contentLength !== null && parseInt(contentLength, 10) > MAX_BODY_BYTES) {
    return fail(413, ERROR_CODES.PAYLOAD_TOO_LARGE);
  }

  const rawText = await request.text();

  const bodyBytes = new TextEncoder().encode(rawText).length;
  if (bodyBytes > MAX_BODY_BYTES) {
    return fail(413, ERROR_CODES.PAYLOAD_TOO_LARGE);
  }

  // ── Estructura JSON y campos del contrato ─────────────────────
  const parsed = validateRequest(rawText);
  if (!parsed.ok) {
    // Solo el NOMBRE del campo infractor, nunca valores.
    return fail(400, ERROR_CODES.BAD_REQUEST, parsed.field);
  }

  // ── Prompt (con filtro de privacidad del contexto) ────────────
  const messages = buildMessages(parsed.value, {
    allowPersonalContext: env.ALLOW_PERSONAL_CONTEXT === 'true'
  });

  // ── Presupuesto diario de consumo del motor ───────────────────
  //
  // Acota el coste de la API aunque el tráfico llegue desde muchas
  // IPs (límite por aislante; ver limitaciones en README).
  const dailyLimit = parseInt(env.DAILY_REQUEST_BUDGET, 10) > 0
    ? parseInt(env.DAILY_REQUEST_BUDGET, 10)
    : DEFAULT_DAILY_REQUEST_BUDGET;

  const spend = budget.consume(dailyLimit);
  if (!spend.allowed) {
    return fail(429, ERROR_CODES.BUDGET_EXHAUSTED, null, {
      'Retry-After': String(spend.retryAfterSeconds)
    });
  }

  // ── Llamada a Grok y respuesta del contrato ───────────────────
  //
  // CONTRATO DE RESPUESTA UNIFICADO con la app Android
  // (CapriAiJson.parseReply): {"reply", "model", "origin"}.
  // `origin` distingue el motor real: SOLO un texto generado por
  // Grok se etiqueta como "grok". Cualquier fallback se etiqueta
  // con otro origen ("fallback", …) y la app NUNCA lo presenta
  // como respuesta del motor externo (lo rechaza como Success y
  // muestra su propio fallback local con etiqueta LOCAL).
  const result = await callGrok(messages, env, { fetch: doFetch });

  if (result.ok) {
    return respond(200, {
      reply: result.text,
      model: result.model,
      origin: 'grok'
    });
  }

  switch (result.code) {
    case ERROR_CODES.UPSTREAM_TIMEOUT:
      return fail(504, ERROR_CODES.UPSTREAM_TIMEOUT);
    case ERROR_CODES.INTERNAL_ERROR:
      return fail(500, ERROR_CODES.INTERNAL_ERROR);
    default:
      // UPSTREAM_ERROR, INVALID_RESPONSE, EMPTY_RESPONSE,
      // RESPONSE_TOO_LONG: fallo del motor, sin detalles.
      return fail(502, result.code);
  }
}

/**
 * CORS restringido: sin orígenes por defecto (consumo: app
 * nativa). ALLOWED_ORIGINS es una lista separada por comas de
 * orígenes EXACTOS autorizados por el operador; nunca se inventan
 * dominios y nunca se usa '*'.
 */
function resolveCors(request, env) {

  const allowed = (env.ALLOWED_ORIGINS ?? '')
    .split(',')
    .map((s) => s.trim())
    .filter((s) => s.length > 0);

  const origin = request.headers.get('Origin');

  if (origin === null || !allowed.includes(origin)) {
    return {};
  }

  return {
    'Access-Control-Allow-Origin': origin,
    'Access-Control-Allow-Methods': 'POST',
    'Access-Control-Allow-Headers': 'Content-Type',
    'Vary': 'Origin'
  };
}

export default {
  /**
   * @param {Request} request
   * @param {Record<string, string|undefined>} env
   */
  fetch(request, env) {
    return handleRequest(request, env);
  }
};
