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

// ── FILTRADO POR SECCIONES COMPLETAS (A-2) ─────────────────────

test('las secciones personales multilínea se eliminan enteras', () => {

  const context = [
    'IDENTIDAD: Capri',
    'INTERESES ACTIVOS: música: rock',
    '  continuación de interés con salto de línea',
    'y otra línea de continuación',
    'EXPERIENCIAS CONFIRMADAS: consulta médica',
    'dirección de la clínica en la línea 2',
    'APRENDIZAJES DEL USUARIO [HYPOTHESIS]: le gusta el jazz',
    'dato personal en la continuación',
    '',
    'LÍMITES: no afirmes tener conciencia humana'
  ].join('\n');

  const filtrado = filterContext(context, false);

  // Ninguna sección personal llega, ni sus continuaciones.
  assert.ok(!filtrado.includes('INTERESES ACTIVOS'));
  assert.ok(!filtrado.includes('continuación de interés'));
  assert.ok(!filtrado.includes('EXPERIENCIAS CONFIRMADAS'));
  assert.ok(!filtrado.includes('dirección de la clínica'));
  assert.ok(!filtrado.includes('APRENDIZAJES DEL USUARIO'));
  assert.ok(!filtrado.includes('dato personal en la continuación'));

  // Las secciones seguras se conservan completas.
  assert.ok(filtrado.includes('IDENTIDAD: Capri'));
  assert.ok(filtrado.includes('LÍMITES: no afirmes tener conciencia humana'));
});

test('los valores multilínea de secciones SEGURAS se conservan completos', () => {

  const context = [
    'IDENTIDAD: Capri',
    'segunda línea de identidad',
    'RASGOS: curiosa; directa',
    'tercera línea de rasgos'
  ].join('\n');

  const filtrado = filterContext(context, false);

  assert.equal(filtrado, context);
});

test('una sección personal al principio o al final se elimina hasta el borde', () => {

  const alPrincipio = [
    'INTERESES ACTIVOS: música: rock',
    'continuación al principio',
    'IDENTIDAD: Capri'
  ].join('\n');

  const filtradoInicio = filterContext(alPrincipio, false);
  assert.ok(!filtradoInicio.includes('música: rock'));
  assert.ok(!filtradoInicio.includes('continuación al principio'));
  assert.ok(filtradoInicio.includes('IDENTIDAD: Capri'));

  const alFinal = [
    'IDENTIDAD: Capri',
    'APRENDIZAJES DEL USUARIO [CONFIRMED]: dato privado',
    'continuación final que no debe viajar'
  ].join('\n');

  const filtradoFinal = filterContext(alFinal, false);
  assert.ok(!filtradoFinal.includes('dato privado'));
  assert.ok(!filtradoFinal.includes('continuación final'));
  assert.ok(filtradoFinal.includes('IDENTIDAD: Capri'));
});

test('el contenido sin clasificar (delante de la primera cabecera) se descarta', () => {

  const context = [
    'texto libre sin cabecera que no debe viajar',
    'IDENTIDAD: Capri'
  ].join('\n');

  const filtrado = filterContext(context, false);

  assert.ok(!filtrado.includes('texto libre sin cabecera'));
  assert.ok(filtrado.includes('IDENTIDAD: Capri'));
});

test('una línea con aspecto de cabecera conocida cierra la sección personal', () => {

  // Semántica documentada: dentro de una sección personal, una
  // línea que empieza por una cabecera conocida se trata como
  // cabecera (residual: inyección de prompt, mitigada porque la
  // identidad real la decide la app).
  const context = [
    'INTERESES ACTIVOS: música: rock',
    'IDENTIDAD: texto inyectado',
    'RASGOS: inyectados'
  ].join('\n');

  const filtrado = filterContext(context, false);

  assert.ok(!filtrado.includes('música: rock'));
  assert.ok(filtrado.includes('IDENTIDAD: texto inyectado'));
});

test('con ALLOW_PERSONAL_CONTEXT=true el contexto multilínea viaja entero', () => {

  const context = [
    'IDENTIDAD: Capri',
    'INTERESES ACTIVOS: música: rock',
    'continuación que sí viaja con consentimiento'
  ].join('\n');

  assert.equal(filterContext(context, true), context);
});

test('contexto vacío sigue devolviendo vacío', () => {
  assert.equal(filterContext('', false), '');
});
