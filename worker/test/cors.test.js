/**
 * PRUEBAS DE CORS (Etapa 9.7, corrección de inconsistencia).
 *
 * El Worker recibe la cabecera personalizada
 * `X-Capri-Integrity-Token`; la configuración CORS debe permitirla
 * junto a `Content-Type`, y el preflight OPTIONS debe responder
 * correctamente cuando el origen está autorizado. El CORS jamás
 * debilita la autenticación: el POST real sigue exigiendo la
 * verificación de Play Integrity completa.
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { handleRequest } from '../src/worker.js';
import {
  conGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT_JSON,
  AHORA_FIJO,
  sha256Base64Url
} from '../test-support/integrity-helpers.mjs';

const ENV = {
  GROK_API_KEY: 'clave-de-prueba-no-real',
  GROK_API_URL: 'https://api.x.ai/v1/chat/completions',
  GROK_MODEL: 'grok-4.7',
  GROK_TIMEOUT_MS: '5000',
  GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON,
  ALLOW_PERSONAL_CONTEXT: 'false',
  ALLOWED_ORIGINS: 'https://autorizado.test'
};

function fakeGrok(content = 'ok') {
  return async () => new Response(JSON.stringify({
    choices: [{ index: 0, message: { role: 'assistant', content } }]
  }), { status: 200 });
}

function opciones(origin = 'https://autorizado.test') {
  return new Request('https://capri-bridge.test/', {
    method: 'OPTIONS',
    headers: {
      'Origin': origin,
      'Access-Control-Request-Method': 'POST',
      'Access-Control-Request-Headers': 'content-type,x-capri-integrity-token'
    }
  });
}

test('CORS: Allow-Headers permite Content-Type y X-Capri-Integrity-Token', async () => {
  const cuerpo = JSON.stringify({ message: 'hola' });
  const hash = await sha256Base64Url(cuerpo);
  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Origin': 'https://autorizado.test',
      'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: cuerpo
  });

  const r = await handleRequest(request, ENV, {
    fetch: conGoogleSimulado(fakeGrok('hola'), {
      payload: payloadValido({ requestDetails: { requestHash: hash } })
    }),
    now: () => AHORA_FIJO
  });

  assert.equal(r.status, 200);
  const allow = r.headers.get('Access-Control-Allow-Headers');
  assert.ok(allow.includes('Content-Type'));
  assert.ok(
    allow.includes('X-Capri-Integrity-Token'),
    `Allow-Headers debe incluir X-Capri-Integrity-Token: ${allow}`
  );
  assert.equal(r.headers.get('Access-Control-Allow-Origin'), 'https://autorizado.test');
});

test('CORS: el preflight OPTIONS con origen autorizado permite el encabezado de integridad', async () => {
  const r = await handleRequest(opciones(), ENV, {});

  // Preflight correcto: 204, origen exacto, método POST y las dos
  // cabeceras permitidas (Content-Type y X-Capri-Integrity-Token).
  assert.equal(r.status, 204);
  assert.equal(r.headers.get('Access-Control-Allow-Origin'), 'https://autorizado.test');
  assert.equal(r.headers.get('Access-Control-Allow-Methods'), 'POST');
  const allow = r.headers.get('Access-Control-Allow-Headers');
  assert.ok(allow.includes('Content-Type'));
  assert.ok(allow.includes('X-Capri-Integrity-Token'));
  assert.equal(r.headers.get('Vary'), 'Origin');
});

test('CORS: el preflight no exige ni valida token de integridad', async () => {
  // El preflight de navegador nunca lleva cabeceras de
  // autenticación: responde 204 sin token alguno…
  const sinToken = await handleRequest(opciones(), ENV, {});
  assert.equal(sinToken.status, 204);

  // …y un token basura tampoco lo convierte en otra cosa (la
  // verificación real ocurre SOLO en el POST).
  const conBasura = await handleRequest(new Request('https://capri-bridge.test/', {
    method: 'OPTIONS',
    headers: {
      'Origin': 'https://autorizado.test',
      'Access-Control-Request-Method': 'POST',
      'X-Capri-Integrity-Token': 'basura'
    }
  }), ENV, {});
  assert.equal(conBasura.status, 204);
});

test('CORS: sin origen autorizado no hay cabeceras CORS ni preflight', async () => {
  // Origen no listado → sin Allow-Origin (y sin preflight 204).
  const noListado = await handleRequest(opciones('https://otro.test'), ENV, {});
  assert.equal(noListado.status, 405);
  assert.equal(noListado.headers.get('Access-Control-Allow-Origin'), null);

  // Sin ALLOWED_ORIGINS (configuración por defecto: app nativa),
  // OPTIONS sigue rechazándose con 405 y sin cabeceras CORS.
  const sinConfig = { ...ENV };
  delete sinConfig.ALLOWED_ORIGINS;
  const porDefecto = await handleRequest(opciones(), sinConfig, {});
  assert.equal(porDefecto.status, 405);
  assert.equal(porDefecto.headers.get('Access-Control-Allow-Origin'), null);
});

test('CORS: el preflight jamás refleja orígenes no autorizados ni usa comodines', async () => {
  const r = await handleRequest(opciones('https://falso.test'), ENV, {});
  const texto = await r.text();
  assert.ok(!texto.includes('*'));
  assert.equal(r.headers.get('Access-Control-Allow-Origin'), null);
});

test('CORS: habilitado, el POST sigue exigiendo la verificación de integridad (fail-closed)', async () => {
  // Sin token: 401 aunque el origen sea autorizado. El CORS no
  // sustituye a la autenticación.
  const cuerpo = JSON.stringify({ message: 'hola' });
  const sinToken = await handleRequest(new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Origin': 'https://autorizado.test'
    },
    body: cuerpo
  }), ENV, { fetch: fakeGrok(), now: () => AHORA_FIJO });
  assert.equal(sinToken.status, 401);
  assert.equal((await sinToken.json()).error, 'unauthorized');

  // Con token rechazado por Google: 401 igualmente.
  const hash = await sha256Base64Url(cuerpo);
  const rechazado = await handleRequest(new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Origin': 'https://autorizado.test',
      'X-Capri-Integrity-Token': 'token-manipulado'
    },
    body: cuerpo
  }), ENV, {
    fetch: conGoogleSimulado(fakeGrok(), {
      payload: payloadValido({ requestDetails: { requestHash: hash } }),
      decodeStatus: 401
    }),
    now: () => AHORA_FIJO
  });
  assert.equal(rechazado.status, 401);
});
