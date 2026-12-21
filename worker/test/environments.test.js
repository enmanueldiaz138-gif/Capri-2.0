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
import { readFileSync, existsSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { handleRequest } from '../src/worker.js';
import {
  conGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT_JSON,
  AHORA_FIJO,
  sha256Base64Url
} from '../test-support/integrity-helpers.mjs';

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

// ALCANCE EXPLÍCITO: esta prueba NO inspecciona el repositorio
// completo. Inspecciona los archivos versionados pertinentes del
// Worker y sus configuraciones: los dos TOML de entorno, el
// manifiesto npm y el código fuente (src/). Los archivos de PRUEBA
// contienen valores falsos deliberados (tokens de prueba) y no
// forman parte del escaneo. Ninguna comprobación marca hashes,
// ejemplos ni valores de prueba legítimos como secretos, y si una
// falla, el mensaje indica solo la regla infringida y el archivo:
// nunca muestra ni registra el contenido sospechoso. Todo es local;
// no se accede a ninguna credencial real.
const CONFIGS = ['wrangler.dev.toml', 'wrangler.prod.toml'];
const FUENTES_PERTINENTES = [
  ...CONFIGS,
  'package.json',
  ...readdirSync(path.join(aqui, '..', 'src'))
    .filter((f) => f.endsWith('.js'))
    .map((f) => `src/${f}`)
];

test('los archivos versionados pertinentes del worker no contienen secretos', () => {
  // Regla 1: ninguna configuración asigna las credenciales. Los
  // secretos solo existen como secretos del Worker (wrangler secret
  // put), jamás en archivos versionados.
  for (const archivo of CONFIGS) {
    const texto = leer(archivo);
    assert.ok(
      !/^\s*(GROK_API_KEY|GOOGLE_SERVICE_ACCOUNT_JSON)\s*=/m.test(texto),
      `regla 1 (credencial asignada) infringida en ${archivo}`
    );
  }

  // Regla 2 y 3: ningún archivo pertinente contiene valores con
  // aspecto de credencial real. Se evitan falsos positivos: no se
  // buscan hashes ni valores genéricos; solo patrones de credencial
  // de proveedor (claves "sk-…") y tokens literales tras "Bearer ".
  // El uso legítimo de src/grok.js ('Bearer ' + apiKey) no casan
  // porque no hay ningún token literal.
  for (const archivo of FUENTES_PERTINENTES) {
    const texto = leer(archivo);
    assert.ok(
      !/sk-[A-Za-z0-9_-]{16,}/.test(texto),
      `regla 2 (clave de proveedor) infringida en ${archivo}`
    );
    assert.ok(
      !/Bearer\s+[A-Za-z0-9._-]{16,}/.test(texto),
      `regla 3 (token literal) infringida en ${archivo}`
    );
  }
});

// ---------------------------------------------------------------
// Fallo cerrado sin credenciales (Etapa 9.7: Play Integrity)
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

test('sin GOOGLE_SERVICE_ACCOUNT_JSON configurado el worker falla de forma cerrada', async () => {
  const respuesta = await solicitar({});
  assert.equal(respuesta.status, 500);
  const cuerpo = await respuesta.json();
  assert.equal(cuerpo.error, 'internal_error');
});

test('sin token de integridad en la solicitud el worker responde 401', async () => {
  const cuerpo = '{"message":"hola"}';
  const hash = await sha256Base64Url(cuerpo);
  // Google rechaza el token basura (dependencia simulada inyectada).
  const respuesta = await handleRequest(
    new Request('https://capri.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Capri-Integrity-Token': 'no-es-un-token-valido'
      },
      body: cuerpo
    }),
    { GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON },
    {
      fetch: conGoogleSimulado(
        async () => new Response('no debe llegar aquí', { status: 500 }),
        {
          payload: payloadValido({ requestDetails: { requestHash: hash } }),
          decodeStatus: 401
        }
      ),
      now: () => AHORA_FIJO
    }
  );
  assert.equal(respuesta.status, 401);
});

test('sin GROK_API_KEY el worker falla de forma cerrada tras verificar la integridad', async () => {
  const cuerpo = '{"message":"hola"}';
  const hash = await sha256Base64Url(cuerpo);
  const respuesta = await handleRequest(
    new Request('https://capri.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: cuerpo
    }),
    { GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON }, // sin GROK_API_KEY
    {
      fetch: conGoogleSimulado(
        async () => new Response('no debe llegar aquí', { status: 500 }),
        { payload: payloadValido({ requestDetails: { requestHash: hash } }) }
      ),
      now: () => AHORA_FIJO
    }
  );
  assert.equal(respuesta.status, 500);
  const respuestaJson = await respuesta.json();
  assert.equal(respuestaJson.error, 'internal_error');
});
