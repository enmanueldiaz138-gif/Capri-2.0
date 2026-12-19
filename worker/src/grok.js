/**
 * CAPRI ↔ GROK BRIDGE — LLAMADA A LA API DE GROK.
 *
 * Se usa el endpoint Chat Completions (POST /v1/chat/completions)
 * porque es STATELESS: no mantiene continuidad de conversación en
 * el lado de xAI ni almacena el historial como servicio (la API
 * Responses, en cambio, guarda las respuestas para retomar
 * conversaciones, incompatible con la regla "no almacenar").
 *
 * IMPORTANTE (retención del proveedor): "stateless" NO significa
 * que las peticiones nunca se almacenen del lado de xAI. Según la
 * política documentada de xAI, por defecto las peticiones y
 * respuestas de la API se conservan cifradas durante 30 días
 * (auditoría de abuso) salvo que el equipo active Zero Data
 * Retention (ZDR). Ver worker/README.md §Retención de datos.
 *
 * SEGURIDAD: la clave de Grok viaja solo en la cabecera
 * Authorization hacia api.x.ai. Nunca se devuelve, se registra ni
 * se incluye en mensajes de error.
 */

import { ERROR_CODES, MAX_REPLY_LENGTH } from './constants.js';

const DEFAULT_API_URL = 'https://api.x.ai/v1/chat/completions';
const DEFAULT_MODEL = 'grok-4.7';
const DEFAULT_TIMEOUT_MS = 30000;
const DEFAULT_MAX_TOKENS = 2048;

/**
 * Resultado de la llamada:
 *   {ok: true, text, model} | {ok: false, code: ERROR_CODES.*}
 *
 * `model` es el modelo REALMENTE usado en la solicitud (para que el
 * Worker pueda etiquetarlo en la respuesta sin adivinar).
 */

/**
 * Llama a Grok y valida la respuesta contra el contrato.
 *
 * @param {Array<{role: string, content: string}>} messages
 * @param {Record<string, string|undefined>} env variables de entorno
 *   (GROK_API_KEY, GROK_API_URL, GROK_MODEL, GROK_TIMEOUT_MS,
 *   GROK_MAX_TOKENS).
 * @param {{fetch: typeof fetch}} deps dependencias inyectables.
 * @returns {Promise<{ok: true, text: string, model: string} | {ok: false, code: string}>}
 */
export async function callGrok(messages, env, deps) {

  const apiKey = env.GROK_API_KEY;
  if (typeof apiKey !== 'string' || apiKey.length === 0) {
    // Configuración incompleta del operador: error genérico,
    // sin revelar qué falta.
    return { ok: false, code: ERROR_CODES.INTERNAL_ERROR };
  }

  const apiUrl = env.GROK_API_URL || DEFAULT_API_URL;

  // Solo HTTPS hacia el proveedor del modelo.
  if (!apiUrl.startsWith('https://')) {
    return { ok: false, code: ERROR_CODES.INTERNAL_ERROR };
  }

  const timeoutMs = parseInt(env.GROK_TIMEOUT_MS, 10) > 0
    ? parseInt(env.GROK_TIMEOUT_MS, 10)
    : DEFAULT_TIMEOUT_MS;

  const maxTokens = parseInt(env.GROK_MAX_TOKENS, 10) > 0
    ? parseInt(env.GROK_MAX_TOKENS, 10)
    : DEFAULT_MAX_TOKENS;

  const model = env.GROK_MODEL || DEFAULT_MODEL;

  const body = JSON.stringify({
    model,
    messages,
    max_tokens: maxTokens
    // Sin herramientas, sin acciones, sin almacenamiento: el
    // modelo solo genera texto.
  });

  // Timeout con AbortController + setTimeout: equivalente en
  // Workers y en Node (AbortSignal.timeout usa un timer sin ref
  // que no mantiene vivo el event loop en las pruebas).
  const controller = new AbortController();
  const timer = setTimeout(
    () => controller.abort(
      new DOMException('Grok timeout', 'TimeoutError')
    ),
    timeoutMs
  );

  let response;
  try {
    response = await deps.fetch(apiUrl, {
      method: 'POST',
      headers: {
        'Authorization': 'Bearer ' + apiKey,
        'Content-Type': 'application/json'
      },
      body,
      signal: controller.signal
    });
  } catch (error) {
    // Timeout o fallo de conexión con Grok: sin detalles internos.
    if (
      error !== null &&
      typeof error === 'object' &&
      (error.name === 'TimeoutError' || error.name === 'AbortError')
    ) {
      return { ok: false, code: ERROR_CODES.UPSTREAM_TIMEOUT };
    }
    return { ok: false, code: ERROR_CODES.UPSTREAM_ERROR };
  } finally {
    clearTimeout(timer);
  }

  if (!response.ok) {
    // Error HTTP del proveedor: se responde genérico, sin
    // trasladar el estado ni el cuerpo de Grok.
    return { ok: false, code: ERROR_CODES.UPSTREAM_ERROR };
  }

  let payload;
  try {
    payload = await response.json();
  } catch {
    return { ok: false, code: ERROR_CODES.INVALID_RESPONSE };
  }

  const content = payload?.choices?.[0]?.message?.content;

  if (typeof content !== 'string') {
    return { ok: false, code: ERROR_CODES.INVALID_RESPONSE };
  }

  // Respuesta que incumple el contrato: se RECHAZA (nunca se
  // trunca ni se envía al usuario), igual que en la app.
  if (content.length > MAX_REPLY_LENGTH) {
    return { ok: false, code: ERROR_CODES.RESPONSE_TOO_LONG };
  }

  const text = content.trim();
  if (text.length === 0) {
    return { ok: false, code: ERROR_CODES.EMPTY_RESPONSE };
  }

  return { ok: true, text, model };
}
