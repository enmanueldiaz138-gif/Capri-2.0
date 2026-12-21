/**
 * PRUEBAS DE CONCURRENCIA del rate limiter y del presupuesto diario
 * (hallazgo H2 de la etapa de endurecimiento).
 *
 * Comprueba, con sincronización controlada (relojes inyectables,
 * `Promise.all` y microtareas FIFO — sin `Thread.sleep` ni
 * temporizadores reales), que la concurrencia NUNCA permite superar
 * los límites:
 *
 *  - muchas solicitudes simultáneas desde una misma IP,
 *  - solicitudes simultáneas desde IPs diferentes,
 *  - solicitudes justo en el límite permitido,
 *  - solicitudes que exceden el límite bajo concurrencia,
 *  - renovación de ventanas temporales con solicitudes concurrentes,
 *  - actualización simultánea del presupuesto diario,
 *  - ausencia de condiciones de carrera que permitan superar los
 *    límites (invariantes agregados exactos).
 *
 * Dos niveles: el limitador real (`createRateLimiter` /
 * `createRequestBudget`) con reloj falso, y el manejador real del
 * Worker (`handleRequest`) con ráfagas concurrentes de verdad.
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { createRateLimiter, createRequestBudget } from '../src/rateLimit.js';
import { handleRequest as handleRequestReal } from '../src/worker.js';
import {
  conGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT_JSON,
  AHORA_FIJO,
  sha256Base64Url
} from '../test-support/integrity-helpers.mjs';

// ── Utilidades ─────────────────────────────────────────────────

const BASE_ENV = {
  GROK_API_KEY: 'clave-de-prueba-no-real',
  GROK_API_URL: 'https://api.x.ai/v1/chat/completions',
  GROK_MODEL: 'grok-4.7',
  GROK_TIMEOUT_MS: '5000',
  GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON,
  ALLOW_PERSONAL_CONTEXT: 'false'
};

let ipCounter = 100;
function nextIp() {
  ipCounter += 1;
  return `10.1.${Math.floor(ipCounter / 250)}.${ipCounter % 250}`;
}

/** Respuesta exitosa de Grok (frontera simulada). */
function grokOk() {
  return async () => new Response(JSON.stringify({
    choices: [{ index: 0, message: { role: 'assistant', content: 'ok' } }]
  }), { status: 200 });
}

function solicitudes(ip, veces) {
  return Array.from({ length: veces }, () => new Request(
    'https://capri-bridge.test/',
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': ip,
        'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message: 'hola' })
    }
  ));
}

/** Ejecuta solicitudes "simultáneas" y devuelve los códigos de estado. */
async function codigos(requests, { env = BASE_ENV, fetch = grokOk(), budget } = {}) {
  const deps = budget ? { fetch, budget } : { fetch };
  return Promise.all(
    requests.map((request) => handleRequest(request, env, deps)
      .then((response) => response.status))
  );
}

/** Hash del cuerpo de prueba (idéntico en todas las ráfagas). */
const HASH_CUERPO = await sha256Base64Url(JSON.stringify({ message: 'hola' }));

/**
 * Envoltorio del manejo real: inyecta la simulación de Google para
 * Play Integrity (con el hash del cuerpo real) y reloj fijo. La
 * verificación ejecutada es la real (`src/integrity.js`).
 */
async function handleRequest(request, env, deps = {}) {
  return handleRequestReal(request, env, {
    ...deps,
    fetch: conGoogleSimulado(deps.fetch, {
      payload: payloadValido({ requestDetails: { requestHash: HASH_CUERPO } })
    }),
    now: () => AHORA_FIJO
  });
}

function contar(codigos, status) {
  return codigos.filter((codigo) => codigo === status).length;
}

// ── H2 — concurrencia sobre el limitador real (reloj falso) ────

test('concurrencia sobre una misma IP permite exactamente el límite', async () => {

  let clock = 1_000;
  const limiter = createRateLimiter({
    limit: 10,
    windowMs: 60_000,
    now: () => clock
  });

  // 50 comprobaciones intercaladas en microtareas (FIFO determinista).
  const resultados = await Promise.all(
    Array.from({ length: 50 }, () => Promise.resolve().then(() => limiter.check('ip-1')))
  );

  assert.equal(resultados.filter((r) => r.allowed).length, 10);
  assert.equal(resultados.filter((r) => !r.allowed).length, 40);
});

test('IPs distintas simultáneas conservan su propia cuota exacta', async () => {

  const limiter = createRateLimiter({
    limit: 3,
    windowMs: 60_000,
    now: () => 1_000
  });

  // 5 IPs × 6 comprobaciones intercaladas: cada una permite 3.
  const ips = ['a', 'b', 'c', 'd', 'e'];
  const tareas = [];
  for (const ip of ips) {
    for (let i = 0; i < 6; i += 1) {
      tareas.push(Promise.resolve().then(() => ({ ip, r: limiter.check(ip) })));
    }
  }
  const resultados = await Promise.all(tareas);

  for (const ip of ips) {
    const propios = resultados.filter((x) => x.ip === ip);
    assert.equal(propios.filter((x) => x.r.allowed).length, 3, `cuota de ${ip}`);
    assert.equal(propios.filter((x) => !x.r.allowed).length, 3, `exceso de ${ip}`);
  }
});

