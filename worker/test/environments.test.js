/**
 * ETAPA 9.6 — AISLAMIENTO DE ENTORNOS DEL WORKER (dev / production).
 *
 * Comprueba que las configuraciones Wrangler de DEV y PRODUCTION son
 * independientes entre sí, que declaran sus nombres correctos, que no
 * hay secretos versionados y que la ausencia de credenciales sigue
 * provocando un fallo cerrado (fail-closed).
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { handleRequest } from '../src/worker.js';

const aqui = path.dirname(fileURLToPath(import.meta.url));
const leer = (archivo) =>
  readFileSync(path.join(aqui, '..', archivo), 'utf8');

const dev = leer('wrangler.dev.toml');
const prod = leer('wrangler.prod.toml');

const nombreDe = (texto) => {
  const coincidencia = /^name\s*=\s*"([^"]+)"/m.exec(texto);
  return coincidencia === null ? null : coincidencia[1];
};

const VAR_KEYS = [
  'GROK_API_URL',
  'GROK_MODEL',
  'GROK_TIMEOUT_MS',
  'GROK_MAX_TOKENS',
  'DAILY_REQUEST_BUDGET',
  'ALLOWED_ORIGINS',
  'ALLOW_PERSONAL_CONTEXT'
];

// ---------------------------------------------------------------
// Nombres de Worker
// ---------------------------------------------------------------

test('el worker dev se llama capri-grok-bridge-dev', () => {
  assert.equal(nombreDe(dev), 'capri-grok-bridge-dev');
});

test('el worker production se llama capri-grok-bridge-prod', () => {
  assert.equal(nombreDe(prod), 'capri-grok-bridge-prod');
});

// ---------------------------------------------------------------
// Independencia de configuraciones
// ---------------------------------------------------------------

test('las configuraciones son independientes y completas', () => {
  // Cada entorno declara TODAS sus variables: ninguna se hereda.
  for (const clave of VAR_KEYS) {
    assert.ok(
      new RegExp(`^${clave}\\s*=`, 'm').test(dev),
      `dev no declara ${clave}`
    );
    assert.ok(
      new RegExp(`^${clave}\\s*=`, 'm').test(prod),
      `production no declara ${clave}`
    );
  }
  // Los archivos son distintos (configuraciones propias).
  assert.notEqual(dev.trim(), prod.trim());
});

test('ningun entorno hereda el nombre ni la configuracion del otro', () => {
  // Sin secciones [env.*] de Wrangler (herencia) ni includes.
  assert.ok(!/^\[env\./m.test(dev), 'dev usa herencia [env.*]');
  assert.ok(!/^\[env\./m.test(prod), 'production usa herencia [env.*]');
  assert.ok(!/^include\s*=/m.test(dev));
  assert.ok(!/^include\s*=/m.test(prod));

  // Ningún archivo declara el nombre del otro entorno.
  assert.ok(!dev.includes('capri-grok-bridge-prod'));
  assert.ok(!prod.includes('capri-grok-bridge-dev'));

  // No existe un wrangler.toml compartido que pudiera usarse por error.
  assert.ok(
    !existsSync(path.join(aqui, '..', 'wrangler.toml')),
    'existe un wrangler.toml compartido'
  );
});

// ---------------------------------------------------------------
// Secretos fuera del repositorio
// ---------------------------------------------------------------

test('no hay secretos reales en los archivos versionados', () => {
  const fuentes = [dev, prod, leer('package.json')];
  for (const texto of fuentes) {
    // Ninguna asignación de las credenciales en configuración.
    assert.ok(
      !/^\s*(GROK_API_KEY|APP_TOKEN)\s*=\s*"[^"]+"/m.test(texto),
      'las credenciales aparecen asignadas en un archivo versionado'
    );
    // Sin patrones con aspecto de credencial válida.
    assert.ok(!/sk-[A-Za-z0-9_-]{16,}/.test(texto), 'parecido a clave de API');
    assert.ok(!/Bearer\s+[A-Za-z0-9._-]{16,}/.test(texto), 'parecido a token');
    assert.ok(!/[A-Fa-f0-9]{32,}/.test(texto), 'parecido a secreto hex');
  }
});

// ---------------------------------------------------------------
// Fallo cerrado sin credenciales
// ---------------------------------------------------------------

const solicitar = (env) =>
  handleRequest(
    new Request('https://capri.test/', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{"message":"hola"}'
    }),
    env
  );

test('sin APP_TOKEN configurado el worker falla de forma cerrada', async () => {
  const respuesta = await solicitar({});
  assert.equal(respuesta.status, 500);
  const cuerpo = await respuesta.json();
  assert.equal(cuerpo.error, 'internal_error');
});

test('sin token valido en la solicitud el worker responde 401', async () => {
  const respuesta = await handleRequest(
    new Request('https://capri.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Capri-Token': 'no-es-el-token'
      },
      body: '{"message":"hola"}'
    }),
    { APP_TOKEN: 'token-de-prueba-del-test' }
  );
  assert.equal(respuesta.status, 401);
});

test('sin GROK_API_KEY el worker falla de forma cerrada tras autenticar', async () => {
  const respuesta = await handleRequest(
    new Request('https://capri.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Capri-Token': 'token-de-prueba-del-test'
      },
      body: '{"message":"hola"}'
    }),
    { APP_TOKEN: 'token-de-prueba-del-test' } // sin GROK_API_KEY
  );
  assert.equal(respuesta.status, 500);
  const cuerpo = await respuesta.json();
  assert.equal(cuerpo.error, 'internal_error');
});
