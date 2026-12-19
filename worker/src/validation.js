/**
 * CAPRI ↔ GROK BRIDGE — VALIDACIÓN DE SOLICITUDES.
 *
 * Toda solicitud debe cumplir el contrato de la Etapa 1
 * (AiRequest). Lo que no cumple, se rechaza: el Worker no acepta
 * solicitudes fuera de contrato.
 *
 * Campos desconocidos se IGNORAN (tolerancia hacia futuras
 * extensiones); los campos del contrato se validan de forma
 * estricta en tipo y longitud.
 */

import {
  MAX_CONTEXT_LENGTH,
  MAX_HISTORY_TURNS,
  MAX_MESSAGE_LENGTH,
  MAX_TURN_LENGTH
} from './constants.js';

const VALID_AUTHORS = new Set(['USER', 'CAPRI']);

/**
 * Valida el cuerpo JSON de la solicitud contra el contrato.
 *
 * @param {string} rawText cuerpo de la solicitud ya leído.
 * @returns {{ok: true, value: {message: string, history: Array<{author: string, text: string}>, context: string}}
 *          | {ok: false, field?: string}}
 */
export function validateRequest(rawText) {

  let body;
  try {
    body = JSON.parse(rawText);
  } catch {
    return { ok: false, field: 'body' };
  }

  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    return { ok: false, field: 'body' };
  }

  // ── message: requerido, string no vacío, acotado ──────────────
  const { message, history, context } = body;

  if (typeof message !== 'string') {
    return { ok: false, field: 'message' };
  }
  if (message.trim().length === 0) {
    return { ok: false, field: 'message' };
  }
  if (message.length > MAX_MESSAGE_LENGTH) {
    return { ok: false, field: 'message' };
  }

  // ── history: opcional, lista acotada de turnos válidos ────────
  let parsedHistory = [];

  if (history !== undefined && history !== null) {

    if (!Array.isArray(history)) {
      return { ok: false, field: 'history' };
    }
    if (history.length > MAX_HISTORY_TURNS) {
      return { ok: false, field: 'history' };
    }

    for (const turn of history) {

      if (turn === null || typeof turn !== 'object' || Array.isArray(turn)) {
        return { ok: false, field: 'history' };
      }
      if (typeof turn.author !== 'string' || !VALID_AUTHORS.has(turn.author)) {
        return { ok: false, field: 'history' };
      }
      if (typeof turn.text !== 'string') {
        return { ok: false, field: 'history' };
      }
      if (turn.text.trim().length === 0) {
        return { ok: false, field: 'history' };
      }
      if (turn.text.length > MAX_TURN_LENGTH) {
        return { ok: false, field: 'history' };
      }

      parsedHistory.push({ author: turn.author, text: turn.text });
    }
  }

  // ── context: opcional, string acotado ─────────────────────────
  let parsedContext = '';

  if (context !== undefined && context !== null) {
    if (typeof context !== 'string') {
      return { ok: false, field: 'context' };
    }
    if (context.length > MAX_CONTEXT_LENGTH) {
      return { ok: false, field: 'context' };
    }
    parsedContext = context;
  }

  return {
    ok: true,
    value: {
      message,
      history: parsedHistory,
      context: parsedContext
    }
  };
}