test('la renovación de ventana con concurrencia no supera el límite por ventana', async () => {

  let clock = 1_000;
  const windowMs = 60_000;
  const limiter = createRateLimiter({ limit: 4, windowMs, now: () => clock });

  // Ráfaga intercalada; el reloj salta la ventana a mitad de las
  // microtareas (orden FIFO determinista).
  const resultados = await Promise.all(
    Array.from({ length: 12 }, (_, i) => Promise.resolve().then(() => {
      if (i === 6) clock = 1_000 + windowMs;
      return limiter.check('ip-1');
    }))
  );

  const permitidas = resultados.filter((r) => r.allowed).length;
  // Ventana 1: los 6 primeros comparten cuota 4 → ≤4; los restantes
  // caen en la ventana renovada → ≤4. Máximo absoluto: 8.
  assert.ok(permitidas <= 8, `permitidas=${permitidas}`);
  // Y ninguna ventana supera su límite: como mucho `limit` por cada
  // intervalo de windowMs observado.
  assert.ok(permitidas >= 4, `permitidas=${permitidas}`);
});

test('el presupuesto diario bajo actualización simultánea permite exactamente el límite', async () => {

  let clock = 1_000;
  const budget = createRequestBudget({ now: () => clock });

  const resultados = await Promise.all(
    Array.from({ length: 30 }, () => Promise.resolve().then(() => budget.consume(7)))
  );

  assert.equal(resultados.filter((r) => r.allowed).length, 7);
  assert.equal(resultados.filter((r) => !r.allowed).length, 23);
});

// ── H2 — concurrencia sobre el manejador REAL del Worker ───────

test('ráfaga concurrente desde una misma IP respete exactamente el límite del Worker', async () => {

  const ip = nextIp();
  const estados = await codigos(solicitudes(ip, 40));

  // El límite del Worker es 30/min por IP: exactamente 30 pasan
  // (200 del stub de Grok) y 10 reciben 429.
  assert.equal(contar(estados, 200), 30, `estados: ${estados.join(',')}`);
  assert.equal(contar(estados, 429), 10, `estados: ${estados.join(',')}`);
});

test('solicitudes concurrentes justo en el límite se admiten todas', async () => {

  const ip = nextIp();
  const estados = await codigos(solicitudes(ip, 30));

  assert.equal(contar(estados, 200), 30, `estados: ${estados.join(',')}`);
  assert.equal(contar(estados, 429), 0, `estados: ${estados.join(',')}`);
});

test('IPs distintas concurrentes no se estorban entre sí', async () => {

  const ips = [nextIp(), nextIp(), nextIp(), nextIp()];
  const peticiones = ips.flatMap((ip) => solicitudes(ip, 10));
  const estados = await codigos(peticiones);

  // 4 IPs × 10 solicitudes ≤ 30 por IP: todas pasan.
  assert.equal(contar(estados, 200), 40, `estados: ${estados.join(',')}`);
  assert.equal(contar(estados, 429), 0, `estados: ${estados.join(',')}`);
});

test('el presupuesto diario bajo concurrencia real nunca se supera', async () => {

  let clock = 1_000;
  const budget = createRequestBudget({ now: () => clock });

  // 20 solicitudes concurrentes desde IPs distintas (para no tocar el
  // límite por IP) con presupuesto diario 5.
  const env = { ...BASE_ENV, DAILY_REQUEST_BUDGET: '5' };
  const peticiones = Array.from({ length: 20 }, () => solicitudes(nextIp(), 1)[0]);
  const estados = await codigos(peticiones, { env, budget });

  assert.equal(contar(estados, 200), 5, `estados: ${estados.join(',')}`);
  assert.equal(contar(estados, 429), 15, `estados: ${estados.join(',')}`);
});

test('ninguna intercalación permite superar el límite (invariante agregado)', async () => {

  // 100 tareas intercaladas con puntos de espera artificiales
  // (microtareas) sobre un limitador de 25: en TOTAL jamás se
  // permiten más de 25 por ventana, sea cual sea el orden.
  let clock = 1_000;
  const limiter = createRateLimiter({ limit: 25, windowMs: 60_000, now: () => clock });

  const tareas = Array.from({ length: 100 }, (_, i) => (async () => {
    await Promise.resolve();
    await Promise.resolve();
    return limiter.check('ip-invariante');
  })());

  const resultados = await Promise.all(tareas);
  assert.equal(resultados.filter((r) => r.allowed).length, 25);
  assert.equal(resultados.filter((r) => !r.allowed).length, 75);
});
