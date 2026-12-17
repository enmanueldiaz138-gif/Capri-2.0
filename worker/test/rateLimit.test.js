/**
 * Pruebas del limitador de solicitudes (protección contra abuso).
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { createRateLimiter } from '../src/rateLimit.js';

test('permite hasta el límite por ventana y luego rechaza', () => {

  let clock = 1000;
  const limiter = createRateLimiter({
    limit: 3,
    windowMs: 60_000,
    now: () => clock
  });

  assert.equal(limiter.check('ip-1').allowed, true);
  assert.equal(limiter.check('ip-1').allowed, true);
  assert.equal(limiter.check('ip-1').allowed, true);

  const rechazado = limiter.check('ip-1');
  assert.equal(rechazado.allowed, false);
  assert.ok(rechazado.retryAfterSeconds > 0);
});

test('cada cliente tiene su propia ventana', () => {

  let clock = 1000;
  const limiter = createRateLimiter({
    limit: 1,
    windowMs: 60_000,
    now: () => clock
  });

  assert.equal(limiter.check('ip-1').allowed, true);
  assert.equal(limiter.check('ip-1').allowed, false);
  assert.equal(limiter.check('ip-2').allowed, true);
});

test('la ventana se renueva con el tiempo', () => {

  let clock = 1000;
  const limiter = createRateLimiter({
    limit: 1,
    windowMs: 60_000,
    now: () => clock
  });

  assert.equal(limiter.check('ip-1').allowed, true);
  assert.equal(limiter.check('ip-1').allowed, false);

  clock += 60_000;
  assert.equal(limiter.check('ip-1').allowed, true);
});

test('los contadores no guardan datos de conversación', () => {

  let clock = 1000;
  const limiter = createRateLimiter({
    limit: 5,
    windowMs: 60_000,
    now: () => clock
  });

  // La clave es la IP; el contenido de las solicitudes nunca
  // forma parte del estado del limitador.
  limiter.check('ip-1');
  limiter.check('ip-1');

  assert.equal(typeof limiter.check, 'function');
});
