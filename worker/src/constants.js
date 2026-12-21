/**
 * CAPRI ↔ GROK BRIDGE — LÍMITES DEL CONTRATO.
 *
 * Los tres primeros valores son ESPEJO EXACTO del contrato de la
 * Etapa 1 (app/src/main/java/com/capri/assistant/ai/CapriAiClient.kt).
 * Si algún día cambian en la app, deben cambiar aquí también.
 *
 * Los límites propios del servidor (abajo) son endurecimiento del
 * Worker: el contrato de la app no los define, pero la validación
 * de solicitudes exige "longitudes máximas de los campos". Una
 * solicitud que los supere se rechaza (400) y la app caerá a su
 * fallback local, sin riesgo.
 */

// ── Contrato Etapa 1 (no cambiar sin revisar la app) ─────────────

/** Longitud máxima del texto de una respuesta (AiResult.Success). */
export const MAX_REPLY_LENGTH = 4000;

/** Cantidad máxima de turnos del historial (AiRequest.history). */
export const MAX_HISTORY_TURNS = 10;

/** Longitud máxima del texto de cada turno del historial. */
export const MAX_TURN_LENGTH = 1000;

// ── Límites propios del servidor ─────────────────────────────────

/** Longitud máxima del mensaje actual. */
export const MAX_MESSAGE_LENGTH = 4000;

/** Longitud máxima del contexto autorizado. */
export const MAX_CONTEXT_LENGTH = 8192;

/**
 * Tamaño máximo del cuerpo HTTP de la solicitud, en bytes.
 * Techo de transporte por encima del peor caso legal
 * (mensaje + 10 turnos + contexto en UTF-8 con escapes).
 */
export const MAX_BODY_BYTES = 131072;

// ── Códigos de error del Worker (estables, para el cliente) ──────
//
// Cuerpo: { "error": "<código>" } y opcionalmente { "field": "..." }
// (nunca valores, credenciales ni detalles internos).
//
// Mapeo hacia AiResult (Etapa 1) implementado por el cliente
// Android (CapriHttpClient):
//   200 {"reply","model","origin":"grok"} → AiResult.Success(reply)
//       (origin distinto de "grok" → InvalidResponse: un fallback
//       jamás se presenta como motor externo)
//   504 upstream_timeout                → AiResult.Timeout
//   502 upstream_error                  → AiResult.NetworkError
//   502 invalid_response|empty_response
//       | response_too_long             → AiResult.InvalidResponse
//   4xx/429/500                         → AiResult.HttpError(código)
//   fallo de red app↔Worker             → AiResult.NetworkError
//   timeout app↔Worker                  → AiResult.Timeout
//
// AUTENTICACIÓN (Etapa 9.7): Play Integrity sustituye a
// APP_TOKEN/X-Capri-Token (eliminados). "unauthorized" (401) ahora
// significa que la verificación de integridad RECHAZÓ la solicitud
// (token ausente/manipulado/vencido, hash del cuerpo distinto,
// paquete distinto, aplicación no reconocida sin licencia o
// dispositivo sin integridad). "internal_error" (500) cubre la
// ausencia de credenciales OAuth (GOOGLE_SERVICE_ACCOUNT_JSON) o un
// error del intercambio OAuth: sin verificación no se acepta nada.

export const ERROR_CODES = Object.freeze({
  BAD_REQUEST: 'bad_request',
  METHOD_NOT_ALLOWED: 'method_not_allowed',
  UNAUTHORIZED: 'unauthorized',
  UNSUPPORTED_MEDIA_TYPE: 'unsupported_media_type',
  PAYLOAD_TOO_LARGE: 'payload_too_large',
  RATE_LIMITED: 'rate_limited',
  BUDGET_EXHAUSTED: 'budget_exhausted',
  UPSTREAM_TIMEOUT: 'upstream_timeout',
  UPSTREAM_ERROR: 'upstream_error',
  INVALID_RESPONSE: 'invalid_response',
  EMPTY_RESPONSE: 'empty_response',
  RESPONSE_TOO_LONG: 'response_too_long',
  INTERNAL_ERROR: 'internal_error'
});
