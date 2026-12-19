/**
 * Pruebas de validación de solicitudes (contrato Etapa 1).
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { validateRequest } from '../src/validation.js';
import {
  MAX_CONTEXT_LENGTH,
  MAX_HISTORY_TURNS,
  MAX_MESSAGE_LENGTH,
  MAX_TURN_LENGTH
} from '../src/constants.js';

test('solicitud válida completa se acepta', () => {

  const result = validateRequest(JSON.stringify({
    message: 'hola',
    history: [
      { author: 'USER', text: 'previo' },
      { author: 'CAPRI', text: 'respuesta previa' }
    ],
    context: 'IDENTIDAD: Capri'
  }));

  assert.equal(result.ok, true);
  assert.equal(result.value.message, 'hola');
  assert.equal(result.value.history.length, 2);
  assert.equal(result.value.history[0].author, 'USER');
  assert.equal(result.value.context, 'IDENTIDAD: Capri');
});

test('message y history/context opcionales ausentes usan valores por defecto', () => {

  const result = validateRequest(JSON.stringify({ message: 'solo mensaje' }));

  assert.equal(result.ok, true);
  assert.deepEqual(result.value.history, []);
  assert.equal(result.value.context, '');
});

test('campos desconocidos se ignoran (tolerancia de contrato)', () => {

  const result = validateRequest(JSON.stringify({
    message: 'hola',
    campoFuturo: 123
  }));

  assert.equal(result.ok, true);
});

test('JSON malformado se rechaza', () => {
  assert.equal(validateRequest('{no es json').ok, false);
  assert.equal(validateRequest('[]').ok, false);
  assert.equal(validateRequest('null').ok, false);
  assert.equal(validateRequest('"texto"').ok, false);
});

test('message requerido: ausente, no string o vacío se rechazan', () => {

  const sinMessage = validateRequest(JSON.stringify({}));
  assert.equal(sinMessage.ok, false);
  assert.equal(sinMessage.field, 'message');

  const numerico = validateRequest(JSON.stringify({ message: 42 }));
  assert.equal(numerico.ok, false);
  assert.equal(numerico.field, 'message');

  const vacio = validateRequest(JSON.stringify({ message: '   ' }));
  assert.equal(vacio.ok, false);
  assert.equal(vacio.field, 'message');
});

test(`message acepta hasta ${MAX_MESSAGE_LENGTH} y rechaza más`, () => {

  const exacto = validateRequest(JSON.stringify({
    message: 'x'.repeat(MAX_MESSAGE_LENGTH)
  }));
  assert.equal(exacto.ok, true);

  const largo = validateRequest(JSON.stringify({
    message: 'x'.repeat(MAX_MESSAGE_LENGTH + 1)
  }));
  assert.equal(largo.ok, false);
  assert.equal(largo.field, 'message');
});

test(`history acepta hasta ${MAX_HISTORY_TURNS} turnos y rechaza más`, () => {

  const turnos = (n) =>
    Array.from({ length: n }, (_, i) => ({ author: 'USER', text: 't' + i }));

  const exacto = validateRequest(JSON.stringify({
    message: 'hola',
    history: turnos(MAX_HISTORY_TURNS)
  }));
  assert.equal(exacto.ok, true);

  const excesivo = validateRequest(JSON.stringify({
    message: 'hola',
    history: turnos(MAX_HISTORY_TURNS + 1)
  }));
  assert.equal(excesivo.ok, false);
  assert.equal(excesivo.field, 'history');
});

test('history rechaza turnos malformados', () => {

  const casos = [
    { message: 'hola', history: 'no-es-lista' },
    { message: 'hola', history: [null] },
    { message: 'hola', history: [{ author: 'GROK', text: 'x' }] },
    { message: 'hola', history: [{ author: 'USER', text: 7 }] },
    { message: 'hola', history: [{ author: 'USER', text: '  ' }] },
    { message: 'hola', history: [{ author: 'USER' }] }
  ];

  for (const caso of casos) {
    const result = validateRequest(JSON.stringify(caso));
    assert.equal(result.ok, false);
    assert.equal(result.field, 'history');
  }
});

test(`history acepta turnos de ${MAX_TURN_LENGTH} y rechaza más`, () => {

  const exacto = validateRequest(JSON.stringify({
    message: 'hola',
    history: [{ author: 'CAPRI', text: 'x'.repeat(MAX_TURN_LENGTH) }]
  }));
  assert.equal(exacto.ok, true);

  const largo = validateRequest(JSON.stringify({
    message: 'hola',
    history: [{ author: 'CAPRI', text: 'x'.repeat(MAX_TURN_LENGTH + 1) }]
  }));
  assert.equal(largo.ok, false);
  assert.equal(largo.field, 'history');
});

test(`context acepta hasta ${MAX_CONTEXT_LENGTH} y rechaza más o tipos raros`, () => {

  const exacto = validateRequest(JSON.stringify({
    message: 'hola',
    context: 'x'.repeat(MAX_CONTEXT_LENGTH)
  }));
  assert.equal(exacto.ok, true);

  const largo = validateRequest(JSON.stringify({
    message: 'hola',
    context: 'x'.repeat(MAX_CONTEXT_LENGTH + 1)
  }));
  assert.equal(largo.ok, false);
  assert.equal(largo.field, 'context');

  const objeto = validateRequest(JSON.stringify({
    message: 'hola',
    context: { a: 1 }
  }));
  assert.equal(objeto.ok, false);
  assert.equal(objeto.field, 'context');
});
