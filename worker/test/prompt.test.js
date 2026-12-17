/**
 * Pruebas de construcción del prompt y del filtro de privacidad.
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  ENGINE_PREAMBLE,
  buildMessages,
  filterContext
} from '../src/prompt.js';

const CONTEXTO_CON_DATOS_PERSONALES = [
  'IDENTIDAD: Capri',
  'RASGOS: curiosa; directa',
  'INTERESES ACTIVOS: música: rock',
  'EXPERIENCIAS CONFIRMADAS: consulta médica',
  'APRENDIZAJES DEL USUARIO [HYPOTHESIS]: le gusta el jazz',
  'LÍMITES: no afirmes tener conciencia humana'
].join('\n');

test('por defecto el contexto personal NO se envía (M-3 sin resolver)', () => {

  const filtrado = filterContext(CONTEXTO_CON_DATOS_PERSONALES, false);

  assert.ok(!filtrado.includes('INTERESES ACTIVOS'));
  assert.ok(!filtrado.includes('EXPERIENCIAS CONFIRMADAS'));
  assert.ok(!filtrado.includes('APRENDIZAJES DEL USUARIO'));

  // La identidad, rasgos y límites de Capri sí viajan.
  assert.ok(filtrado.includes('IDENTIDAD: Capri'));
  assert.ok(filtrado.includes('RASGOS: curiosa; directa'));
  assert.ok(filtrado.includes('LÍMITES:'));
});

test('solo con consentimiento explícito viaja el contexto personal', () => {

  const filtrado = filterContext(CONTEXTO_CON_DATOS_PERSONALES, true);

  assert.ok(filtrado.includes('INTERESES ACTIVOS: música: rock'));
  assert.ok(filtrado.includes('APRENDIZAJES DEL USUARIO'));
});

test('buildMessages separa sistema, historial y mensaje actual', () => {

  const messages = buildMessages({
    message: 'actual',
    history: [
      { author: 'USER', text: 'turno uno' },
      { author: 'CAPRI', text: 'respuesta uno' }
    ],
    context: 'IDENTIDAD: Capri'
  }, { allowPersonalContext: false });

  // system (preámbulo + contexto) + 2 de historial + actual.
  assert.equal(messages.length, 4);
  assert.equal(messages[0].role, 'system');
  assert.ok(messages[0].content.startsWith(ENGINE_PREAMBLE));
  assert.ok(messages[0].content.includes('IDENTIDAD: Capri'));

  // Historial en orden cronológico, roles del contrato.
  assert.deepEqual(
    messages.slice(1, 3).map((m) => [m.role, m.content]),
    [
      ['user', 'turno uno'],
      ['assistant', 'respuesta uno']
    ]
  );

  // El mensaje actual va el último, como user.
  assert.deepEqual(messages[3], { role: 'user', content: 'actual' });
});

test('sin contexto el sistema es solo el preámbulo del motor', () => {

  const messages = buildMessages(
    { message: 'hola', history: [], context: '' },
    {}
  );

  // system (solo preámbulo) + el mensaje actual.
  assert.equal(messages.length, 2);
  assert.equal(messages[0].content, ENGINE_PREAMBLE);
  assert.deepEqual(messages[1], { role: 'user', content: 'hola' });
});

test('el preámbulo no define personalidad: delega en la app', () => {

  assert.ok(ENGINE_PREAMBLE.includes(
    'La identidad, el tono y el estilo los define el contexto'
  ));
  assert.ok(ENGINE_PREAMBLE.includes('ÚNICAMENTE el texto'));
  assert.ok(ENGINE_PREAMBLE.includes('No ejecutas acciones'));
});
